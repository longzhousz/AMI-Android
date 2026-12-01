package com.longzhousz.ami.data

import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessContext
import com.longzhousz.ami.core.harness.HarnessFailure
import com.longzhousz.ami.core.harness.HarnessKernel
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.PlaylistChange
import com.longzhousz.ami.core.harness.PlaylistOperations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class NeteasePlaylistGatewayTest {
    @Test fun listAndMutationsKeepExactRecordingOrderAndProtectOtherPlaylists() =
        runBlocking {
            val fixture = Fixture()
            val gateway = fixture.gateway()
            val context = context("modify")
            assertEquals(listOf("1", "2"), complete(gateway.list(context)).map { it.id })
            assertEquals(
                listOf("31", "33"),
                complete(gateway.read(context, "2")).tracks.map { it.target.id },
            )
            for (protected in listOf("3", "4", "5")) {
                assertEquals(HarnessResult.Failed("playlist_unavailable"), gateway.mutate(context, PlaylistChange.Delete(protected)))
            }
            assertTrue(fixture.writes.isEmpty())

            assertEquals("Renamed", complete(gateway.mutate(context, PlaylistChange.Rename("2", "Renamed"))).name)
            val add = PlaylistChange.Add("2", "32")
            assertEquals(3, complete(gateway.mutate(context, add)).count)
            assertEquals(3, complete(gateway.mutate(context, add)).count)
            assertEquals(
                HarnessResult.Failed("playlist_order_mismatch"),
                gateway.mutate(context, PlaylistChange.Reorder("2", listOf("33", "31"))),
            )
            assertEquals(
                HarnessResult.Failed("playlist_changed"),
                gateway.mutate(context, PlaylistChange.Reorder("2", listOf("33", "32", "31"), expectedCurrentTrackIds = listOf("31", "32", "33"))),
            )
            assertEquals(listOf("32", "31", "33"), fixture.playlists.getValue("2").tracks)
            complete(gateway.mutate(context, PlaylistChange.Reorder("2", listOf("33", "32", "31"))))
            complete(gateway.mutate(context, PlaylistChange.Remove("2", "32")))
            val actual = complete(gateway.read(context, "2"))
            assertEquals("Renamed", actual.playlist.name)
            assertEquals(listOf("33", "31"), actual.tracks.map { it.target.id })
            assertFalse(actual.tracks.first().available)
            assertEquals(listOf("31"), fixture.playlists.getValue("1").tracks)
            assertEquals(listOf("playlist/update/name", "add", "update", "del"), fixture.writes)
        }

    @Test fun deleteConfirmationAndSecondAuthorizationCannotAffectAnotherAccount() =
        runBlocking {
            val fixture = Fixture()
            val kernel = fixture.kernel()
            val context = context("delete")
            val action = PlaylistChange.Delete("2")
            val confirmation = kernel.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Delete, context, action) as HarnessResult.Pending
            val denied = context.copy(allows = { _, _ -> false })
            assertEquals(
                HarnessResult.Failed(HarnessFailure.FORBIDDEN),
                kernel.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Delete, denied, action, confirmation.confirmation),
            )
            val newAccount = context.copy(account = 6L)
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Delete, newAccount, action, confirmation.confirmation),
            )
            assertTrue(fixture.writes.isEmpty())
            assertEquals(
                "2",
                complete(kernel.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Delete, context, action, confirmation.confirmation)).id,
            )
            assertEquals(listOf("1"), complete(fixture.gateway().list(context)).map { it.id })
            assertEquals(listOf("playlist/remove"), fixture.writes)
        }

    @Test fun lostPrivateCreateIsReconciledAfterCancellationAndProcessRestart() =
        runBlocking {
            val fixture = Fixture()
            val context = context("create-once")
            val change = PlaylistChange.Create("Identical title")
            fixture.createFailure = CancellationException("fixture")
            try {
                fixture.kernel().execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Edit, context, change)
                fail("Cancellation swallowed")
            } catch (_: CancellationException) {
            }
            val staged = fixture.playlists.entries.single { it.value.name.startsWith("AMI-") }
            val stagedId = staged.key
            assertTrue(staged.value.isPrivate)
            assertFalse(checkNotNull(fixture.receipts).contains("Identical title"))
            val kernelAfterRestart = fixture.kernel()
            fixture.owner = "303"
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernelAfterRestart.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Edit, context.copy(account = 7L), change),
            )
            assertEquals(listOf("playlist/create"), fixture.writes)
            fixture.owner = "101"
            val sameAccountRestart = fixture.kernel()
            val rotated = context.copy(sessionId = "bridge-after-restart")
            assertEquals(stagedId, complete(sameAccountRestart.execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Edit, rotated, change)).id)
            assertEquals(stagedId, complete(fixture.kernel().execute(NETEASE_HARNESS_SOURCE, PlaylistOperations.Edit, context, change)).id)
            assertEquals("Identical title", fixture.playlists.getValue(stagedId).name)
            assertEquals(3, fixture.playlists.values.count { it.name == "Identical title" })
            assertEquals(listOf("playlist/create", "playlist/update/name"), fixture.writes)
        }

    @Test fun uncertainCreateWithoutMarkerAndIncompleteDeleteReadbackFailClosed() =
        runBlocking {
            val fixture = Fixture()
            val change = PlaylistChange.Create("May not have arrived")
            val context = context("unknown")
            fixture.rejectedBeforeCreate = true
            assertEquals(HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME), fixture.gateway().mutate(context, change))
            fixture.rejectedBeforeCreate = false
            assertEquals(HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME), fixture.gateway().mutate(context, change))
            assertEquals(listOf("playlist/create"), fixture.writes)
            fixture.truncatedList = true
            assertEquals(
                HarnessResult.Failed(HarnessFailure.UNKNOWN_OUTCOME),
                fixture.gateway().mutate(context("delete"), PlaylistChange.Delete("2")),
            )
            assertEquals(listOf("playlist/create", "playlist/remove"), fixture.writes)
        }

    @Test fun contextRevokedDuringOwnedTargetReadNeverReachesWrite() =
        runBlocking {
            val fixture = Fixture()
            var granted = true
            fixture.afterDetail = { granted = false }
            val context = context("revoke").copy(allows = { _, _ -> granted })
            assertEquals(
                HarnessResult.Failed(HarnessFailure.FORBIDDEN),
                fixture.gateway().mutate(context, PlaylistChange.Rename("1", "New name")),
            )
            assertTrue(fixture.writes.isEmpty())
        }

    private class Fixture {
        data class Entry(
            var name: String,
            var tracks: List<String>,
            val owner: String = "101",
            val specialType: Int = 0,
            val subscribed: Boolean = false,
            val isPrivate: Boolean = false,
        ) {
            fun writable(current: String) = owner == current && specialType == 0 && !subscribed
        }

        val playlists =
            linkedMapOf(
                "1" to Entry("Identical title", listOf("31")),
                "2" to Entry("Identical title", listOf("31", "33")),
                "3" to Entry("Hearted", listOf("32"), specialType = 5),
                "4" to Entry("Other listener", listOf("32"), owner = "202"),
                "5" to Entry("Subscribed", emptyList(), subscribed = true),
            )
        val writes = mutableListOf<String>()
        var owner = "101"
        var createFailure: Exception? = null
        var rejectedBeforeCreate = false
        var truncatedList = false
        var afterDetail: () -> Unit = {}
        var receipts: String? = null

        fun gateway() =
            NeteasePlaylistGateway(
                openSession = { caller, authorize ->
                    NeteasePlaylistSession(
                        owner,
                        "digest-$owner",
                        ::post,
                        ::list,
                        { ids ->
                            ids.map { id ->
                                MusicCandidate(
                                    HarnessObject(NETEASE_HARNESS_SOURCE, MusicOperations.TRACK_TYPE, id, caller.account),
                                    "A version",
                                    "An artist",
                                    "An album",
                                    id != "33",
                                )
                            }
                        },
                        authorize,
                    )
                },
                creates = NeteasePlaylistCreateJournal({ receipts }, { receipts = it }),
                invalidate = { _, _ -> },
                publish = { _, _, _ -> },
            )

        fun kernel() = HarnessKernel(listOf(PlaylistOperations.register(HarnessProvider(NETEASE_HARNESS_SOURCE, "网易云", emptyList()), gateway())))

        private fun list(): JSONObject =
            JSONObject()
                .put(
                    "playlists",
                    JSONArray(
                        playlists.map { (id, row) ->
                            JSONObject()
                                .put("id", id)
                                .put("title", row.name)
                                .put("count", row.tracks.size)
                                .put("writable", row.writable(owner))
                        },
                    ),
                ).put("more", truncatedList)

        private fun detail(id: String): JSONObject {
            val entry = playlists[id] ?: throw NeteaseRequestRejected(404)
            afterDetail()
            return JSONObject().put(
                "playlist",
                JSONObject()
                    .put("id", id.toLong())
                    .put("name", entry.name)
                    .put("creator", JSONObject().put("userId", entry.owner.toLong()))
                    .put("specialType", entry.specialType)
                    .put("subscribed", entry.subscribed)
                    .put("trackCount", entry.tracks.size)
                    .put("trackIds", JSONArray(entry.tracks.map { JSONObject().put("id", it.toLong()) })),
            )
        }

        private fun post(
            path: String,
            arg: JSONObject,
        ): JSONObject =
            when (path) {
                "v6/playlist/detail" -> {
                    detail(arg.getString("id"))
                }

                "playlist/create" -> {
                    create(arg)
                }

                "playlist/update/name" -> {
                    writes += path
                    playlists.getValue(arg.getString("id")).name = arg.getString("name")
                    JSONObject().put("code", 200)
                }

                "playlist/manipulate/tracks" -> {
                    changeTracks(arg)
                }

                "playlist/remove" -> {
                    writes += path
                    checkNotNull(playlists.remove(JSONArray(arg.getString("ids")).getLong(0).toString()))
                    JSONObject().put("code", 200)
                }

                else -> {
                    error("Unexpected playlist request")
                }
            }

        private fun create(arg: JSONObject): JSONObject {
            writes += "playlist/create"
            if (rejectedBeforeCreate) throw IOException("fixture")
            val id = (20 + playlists.size).toString()
            playlists[id] = Entry(arg.getString("name"), emptyList(), owner, isPrivate = arg.getString("privacy") == "10")
            createFailure?.let { throw it }
            return JSONObject().put("playlist", JSONObject().put("id", id.toLong()))
        }

        private fun changeTracks(arg: JSONObject): JSONObject {
            val operation = arg.getString("op")
            writes += operation
            val ids = JSONArray(arg.getString("trackIds")).let { json -> (0 until json.length()).map(json::getString) }
            val row = playlists.getValue(arg.getString("pid"))
            row.tracks =
                when (operation) {
                    "add" -> ids + row.tracks
                    "del" -> row.tracks - ids.toSet()
                    "update" -> ids
                    else -> error("Unexpected track operation")
                }
            return JSONObject().put("code", 200)
        }
    }

    private fun context(request: String) = HarnessContext(HarnessCaller.Bridge, "bridge", 5L, { true }, requestId = request)

    private fun <T> complete(result: HarnessResult<T>): T = (result as HarnessResult.Complete).value
}
