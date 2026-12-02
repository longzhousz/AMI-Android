package com.longzhousz.ami.core.harness

internal data class HarnessBatch<T>(
    val id: String,
    val items: List<T>,
    val incomplete: Boolean = false,
)

internal data class HarnessSelection<T>(
    val batch: HarnessBatch<T>,
    val index: Int,
)

/** Holds one visible batch and one pending search for a single caller session. */
internal class HarnessReferences<T>(
    private val identity: (T) -> HarnessObject,
    private val maxItems: Int = 10,
    private val ttlMs: Long = 15 * 60 * 1000,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Search(
        val scope: HarnessScope,
        val ticket: Long,
    )

    private data class Visible<T>(
        val scope: HarnessScope,
        val publishedAt: Long,
        val batch: HarnessBatch<T>,
    )

    private var owner: Pair<HarnessCaller, String>? = null
    private var sequence = 0L
    private var search: Search? = null
    private var visible: Visible<T>? = null

    init {
        require(maxItems > 0 && ttlMs > 0)
    }

    @Synchronized fun begin(context: HarnessContext): Long? {
        if (!context.isCurrent()) return null
        val caller = context.caller to context.sessionId
        if (owner != null && owner != caller) return null
        owner = caller
        sequence = Math.incrementExact(sequence)
        search = Search(context.scope, sequence)
        if (visible?.scope != context.scope) visible = null
        return sequence
    }

    @Synchronized fun publish(
        context: HarnessContext,
        ticket: Long,
        items: List<T>,
        incomplete: Boolean = false,
    ): HarnessResult<HarnessBatch<T>?> {
        if (!context.isCurrent()) return HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
        if (search != Search(context.scope, ticket)) return HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
        val bounded = items.take(maxItems)
        if (bounded.any { identity(it).account != context.account }) return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val batch = bounded.takeIf { it.isNotEmpty() }?.let { HarnessBatch("b${ticket.toString(36)}", it, incomplete) }
        visible = batch?.let { Visible(context.scope, nowMillis(), it) }
        search = null
        return HarnessResult.Complete(batch)
    }

    @Synchronized fun current(context: HarnessContext): HarnessBatch<T>? {
        val current = visible ?: return null
        if (nowMillis() - current.publishedAt >= ttlMs) {
            visible = null
            return null
        }
        return current.batch.takeIf { context.isCurrent() && current.scope == context.scope }
    }

    @Synchronized fun resolve(
        context: HarnessContext,
        batchId: String,
        number: Int,
    ): HarnessResult<HarnessSelection<T>> {
        if (!context.isCurrent()) return HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
        val batch = current(context)?.takeIf { it.id == batchId } ?: return HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
        if (number !in 1..batch.items.size) return HarnessResult.Failed(HarnessFailure.INVALID_NUMBER)
        return HarnessResult.Complete(HarnessSelection(batch, number - 1))
    }

    @Synchronized fun clear() {
        owner = null
        visible = null
        search = null
    }
}
