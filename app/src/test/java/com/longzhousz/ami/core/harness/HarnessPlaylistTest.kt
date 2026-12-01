package com.longzhousz.ami.core.harness

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessPlaylistTest {
    @Test fun createsAddsAndDeletesTheExactObjectOnce() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val create = context("create")
            val createArgs = Create("Favorites")
            val playlist = value(kernel.execute(PROVIDER, provider.create, create, createArgs))
            assertEquals(playlist, value(kernel.execute(PROVIDER, provider.create, create, createArgs)))
            assertEquals(HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT), kernel.execute(PROVIDER, provider.create, create, Create("Other")))

            val add = context("add")
            val song = HarnessObject(PROVIDER, MusicOperations.TRACK_TYPE, "two", playlist.account)
            val addArgs = Add(playlist, song)
            assertEquals(playlist, value(kernel.execute(PROVIDER, provider.add, add, addArgs)))
            assertEquals(playlist, value(kernel.execute(PROVIDER, provider.add, add, addArgs)))
            assertEquals(listOf(song), provider.playlists[playlist])

            val delete = context("delete")
            val pending = kernel.execute(PROVIDER, provider.delete, delete, playlist) as HarnessResult.Pending
            assertEquals(pending, kernel.execute(PROVIDER, provider.delete, delete, playlist))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT),
                kernel.execute(PROVIDER, provider.delete, delete, playlist.copy(id = "other"), pending.confirmation),
            )
            assertTrue(provider.playlists.containsKey(playlist))
            assertEquals(playlist, value(kernel.execute(PROVIDER, provider.delete, delete, playlist, pending.confirmation)))
            assertEquals(playlist, value(kernel.execute(PROVIDER, provider.delete, delete, playlist, pending.confirmation)))
            assertTrue(provider.playlists.isEmpty())
            assertEquals(listOf("create", "add", "delete"), provider.commits)
        }

    @Test fun cancellationAndAccountSwitchInvalidateConfirmationBeforeWriting() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val playlist = value(kernel.execute(PROVIDER, provider.create, context("create"), Create("Keep")))
            val cancelled = context("cancelled")
            val pending = kernel.execute(PROVIDER, provider.delete, cancelled, playlist) as HarnessResult.Pending
            assertEquals(HarnessResult.Complete(Unit), kernel.cancelWrite(cancelled))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.CANCELLED),
                kernel.execute(PROVIDER, provider.delete, cancelled, playlist, pending.confirmation),
            )

            var activeAccount = 1L
            val old = context("switch").copy(isCurrent = { activeAccount == 1L })
            val confirmation = kernel.execute(PROVIDER, provider.delete, old, playlist) as HarnessResult.Pending
            activeAccount++
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.execute(PROVIDER, provider.delete, old, playlist, confirmation.confirmation),
            )
            val current = context("switch").copy(account = activeAccount)
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.execute(PROVIDER, provider.delete, current, playlist.copy(account = activeAccount), confirmation.confirmation),
            )
            assertTrue(provider.playlists.containsKey(playlist))
            assertEquals(listOf("create"), provider.commits)
        }

    @Test fun timeoutAfterApplyReconcilesWithoutRepeatingTheMutation() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val context = context("create")
            val args = Create("Timed out")
            provider.hangAfterApply = true

            assertNull(withTimeoutOrNull(100) { kernel.execute(PROVIDER, provider.create, context, args) })
            assertEquals(1, provider.playlists.size)
            assertEquals(
                HarnessResult.Complete(provider.playlists.keys.single()),
                kernel.execute(PROVIDER, provider.create, context, args),
            )
            assertEquals(listOf("create"), provider.commits)
            assertEquals(listOf("create"), provider.reconciliations)
        }

    @Test fun expiredOrRevokedConfirmationCannotDelete() =
        runBlocking {
            var now = 0L
            var permitted = true
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration), HarnessWrites(nowMillis = { now }))
            val playlist = value(kernel.execute(PROVIDER, provider.create, context("create"), Create("Retained")))
            val delete = context("delete").copy(allows = { _, _ -> permitted })
            val confirmation = kernel.execute(PROVIDER, provider.delete, delete, playlist) as HarnessResult.Pending
            permitted = false
            assertEquals(
                HarnessResult.Failed(HarnessFailure.FORBIDDEN),
                kernel.execute(PROVIDER, provider.delete, delete, playlist, confirmation.confirmation),
            )
            permitted = true
            now = 15 * 60 * 1000L
            assertEquals(
                HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION),
                kernel.execute(PROVIDER, provider.delete, delete, playlist, confirmation.confirmation),
            )
            assertTrue(provider.playlists.containsKey(playlist))
            assertEquals(listOf("create"), provider.commits)
        }

    @Test fun timeoutBeforeApplyOnlyRetriesOnceProviderProvesNothingChanged() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val context = context("create")
            val args = Create("Try again")
            provider.hangBeforeApply = true

            assertNull(withTimeoutOrNull(100) { kernel.execute(PROVIDER, provider.create, context, args) })
            assertTrue(provider.playlists.isEmpty())
            assertEquals(
                HarnessResult.Failed(HarnessFailure.NOT_APPLIED),
                kernel.execute(PROVIDER, provider.create, context, args),
            )
            provider.hangBeforeApply = false
            assertEquals("playlist-1", value(kernel.execute(PROVIDER, provider.create, context, args)).id)
            assertEquals(listOf("create"), provider.commits)
            assertEquals(listOf("create"), provider.reconciliations)
        }

    @Test fun concurrentDuplicateCannotEnterProviderDuringCommit() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val context = context("duplicate")
            val args = Create("Only one")
            provider.gate = CompletableDeferred()
            val original = async(start = CoroutineStart.UNDISPATCHED) { kernel.execute(PROVIDER, provider.create, context, args) }

            assertFalse(original.isCompleted)
            assertEquals(HarnessResult.Failed(HarnessFailure.IN_FLIGHT), kernel.execute(PROVIDER, provider.create, context, args))
            assertEquals(HarnessResult.Failed(HarnessFailure.IN_FLIGHT), kernel.cancelWrite(context))
            checkNotNull(provider.gate).complete(Unit)
            assertEquals(original.await(), kernel.execute(PROVIDER, provider.create, context, args))
            assertEquals(listOf("duplicate"), provider.commits)
        }

    @Test fun defaultLimitRetainsCompletedAndCancelledRequestsUntilKernelRestart() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val args = Create("Fixture playlist")
            val requests = (1..127).map { context("create-$it") }
            val completed = requests.map { value(kernel.execute(PROVIDER, provider.create, it, args)) }
            val first = requests.first()
            val playlist = completed.first()
            assertEquals(127, provider.commits.size)
            val delete = context("delete-128")
            val pending = kernel.execute(PROVIDER, provider.delete, delete, playlist) as HarnessResult.Pending
            val overflow = context("create-129")
            val limit = HarnessResult.Failed(HarnessFailure.REQUEST_LIMIT)
            assertEquals(limit, kernel.execute(PROVIDER, provider.create, overflow, args))
            assertEquals(HarnessResult.Complete(playlist), kernel.execute(PROVIDER, provider.create, first, args))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.REQUEST_CONFLICT),
                kernel.execute(PROVIDER, provider.create, first, Create("Different title")),
            )
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.execute(PROVIDER, provider.create, first.copy(account = 2), args),
            )
            assertEquals(pending, kernel.execute(PROVIDER, provider.delete, delete, playlist))
            assertEquals(HarnessResult.Complete(Unit), kernel.cancelWrite(delete))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.CANCELLED),
                kernel.execute(PROVIDER, provider.delete, delete, playlist, pending.confirmation),
            )
            assertEquals(limit, kernel.execute(PROVIDER, provider.create, overflow, args))
            assertEquals(completed.toSet(), provider.playlists.keys)
            assertEquals((1..127).map { "create-$it" }, provider.commits)

            val reopened = HarnessKernel(listOf(provider.registration))
            assertEquals(HarnessResult.Failed(HarnessFailure.INVALID_CONFIRMATION), reopened.cancelWrite(delete))
            assertEquals("playlist-128", value(reopened.execute(PROVIDER, provider.create, overflow, args)).id)
            assertEquals((1..127).map { "create-$it" } + "create-129", provider.commits)
        }

    @Test fun saturatedKernelReconcilesAnInterruptedLastSlotWithoutRepeatingTheWrite() =
        runBlocking {
            val provider = PlaylistFixture()
            val kernel = HarnessKernel(listOf(provider.registration))
            val args = Create("Fixture playlist")
            (1..127).forEach { number -> value(kernel.execute(PROVIDER, provider.create, context("create-$number"), args)) }

            val last = context("create-128")
            provider.hangAfterApply = true
            val interrupted = async(start = CoroutineStart.UNDISPATCHED) { kernel.execute(PROVIDER, provider.create, last, args) }
            assertFalse(interrupted.isCompleted)
            assertEquals(128, provider.playlists.size)
            assertEquals(HarnessResult.Failed(HarnessFailure.IN_FLIGHT), kernel.execute(PROVIDER, provider.create, last, args))
            interrupted.cancelAndJoin()
            assertEquals(HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME), kernel.cancelWrite(last))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.REQUEST_LIMIT),
                kernel.execute(PROVIDER, provider.create, context("create-129"), args),
            )
            provider.hangAfterApply = false
            val settled = HarnessResult.Complete(provider.playlists.keys.last())
            assertEquals(settled, kernel.execute(PROVIDER, provider.create, last, args))
            assertEquals(settled, kernel.execute(PROVIDER, provider.create, last, args))
            assertEquals((1..128).map { "create-$it" }, provider.commits)
            assertEquals(listOf("create-128"), provider.reconciliations)
        }

    private data class Create(
        val title: String,
    )

    private data class Add(
        val playlist: HarnessObject,
        val track: HarnessObject,
    )

    private class PlaylistFixture {
        val playlists = mutableMapOf<HarnessObject, List<HarnessObject>>()
        val commits = mutableListOf<String>()
        val reconciliations = mutableListOf<String>()
        var hangAfterApply = false
        var hangBeforeApply = false
        var gate: CompletableDeferred<Unit>? = null
        private val applied = mutableMapOf<String, HarnessObject>()

        val create = HarnessKey<Create, HarnessObject>("playlist.create", HarnessEffect.Write)
        val add =
            HarnessKey<Add, HarnessObject>("playlist.add", HarnessEffect.Write) { provider, context, args ->
                args.track.providerId == provider && args.track.account == context.account && args.track.type == MusicOperations.TRACK_TYPE
            }
        val delete =
            HarnessKey<HarnessObject, HarnessObject>(
                "playlist.delete",
                HarnessEffect.Write,
                requiresConfirmation = true,
            )

        val registration =
            HarnessProvider(
                PROVIDER,
                "Playlists",
                listOf(
                    write(create, { context, _ -> HarnessObject(PROVIDER, "playlist_collection", "root", context.account) }, Create::title) { context, _ ->
                        HarnessObject(PROVIDER, "playlist", "playlist-${playlists.size + 1}", context.account).also {
                            playlists[it] = emptyList()
                        }
                    },
                    write(add, { _, args -> args.playlist }, { JSONArray(listOf(it.track.providerId, it.track.type, it.track.id, it.track.account)).toString() }) { _, args ->
                        val playlist = args.playlist
                        playlists[playlist] = playlists.getValue(playlist) + args.track
                        playlist
                    },
                    write(delete, { _, playlist -> playlist }, { "" }) { _, playlist ->
                        checkNotNull(playlists.remove(playlist))
                        playlist
                    },
                ),
            )

        private fun <P : Any> write(
            key: HarnessKey<P, HarnessObject>,
            target: (HarnessContext, P) -> HarnessObject,
            fingerprint: (P) -> String,
            mutate: (HarnessContext, P) -> HarnessObject,
        ) = HarnessOperation(
            key,
            write =
                HarnessWritePolicy(
                    target,
                    fingerprint,
                    reconcile = { context, _ ->
                        val id = checkNotNull(context.requestId)
                        reconciliations += id
                        applied[id]?.let { HarnessReconciliation.Settled(HarnessResult.Complete(it)) }
                            ?: HarnessReconciliation.NotApplied
                    },
                ),
        ) { context, args ->
            gate?.await()
            if (hangBeforeApply) awaitCancellation()
            val id = checkNotNull(context.requestId)
            commits += id
            val result = mutate(context, args)
            applied[id] = result
            if (hangAfterApply) awaitCancellation()
            HarnessResult.Complete(result)
        }
    }

    private fun context(request: String) = HarnessContext(HarnessCaller.Assistant, "playlists", 1, isCurrent = { true }, requestId = request)

    private fun <T> value(result: HarnessResult<T>): T = (result as HarnessResult.Complete).value

    private companion object {
        const val PROVIDER = "memory-playlists"
    }
}
