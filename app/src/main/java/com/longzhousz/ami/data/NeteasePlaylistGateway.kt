package com.longzhousz.ami.data

import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessReconciliation
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.core.harness.PlaylistDetails
import com.longzhousz.ami.core.harness.PlaylistGateway
import com.longzhousz.ami.core.harness.PlaylistSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class NeteasePlaylistGateway(
    private val openSession: (HarnessContext, () -> Unit) -> NeteasePlaylistSession,
    private val creates: NeteasePlaylistCreateJournal,
    private val invalidate: (Long, String) -> Unit,
    private val publish: suspend (Long, PlaylistSummary, Boolean) -> Unit,
) : PlaylistGateway {
    private class AccessDenied(
        val code: String,
    ) : IllegalStateException()

    private val mutations = Mutex()

    override suspend fun list(context: HarnessContext): HarnessResult<List<PlaylistSummary>> = withSession(context, "playlist.list") { HarnessResult.Complete(it.summaries()) }

    override suspend fun read(
        context: HarnessContext,
        id: String,
    ): HarnessResult<PlaylistDetails> =
        withSession(context, "playlist.read") { session ->
            val snapshot = session.snapshot(id) ?: return@withSession playlistUnavailable()
            HarnessResult.Complete(session.details(snapshot))
        }

    override suspend fun mutate(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessResult<PlaylistSummary> =
        withSession(context, change.action()) { remote ->
            mutations.withLock {
                when (change) {
                    is PlaylistChange.Create -> create(context, remote, change.name)
                    is PlaylistChange.Existing -> edit(context, remote, change)
                }
            }
        }

    override suspend fun reconcile(
        context: HarnessContext,
        change: PlaylistChange,
    ): HarnessReconciliation<PlaylistSummary> =
        when (
            val result =
                withSession(context, change.action()) { remote ->
                    val outcome =
                        mutations.withLock {
                            when (change) {
                                is PlaylistChange.Create -> {
                                    reconcileCreate(context, remote, change.name)
                                }

                                is PlaylistChange.Existing -> {
                                    val verified = observe(remote, change)
                                    if (verified == null) {
                                        HarnessReconciliation.Unknown
                                    } else {
                                        publish(context.account, verified, change is PlaylistChange.Delete)
                                        HarnessReconciliation.Settled(HarnessResult.Complete(verified))
                                    }
                                }
                            }
                        }
                    HarnessResult.Complete(outcome)
                }
        ) {
            is HarnessResult.Complete -> {
                result.value
            }

            is HarnessResult.Failed -> {
                if (result.code == READ_FAILED) HarnessReconciliation.Unknown else HarnessReconciliation.Settled(result)
            }

            else -> {
                HarnessReconciliation.Unknown
            }
        }

    private suspend fun edit(
        context: HarnessContext,
        remote: NeteasePlaylistSession,
        change: PlaylistChange.Existing,
        expectedName: String? = null,
    ): HarnessResult<PlaylistSummary> {
        val before = remote.snapshot(change.id) ?: return playlistUnavailable()
        if (change is PlaylistChange.Delete && change.expected != null && change.expected != before.summary) {
            return HarnessResult.Failed(HarnessFailure.STALE_REFERENCE)
        }
        if (matches(before, change)) return HarnessResult.Complete(before.summary)
        if (change is PlaylistChange.Reorder) {
            if (change.trackIds.size != before.trackIds.size || change.trackIds.toSet() != before.trackIds.toSet()) {
                return HarnessResult.Failed("playlist_order_mismatch")
            }
            if (change.expectedCurrentTrackIds != null && change.expectedCurrentTrackIds != before.trackIds) {
                return HarnessResult.Failed("playlist_changed")
            }
        }
        if (expectedName != null && before.summary.name != expectedName) return unknown()
        try {
            tryNetwork { remote.submit(change) }
        } finally {
            invalidate(context.account, change.id)
        }
        val verified = tryNetwork { observe(remote, change, before.summary) } ?: return unknown()
        publish(context.account, verified, change is PlaylistChange.Delete)
        return HarnessResult.Complete(verified)
    }

    private suspend fun observe(
        remote: NeteasePlaylistSession,
        change: PlaylistChange.Existing,
        before: PlaylistSummary? = null,
    ): PlaylistSummary? =
        if (change is PlaylistChange.Delete) {
            (before?.copy(count = 0) ?: PlaylistSummary(change.id, "", 0)).takeIf { remote.confirmsAbsent(change.id) }
        } else {
            remote.snapshot(change.id)?.takeIf { matches(it, change) }?.summary
        }

    private fun matches(
        snapshot: NeteasePlaylistSnapshot,
        change: PlaylistChange.Existing,
    ): Boolean =
        when (change) {
            is PlaylistChange.Rename -> snapshot.summary.name == change.name
            is PlaylistChange.Add -> change.trackId in snapshot.trackIds
            is PlaylistChange.Remove -> change.trackId !in snapshot.trackIds
            is PlaylistChange.Reorder -> change.trackIds == snapshot.trackIds
            is PlaylistChange.Delete -> false
        }

    private suspend fun create(
        context: HarnessContext,
        remote: NeteasePlaylistSession,
        name: String,
    ): HarnessResult<PlaylistSummary> {
        val key = playlistCreateKey(context) ?: return HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS)
        val existing = creates.find(key)
        val ticket = existing ?: NeteaseCreateTicket.start(remote.accountKey, name)
        validateTicket(remote, ticket, name)
        if (existing == null && !creates.record(key, ticket)) return HarnessResult.Failed(HarnessFailure.REQUEST_LIMIT)

        // Persist the random private name before the first POST. A lost response can only be
        // reconciled by finding that exact name in this account; never re-issue the create.
        val submittedId = if (existing == null) tryNetwork { remote.createStaging(ticket.marker) } else null
        val snapshot = tryNetwork { recoverCreate(remote, key, ticket, submittedId) } ?: return unknown()
        if (ticket.finalized) return HarnessResult.Complete(snapshot.summary)
        val result =
            when (snapshot.summary.name) {
                name -> HarnessResult.Complete(snapshot.summary)
                ticket.marker -> edit(context, remote, PlaylistChange.Rename(snapshot.summary.id, name), expectedName = ticket.marker)
                else -> return unknown()
            }
        if (result is HarnessResult.Complete && tryNetwork { finishCreate(key, ticket, result.value) } == null) return unknown()
        return result
    }

    private suspend fun reconcileCreate(
        context: HarnessContext,
        remote: NeteasePlaylistSession,
        name: String,
    ): HarnessReconciliation<PlaylistSummary> {
        val key = playlistCreateKey(context) ?: return HarnessReconciliation.Unknown
        val ticket = creates.find(key) ?: return HarnessReconciliation.Unknown
        validateTicket(remote, ticket, name)
        val snapshot = recoverCreate(remote, key, ticket) ?: return HarnessReconciliation.Unknown
        return when {
            ticket.finalized || snapshot.summary.name == name -> {
                finishCreate(key, ticket, snapshot.summary)
                publish(context.account, snapshot.summary, false)
                HarnessReconciliation.Settled(HarnessResult.Complete(snapshot.summary))
            }

            snapshot.summary.name == ticket.marker -> {
                HarnessReconciliation.NotApplied
            }

            // Retrying can only rename the pinned remote ID.
            else -> {
                HarnessReconciliation.Unknown
            }
        }
    }

    private fun finishCreate(
        key: String,
        ticket: NeteaseCreateTicket,
        summary: PlaylistSummary,
    ) {
        check(creates.record(key, ticket.copy(id = summary.id, finalized = true)))
    }

    private suspend fun recoverCreate(
        remote: NeteasePlaylistSession,
        key: String,
        ticket: NeteaseCreateTicket,
        submittedId: String? = null,
    ): NeteasePlaylistSnapshot? {
        ticket.id?.let { return remote.snapshot(it) }
        val matched =
            submittedId?.let { remote.snapshot(it) } ?: remote
                .summaries(requireComplete = true)
                .singleOrNull { it.name == ticket.marker }
                ?.let { remote.snapshot(it.id) }
        if (matched?.summary?.name != ticket.marker) return null
        check(creates.record(key, ticket.copy(id = matched.summary.id)))
        return matched
    }

    private fun validateTicket(
        remote: NeteasePlaylistSession,
        ticket: NeteaseCreateTicket,
        name: String,
    ) {
        if (remote.accountKey != ticket.accountKey) throw AccessDenied(HarnessFailure.STALE_CONTEXT)
        if (!ticket.accepts(name)) throw AccessDenied(HarnessFailure.REQUEST_CONFLICT)
    }

    @Suppress("TooGenericExceptionCaught") // All account and IO failures become fixed tool receipts.
    private suspend fun <T> withSession(
        context: HarnessContext,
        action: String,
        block: suspend (NeteasePlaylistSession) -> HarnessResult<T>,
    ): HarnessResult<T> =
        withContext(Dispatchers.IO) {
            val authorize = { checkAccess(context, action) }
            try {
                authorize()
                block(openSession(context, authorize)).also { authorize() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (denied: AccessDenied) {
                HarnessResult.Failed(denied.code)
            } catch (_: StaleOnlineAccount) {
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT)
            } catch (_: NeteaseLoginExpired) {
                HarnessResult.Failed("online_login_required")
            } catch (_: Exception) {
                HarnessResult.Failed(READ_FAILED)
            }
        }

    @Suppress("TooGenericExceptionCaught") // An ambiguous web submission is resolved by same-account readback.
    private suspend fun <T> tryNetwork(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (denied: AccessDenied) {
            throw denied
        } catch (stale: StaleOnlineAccount) {
            throw stale
        } catch (login: NeteaseLoginExpired) {
            throw login
        } catch (_: Exception) {
            null
        }

    private fun checkAccess(
        context: HarnessContext,
        action: String,
    ) {
        if (!context.isCurrent()) throw AccessDenied(HarnessFailure.STALE_CONTEXT)
        if (!context.allows(NETEASE_HARNESS_SOURCE, action)) throw AccessDenied(HarnessFailure.FORBIDDEN)
    }

    private fun PlaylistChange.action() = if (this is PlaylistChange.Delete) "playlist.delete" else "playlist.edit"

    private fun playlistUnavailable() = HarnessResult.Failed("playlist_unavailable")

    private fun unknown() = HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME)

    private companion object {
        const val READ_FAILED = "playlist_read_failed"
    }
}
