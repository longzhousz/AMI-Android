package com.longzhousz.ami.core.harness

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal enum class HarnessCaller { Assistant, Bridge }

internal data class HarnessContext(
    val caller: HarnessCaller,
    val sessionId: String,
    val account: Long,
    val isCurrent: () -> Boolean,
    val allows: (providerId: String, action: String) -> Boolean = { _, _ -> true },
    val requestId: String? = null,
    val resolveMusic: (batchId: String, number: Int) -> MusicCandidate? = { _, _ -> null },
    val publishMusic: (List<MusicCandidate>) -> JSONObject? = { null },
) {
    internal val scope get() = HarnessScope(caller, sessionId, account)
}

internal data class HarnessScope(
    val caller: HarnessCaller,
    val sessionId: String,
    val account: Long,
)

internal data class HarnessObject(
    val providerId: String,
    val type: String,
    val id: String,
    val account: Long,
)

internal enum class HarnessEffect { Read, Playback, Write }

internal data class HarnessModelTool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
)

internal class HarnessModelBinding<P : Any, R>(
    val decode: (JSONObject) -> P?,
    val encode: (R) -> JSONObject,
)

internal class HarnessKey<P : Any, R>(
    val name: String,
    val effect: HarnessEffect,
    val modelTool: HarnessModelTool? = null,
    val modelBinding: HarnessModelBinding<P, R>? = null,
    val requiresConfirmation: Boolean = false,
    internal val acceptsResult: (String, HarnessContext, R) -> Boolean = { _, _, _ -> true },
    internal val accepts: (String, HarnessContext, P) -> Boolean = { _, _, _ -> true },
) {
    init {
        require(name.isNotBlank())
        require(modelBinding == null || modelTool != null)
        require(!requiresConfirmation || effect == HarnessEffect.Write)
    }
}

internal class HarnessOperation<P : Any, R>(
    val key: HarnessKey<P, R>,
    internal val available: (HarnessContext) -> Boolean = { true },
    internal val write: HarnessWritePolicy<P, R>? = null,
    internal val handler: suspend (HarnessContext, P) -> HarnessResult<R>,
) {
    init {
        require((key.effect == HarnessEffect.Write) == (write != null))
    }
}

internal data class HarnessProvider(
    val id: String,
    val label: String,
    val operations: List<HarnessOperation<*, *>>,
    // A provider can validate the prepared queue's availability inside its commit.
    internal val recheckMusicAvailabilityOnCommit: Boolean = true,
    internal val canReference: (HarnessContext, List<HarnessObject>) -> Boolean = { _, _ -> true },
)

internal data class HarnessCapability(
    val providerId: String,
    val providerLabel: String,
    val key: HarnessKey<*, *>,
)

internal sealed interface HarnessResult<out R> {
    data class Complete<R>(
        val value: R,
    ) : HarnessResult<R>

    data class Submitted<R>(
        val value: R,
    ) : HarnessResult<R>

    data class Pending(
        val confirmation: String,
    ) : HarnessResult<Nothing>

    data class Failed(
        val code: String,
    ) : HarnessResult<Nothing>
}

internal object HarnessFailure {
    const val STALE_CONTEXT = "stale_context"
    const val FORBIDDEN = "permission_required"
    const val UNAVAILABLE = "capability_unavailable"
    const val UNKNOWN_CAPABILITY = "unknown_capability"
    const val INVALID_ARGUMENTS = "invalid_arguments"
    const val STALE_REFERENCE = "stale_reference"
    const val INVALID_NUMBER = "invalid_number"
    const val UNAVAILABLE_OBJECT = "unavailable_object"
    const val CANCELLED = "cancelled"
    const val INVALID_CONFIRMATION = "invalid_confirmation"
    const val REQUEST_CONFLICT = "request_conflict"
    const val REQUEST_LIMIT = "request_limit"
    const val UNKNOWN_OUTCOME = "unknown_outcome"
    const val NOT_APPLIED = "not_applied"
    const val IN_FLIGHT = "in_flight"
    const val ALREADY_COMMITTED = "already_committed"
}

internal class HarnessKernel(
    providers: List<HarnessProvider>,
    private val writes: HarnessWrites = HarnessWrites(),
) {
    internal class PreparedMusic(
        private val kernel: HarnessKernel,
        private val providerId: String,
        private val context: HarnessContext,
        private val operation: MusicCommit,
    ) {
        private val used = AtomicBoolean()

        internal fun submit(
            kernel: HarnessKernel,
            providerId: String,
            context: HarnessContext,
        ): HarnessResult<Unit> {
            if (this.kernel !== kernel || this.providerId != providerId || this.context !== context) {
                return HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
            }
            if (!used.compareAndSet(false, true)) return HarnessResult.Failed(HarnessFailure.ALREADY_COMMITTED)
            return operation.commit()
        }
    }

    private class RegisteredProvider(
        provider: HarnessProvider,
    ) {
        val id = provider.id
        val canReference = provider.canReference
        val recheckMusicAvailabilityOnCommit = provider.recheckMusicAvailabilityOnCommit
        val entries = provider.operations.map { HarnessCapability(id, provider.label, it.key) to it }
        val byKey = IdentityHashMap<HarnessKey<*, *>, HarnessOperation<*, *>>()
        val byModelName = mutableMapOf<String, HarnessOperation<*, *>>()

        init {
            require(id.isNotBlank() && provider.label.isNotBlank())
            val names = mutableSetOf<String>()
            for ((_, operation) in entries) {
                require(names.add(operation.key.name))
                byKey[operation.key] = operation
                operation.key.modelTool?.let { require(byModelName.put(it.name, operation) == null) }
            }
        }
    }

    private val providers = providers.map(::RegisteredProvider).associateBy { it.id }

    init {
        require(this.providers.size == providers.size)
    }

    fun catalog(context: HarnessContext): List<HarnessCapability> =
        buildList {
            for (provider in providers.values) {
                for ((capability, operation) in provider.entries) {
                    if (access(context, provider.id, operation) == null) add(capability)
                }
            }
        }

    fun isAvailable(
        providerId: String,
        key: HarnessKey<*, *>,
        context: HarnessContext,
    ): Boolean {
        val operation = providers[providerId]?.byKey?.get(key) ?: return false
        return access(context, providerId, operation) == null
    }

    suspend fun <P : Any, R> execute(
        providerId: String,
        key: HarnessKey<P, R>,
        context: HarnessContext,
        args: P,
        confirmation: String? = null,
    ): HarnessResult<R> {
        currentCoroutineContext().ensureActive()
        val operation = resolve(providerId, key) ?: return HarnessResult.Failed(HarnessFailure.UNKNOWN_CAPABILITY)
        return dispatch(providerId, operation, context, args, confirmation)
    }

    suspend fun executeModel(
        providerId: String,
        toolName: String,
        context: HarnessContext,
        args: JSONObject,
        confirmation: String? = null,
    ): HarnessResult<JSONObject> {
        currentCoroutineContext().ensureActive()
        val operation =
            providers[providerId]?.byModelName?.get(toolName)
                ?: return HarnessResult.Failed(HarnessFailure.UNKNOWN_CAPABILITY)
        return dispatchModel(providerId, operation, context, args, confirmation)
    }

    fun cancelWrite(context: HarnessContext): HarnessResult<Unit> = if (context.isCurrent()) writes.cancel(context) else HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)

    fun canReferenceMusic(
        context: HarnessContext,
        candidates: List<MusicCandidate>,
    ): Boolean {
        return candidates.isNotEmpty() &&
            candidates.groupBy { it.target.providerId }.all { (providerId, rows) ->
                val operation = resolve(providerId, MusicOperations.Search) ?: return@all false
                val targets = rows.map(MusicCandidate::target)
                access(context, providerId, operation) == null &&
                    targets.all { it.account == context.account && (it.type == MusicOperations.TRACK_TYPE || it.type == MusicOperations.ALBUM_TYPE) } &&
                    providers.getValue(providerId).canReference(context, targets)
            }
    }

    suspend fun prepareMusic(
        providerId: String,
        context: HarnessContext,
        selection: MusicSelection,
    ): HarnessResult<PreparedMusic> =
        when (val result = execute(providerId, MusicOperations.PreparePlay, context, selection)) {
            is HarnessResult.Complete -> HarnessResult.Complete(PreparedMusic(this, providerId, context, result.value))
            is HarnessResult.Failed -> result
            else -> HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        }

    fun commitMusic(
        providerId: String,
        context: HarnessContext,
        prepared: PreparedMusic,
    ): HarnessResult<Unit> {
        val operation = resolve(providerId, MusicOperations.PreparePlay) ?: return HarnessResult.Failed(HarnessFailure.UNKNOWN_CAPABILITY)
        access(context, providerId, operation, checkAvailability = providers.getValue(providerId).recheckMusicAvailabilityOnCommit)?.let { return it }
        return prepared.submit(this, providerId, context)
    }

    private suspend fun <P : Any, R> dispatch(
        providerId: String,
        operation: HarnessOperation<P, R>,
        context: HarnessContext,
        args: P,
        confirmation: String?,
    ): HarnessResult<R> {
        access(context, providerId, operation)?.let { return it }
        if (!operation.key.accepts(providerId, context, args)) return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        if (operation.write != null) {
            return writes.execute(providerId, operation, context, args, confirmation) {
                access(context, providerId, operation)
            }
        }
        val result = operation.handler(context, args)
        currentCoroutineContext().ensureActive()
        authorize(context, providerId, operation)?.let { return it }
        if (result is HarnessResult.Failed) return result
        if (!operation.available(context)) return HarnessResult.Failed(HarnessFailure.UNAVAILABLE)
        if (result is HarnessResult.Complete && !operation.key.acceptsResult(providerId, context, result.value)) {
            return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        }
        return result
    }

    private suspend fun <P : Any, R> dispatchModel(
        providerId: String,
        operation: HarnessOperation<P, R>,
        context: HarnessContext,
        args: JSONObject,
        confirmation: String?,
    ): HarnessResult<JSONObject> {
        access(context, providerId, operation)?.let { return it }
        val binding = operation.key.modelBinding ?: return HarnessResult.Failed(HarnessFailure.UNKNOWN_CAPABILITY)
        val decoded = binding.decode(args) ?: return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        return when (val result = dispatch(providerId, operation, context, decoded, confirmation)) {
            is HarnessResult.Complete -> HarnessResult.Complete(binding.encode(result.value))
            is HarnessResult.Submitted -> HarnessResult.Submitted(binding.encode(result.value))
            is HarnessResult.Pending -> result
            is HarnessResult.Failed -> result
        }
    }

    private fun <P : Any, R> resolve(
        providerId: String,
        key: HarnessKey<P, R>,
    ): HarnessOperation<P, R>? {
        val operation = providers[providerId]?.byKey?.get(key) ?: return null

        // Key instance identity binds a registration to its input and output type.
        @Suppress("UNCHECKED_CAST")
        return operation as HarnessOperation<P, R>
    }

    private fun access(
        context: HarnessContext,
        providerId: String,
        operation: HarnessOperation<*, *>,
        checkAvailability: Boolean = true,
    ): HarnessResult.Failed? {
        authorize(context, providerId, operation)?.let { return it }
        return if (!checkAvailability || operation.available(context)) null else HarnessResult.Failed(HarnessFailure.UNAVAILABLE)
    }

    private fun authorize(
        context: HarnessContext,
        providerId: String,
        operation: HarnessOperation<*, *>,
    ): HarnessResult.Failed? =
        when {
            !context.isCurrent() -> HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
            !context.allows(providerId, operation.key.name) -> HarnessResult.Failed(HarnessFailure.FORBIDDEN)
            else -> null
        }
}
