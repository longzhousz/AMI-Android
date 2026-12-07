package com.longzhousz.ami.core.harness

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

internal class HarnessWritePolicy<P : Any, R>(
    val target: (HarnessContext, P) -> HarnessObject?,
    val fingerprint: (P) -> String,
    val reconcile: suspend (HarnessContext, P) -> HarnessReconciliation<R>,
)

internal sealed interface HarnessReconciliation<out R> {
    data class Settled<R>(
        val result: HarnessResult<R>,
    ) : HarnessReconciliation<R>

    data object NotApplied : HarnessReconciliation<Nothing>

    data object Unknown : HarnessReconciliation<Nothing>
}

/** Keeps unresolved writes and a bounded window of settled receipts for replay. */
internal class HarnessWrites(
    private val limit: Int = 128,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Request(
        val caller: HarnessCaller,
        val sessionId: String,
        val id: String,
    )

    private data class Binding(
        val account: Long,
        val key: HarnessKey<*, *>,
        val target: HarnessObject,
        val argumentsDigest: String,
    )

    private enum class Phase { Pending, Committing, Reconciling, Unknown, Retryable, Finished }

    private class Record(
        val binding: Binding,
        val expiresAt: Long,
        val ticket: String?,
        var phase: Phase,
        var settled: HarnessResult<*>? = null,
    )

    private sealed interface Decision {
        data class Return(
            val result: HarnessResult<*>,
        ) : Decision

        data class Commit(
            val record: Record,
        ) : Decision

        data class Reconcile(
            val record: Record,
        ) : Decision
    }

    private val records = mutableMapOf<Request, Record>()

    suspend fun <P : Any, R> execute(
        providerId: String,
        operation: HarnessOperation<P, R>,
        context: HarnessContext,
        args: P,
        confirmation: String?,
        access: () -> HarnessResult.Failed?,
    ): HarnessResult<R> {
        val request = request(context) ?: return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val policy = checkNotNull(operation.write)
        val target = policy.target(context, args) ?: return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        if (target.providerId != providerId || target.account != context.account || target.id.isBlank() || target.type.isBlank()) {
            return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        }
        currentCoroutineContext().ensureActive()
        access()?.let { return it }
        val binding = Binding(context.account, operation.key, target, digest(policy.fingerprint(args)))
        return when (val decision = decide(request, binding, confirmation)) {
            is Decision.Return -> access() ?: existingResult(decision)
            is Decision.Commit -> commit(decision.record, access) { operation.handler(context, args) }
            is Decision.Reconcile -> reconcile(decision.record, access) { policy.reconcile(context, args) }
        }
    }

    @Synchronized fun cancel(context: HarnessContext): HarnessResult<Unit> {
        val request = request(context) ?: return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val record = records[request] ?: return HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION)
        if (record.binding.account != context.account) return HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
        if (!context.allows(record.binding.target.providerId, record.binding.key.name)) return HarnessResult.Failed(HarnessFailure.FORBIDDEN)
        return when (record.phase) {
            Phase.Pending, Phase.Retryable -> {
                finish(record, HarnessResult.Failed(HarnessFailure.CANCELLED))
                HarnessResult.Complete(Unit)
            }

            Phase.Committing, Phase.Reconciling -> {
                HarnessResult.Failed(HarnessFailure.IN_FLIGHT)
            }

            Phase.Unknown -> {
                HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME)
            }

            Phase.Finished -> {
                if (record.settled == HarnessResult.Failed(HarnessFailure.CANCELLED)) {
                    HarnessResult.Complete(Unit)
                } else {
                    HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT)
                }
            }
        }
    }

    @Synchronized private fun decide(
        request: Request,
        binding: Binding,
        confirmation: String?,
    ): Decision {
        val record = records[request] ?: return firstRequest(request, binding, confirmation)
        if (record.binding.account != binding.account) return Decision.Return(HarnessResult.Failed(HarnessFailure.STALE_CONTEXT))
        if (record.binding != binding) return Decision.Return(HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT))
        return when (record.phase) {
            Phase.Pending -> {
                decideConfirmation(record, confirmation)
            }

            Phase.Committing, Phase.Reconciling -> {
                Decision.Return(HarnessResult.Failed(HarnessFailure.IN_FLIGHT))
            }

            Phase.Unknown -> {
                record.phase = Phase.Reconciling
                Decision.Reconcile(record)
            }

            Phase.Retryable -> {
                if (record.ticket != null) {
                    decideConfirmation(record, confirmation)
                } else {
                    record.phase = Phase.Committing
                    Decision.Commit(record)
                }
            }

            Phase.Finished -> {
                Decision.Return(checkNotNull(record.settled))
            }
        }
    }

    private fun firstRequest(
        request: Request,
        binding: Binding,
        confirmation: String?,
    ): Decision {
        if (confirmation != null) return Decision.Return(HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION))
        if (records.size >= limit) {
            val now = nowMillis()
            val oldest =
                records.entries.firstOrNull { (_, record) ->
                    record.phase == Phase.Finished || (record.phase == Phase.Pending && now >= record.expiresAt)
                } ?: return Decision.Return(HarnessResult.Failed(HarnessFailure.REQUEST_LIMIT))
            records.remove(oldest.key)
        }
        val ticket = if (binding.key.requiresConfirmation) UUID.randomUUID().toString() else null
        val phase = if (ticket == null) Phase.Committing else Phase.Pending
        val record = Record(binding, nowMillis() + CONFIRMATION_MS, ticket, phase)
        records[request] = record
        return if (ticket == null) Decision.Commit(record) else Decision.Return(HarnessResult.Pending(ticket))
    }

    private fun decideConfirmation(
        record: Record,
        confirmation: String?,
    ): Decision {
        if (nowMillis() >= record.expiresAt) {
            val failure = HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION)
            finish(record, failure)
            return Decision.Return(failure)
        }
        if (confirmation == null) return Decision.Return(HarnessResult.Pending(checkNotNull(record.ticket)))
        if (confirmation != record.ticket) return Decision.Return(HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION))
        record.phase = Phase.Committing
        return Decision.Commit(record)
    }

    private suspend fun <R> commit(
        record: Record,
        access: () -> HarnessResult.Failed?,
        run: suspend () -> HarnessResult<R>,
    ): HarnessResult<R> {
        var settled = false
        try {
            currentCoroutineContext().ensureActive()
            access()?.let { failure ->
                settled = true
                finish(record, failure)
                return failure
            }
            val result = run()
            check(result !is HarnessResult.Pending) { "Write confirmation belongs to the harness" }
            settled = true
            when (result) {
                is HarnessResult.Complete -> {
                    finish(record, result)
                }

                is HarnessResult.Submitted -> {
                    markUnknown(record)
                }

                is HarnessResult.Failed -> {
                    if (result.code == HarnessFailure.UNKNOWN_OUTCOME) markUnknown(record) else finish(record, result)
                }

                is HarnessResult.Pending -> {
                    Unit
                }
            }
            currentCoroutineContext().ensureActive()
            return access() ?: result
        } finally {
            // Cancellation and failures after dispatch leave the provider's final state in doubt.
            if (!settled) markUnknown(record)
        }
    }

    private suspend fun <R> reconcile(
        record: Record,
        access: () -> HarnessResult.Failed?,
        run: suspend () -> HarnessReconciliation<R>,
    ): HarnessResult<R> {
        var settled = false
        try {
            currentCoroutineContext().ensureActive()
            access()?.let { return it }
            val result =
                when (val outcome = run()) {
                    is HarnessReconciliation.Settled -> {
                        require(outcome.result is HarnessResult.Complete || outcome.result is HarnessResult.Failed)
                        settled = true
                        finish(record, outcome.result)
                        outcome.result
                    }

                    HarnessReconciliation.NotApplied -> {
                        settled = true
                        retryable(record)
                        HarnessResult.Failed(HarnessFailure.NOT_APPLIED)
                    }

                    HarnessReconciliation.Unknown -> {
                        HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME)
                    }
                }
            currentCoroutineContext().ensureActive()
            return access() ?: result
        } finally {
            if (!settled) markUnknown(record)
        }
    }

    @Synchronized private fun finish(
        record: Record,
        result: HarnessResult<*>,
    ) {
        record.settled = result
        record.phase = Phase.Finished
    }

    @Synchronized private fun retryable(record: Record) {
        record.phase = Phase.Retryable
    }

    @Synchronized private fun markUnknown(record: Record) {
        record.phase = Phase.Unknown
    }

    private fun request(context: HarnessContext): Request? = context.requestId?.takeIf { REQUEST_ID.matches(it) }?.let { Request(context.caller, context.sessionId, it) }

    private fun digest(value: String): String = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    // Request binding is checked against the same typed key before results are replayed.
    @Suppress("UNCHECKED_CAST")
    private fun <R> existingResult(decision: Decision.Return) = decision.result as HarnessResult<R>

    private companion object {
        val REQUEST_ID = Regex("[A-Za-z0-9_-]{1,80}")
        const val CONFIRMATION_MS = 15 * 60 * 1000L
    }
}
