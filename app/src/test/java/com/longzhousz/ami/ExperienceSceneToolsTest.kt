package com.longzhousz.ami

import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.SceneCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExperienceSceneToolsTest {
    private val session = ExperienceChatContext(7, 9, JSONObject())
    private val local = SceneSourceRef(SceneSource.LOCAL, SceneSourceKind.ALBUM, "/private/private-fixture-directory/本地", "山海")
    private val remote = SceneSourceRef(SceneSource.NETEASE, SceneSourceKind.ALBUM, "cloud-private-album-id", "山海", "sensitive-account-scope")

    private class Storage : ScenePersistence {
        private var bytes = "[]"
        var writes = 0

        override suspend fun load() = if (bytes == "[]") emptyList() else SceneCodec.decode(bytes)

        override suspend fun save(scenes: List<SavedScene>) {
            writes++
            bytes = SceneCodec.encode(scenes)
        }
    }

    private inner class Catalog : SceneGateway {
        var played = emptyList<SceneTrackRef>()

        override suspend fun sources(source: SceneSource) = listOf(local, remote).filter { it.source == source }

        override suspend fun isAvailable(source: SceneSourceRef) = source == local || source == remote

        override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> =
            List(3) { index ->
                val label = if (source == local) "录音室" else "现场"
                val ref = SceneTrackRef(source.source, "${source.id}/sensitive-track-$index", source.owner)
                SceneTrack(ref, "同一首歌", "艺人", "$label $index", 600_000)
            }

        override suspend fun play(
            tracks: List<SceneTrackRef>,
            guard: () -> Boolean,
        ): Boolean {
            if (!guard()) return false
            played = tracks
            return true
        }
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private fun checkPrivacy(response: ExperienceChatReceipt): ExperienceChatReceipt {
        val message = response.body.toString() + response.detail
        for (secret in listOf("private-fixture-directory", "sensitive-account-scope", "cloud-private-album-id", "sensitive-track")) {
            assertFalse("storage identifiers escaped into a model receipt", secret in message)
        }
        return response
    }

    @Test fun successiveToolCallsReplaceOneRecordingPinItChangeBudgetAndSaveTheExactPreview() =
        runBlocking {
            val storage = Storage()
            val catalog = Catalog()
            val controller = SceneController(this, storage, catalog)
            val tools = ExperienceSceneTools(controller, catalog::sources, catalog::isAvailable)

            suspend fun call(
                tool: String,
                args: JSONObject = JSONObject(),
            ) = checkPrivacy(tools.execute(tool, args, session) { true })

            suspend fun edit(args: JSONObject) = call(EDIT_SCENE, args)

            fun operation(op: String): JSONObject {
                val summary = tools.context()!!
                return JSONObject().put("draft", summary.getString("draft")).put("revision", summary.getLong("revision")).put("operation", op)
            }

            val refs = JSONArray()
            for (provider in listOf("local", "netease")) {
                val found = call(FIND_SCENE_SOURCES, JSONObject().put("source", provider).put("query", "山海"))
                assertEquals("scene_sources", found.code)
                refs.put(
                    found.body
                        .getJSONArray("sources")
                        .getJSONObject(0)
                        .getString("ref"),
                )
            }
            assertNotEquals(refs.getString(0), refs.getString(1))
            val begin =
                JSONObject()
                    .put("operation", "begin")
                    .put("sources", refs)
                    .put("name", "通勤")
                    .put("minutes", 30)
            assertEquals("scene_draft_changed", edit(begin).code)
            val passiveContext = requireNotNull(tools.context())
            assertFalse(passiveContext.has("sources"))
            assertFalse(passiveContext.has("firstRows"))
            assertFalse(passiveContext.has("name"))
            assertEquals(1_800_000L, passiveContext.getLong("actualMillis"))
            val read = call(READ_SCENE, JSONObject().put("query", "同一首歌"))
            val choices = read.body.getJSONArray("candidates").objects()
            assertEquals(6, choices.size)
            assertEquals(6, choices.map { it.getString("candidateRef") }.toSet().size)
            assertEquals(6, choices.map { it.getString("album") }.toSet().size)
            val current =
                read.body
                    .getJSONArray("rows")
                    .objects()
                    .map { it.getString("candidateRef") }
            val replacement = choices.first { it.getString("candidateRef") !in current }
            val candidate = replacement.getString("candidateRef")

            val stale = operation("move").put("number", 1).put("to", 3)
            assertEquals("scene_draft_changed", edit(operation("replace").put("number", 2).put("candidateRef", candidate)).code)
            val afterReplace =
                call(READ_SCENE)
                    .body
                    .getJSONArray("rows")
                    .objects()
                    .map { it.getString("candidateRef") }
            assertEquals(listOf(current[0], candidate, current[2]), afterReplace)
            assertEquals("stale_revision", edit(stale).code)
            assertEquals("scene_draft_changed", edit(operation("pin").put("candidateRef", candidate)).code)
            assertEquals("scene_draft_changed", edit(operation("revise").put("minutes", 20)).code)
            val shorter = call(READ_SCENE).body
            assertEquals(1_200_000L, shorter.getLong("actualMillis"))
            assertEquals(candidate, shorter.getJSONArray("rows").getJSONObject(0).getString("candidateRef"))
            assertEquals("scene_draft_changed", edit(operation("move").put("number", 1).put("to", 2)).code)
            val finalDraft = controller.state.value.draft!!
            val expected = finalDraft.tracks.map { it.ref }
            val id = finalDraft.id
            assertEquals("scene_saved", edit(operation("save").put("mode", "fixed")).code)
            assertTrue(catalog.played.isEmpty())
            assertEquals(
                expected,
                controller.state.value.saved
                    .single()
                    .tracks
                    .map { it.ref },
            )

            val restored = SceneController(this, storage, catalog)
            restored.state.first { it.ready }
            assertEquals(
                SceneMode.FIXED,
                restored.state.value.saved
                    .single()
                    .spec.mode,
            )
            assertTrue(restored.play(id))
            assertEquals(expected, catalog.played)
            assertTrue(restored.edit(id))
            assertEquals(
                expected,
                restored.state.value.draft!!
                    .tracks
                    .map { it.ref },
            )
        }

    @Test fun assistantCanExcludeAnUnselectedRecordingAndReviewBothListsWithoutPlaying() =
        runBlocking {
            val catalog = Catalog()
            val controller = SceneController(this, Storage(), catalog)
            val tools = ExperienceSceneTools(controller, catalog::sources, catalog::isAvailable)
            val spec = SceneSpec("练习", listOf(local, remote), 10)
            assertTrue(controller.begin(spec))

            suspend fun choices(action: String): List<JSONObject> {
                val query = JSONObject().put("forAction", action).put("query", "同一首歌  艺人")
                val result = checkPrivacy(tools.execute(READ_SCENE, query, session) { true })
                assertEquals("scene_preview", result.code)
                assertEquals(0, result.body.getJSONArray("rows").length())
                assertFalse(result.body.has("nextOffset"))
                return result.body.getJSONArray("candidates").objects()
            }
            val order =
                controller.state.value.draft!!
                    .tracks
            val token = choices("replace").first().getString("candidateRef")

            suspend fun edit(
                action: String,
                origin: ExperienceChatContext = session,
            ): String {
                val state = controller.state.value.draft!!
                val args =
                    JSONObject()
                        .put("operation", action)
                        .put("candidateRef", token)
                        .put("draft", state.id)
                        .put("revision", state.revision)
                return checkPrivacy(tools.execute(EDIT_SCENE, args, origin) { true }).code
            }
            assertEquals("scene_draft_changed", edit("exclude"))
            assertEquals(
                order,
                controller.state.value.draft!!
                    .tracks,
            )
            assertEquals(1, tools.context()!!.getInt("excludedCount"))
            assertTrue(choices("replace").none { it.getString("candidateRef") == token })
            val excluded = choices("include").single()
            assertTrue(excluded.getBoolean("excluded"))
            assertEquals(token, excluded.getString("candidateRef"))
            assertEquals("scene_draft_changed", edit("include"))
            assertTrue(choices("include").isEmpty())
            assertEquals("scene_draft_changed", edit("pin"))
            val pinned = choices("unpin").single()
            assertTrue(pinned.getBoolean("required"))
            assertEquals(1, tools.context()!!.getInt("requiredCount"))
            assertEquals(token, pinned.getString("candidateRef"))
            assertTrue(choices("pin").none { it.getString("candidateRef") == token })
            assertEquals("scene_draft_changed", edit("unpin"))
            assertTrue(choices("unpin").isEmpty())
            assertEquals("invalid_arguments", tools.execute(READ_SCENE, JSONObject().put("forAction", "play"), session) { true }.code)
            var checks = 0
            assertEquals("stale_page", tools.execute(READ_SCENE, JSONObject(), session) { ++checks == 1 }.code)
            assertEquals("invalid_arguments", edit("exclude", session.copy(accountSession = 11)))
            assertTrue(catalog.played.isEmpty())
        }

    @Test fun fullPagesOfLongTitlesFitTheModelReceiptAndKeepAbsoluteRowNumbers() =
        runBlocking {
            val sources = List(24) { local.copy(id = "local-$it", title = "山".repeat(100)) }
            val library =
                object : SceneGateway by Catalog() {
                    override suspend fun isAvailable(source: SceneSourceRef) = source in sources

                    override suspend fun tracks(source: SceneSourceRef): List<SceneTrack> = listOf(SceneTrack(SceneTrackRef(source.source, source.id), "风".repeat(120), "人".repeat(100), "海".repeat(120), 60_000))
                }
            val controller = SceneController(this, Storage(), library)
            val tools = ExperienceSceneTools(controller, library::sources, library::isAvailable)
            assertTrue(controller.begin(SceneSpec("山".repeat(80), sources, 24)))
            val seen = mutableSetOf<String>()
            for (offset in listOf(0, 8, 16)) {
                val result = tools.execute(READ_SCENE, JSONObject().put("offset", offset), session) { true }
                val body = JSONObject(result.modelPayload(12_000)).getJSONObject("body")
                val rows = body.getJSONArray("rows").objects()
                assertEquals((offset + 1..offset + 8).toList(), rows.map { it.getInt("number") })
                assertEquals(if (offset == 16) -1 else offset + 8, body.optInt("nextOffset", -1))
                for (candidate in body.getJSONArray("candidates").objects()) assertTrue(seen.add(candidate.getString("candidateRef")))
            }
            assertEquals(24, seen.size)
        }

    @Test fun referencesMustBeOfferedForTheCurrentAccountAndPage() =
        runBlocking {
            val catalog = Catalog()
            val controller = SceneController(this, Storage(), catalog)
            val tools = ExperienceSceneTools(controller, catalog::sources, catalog::isAvailable)
            val find = JSONObject().put("source", "netease")
            val result = checkPrivacy(tools.execute(FIND_SCENE_SOURCES, find, session) { true })
            val source =
                result.body
                    .getJSONArray("sources")
                    .getJSONObject(0)
                    .getString("ref")
            val begin =
                JSONObject()
                    .put("operation", "begin")
                    .put("name", "通勤")
                    .put("minutes", 30)
                    .put("sources", JSONArray().put(source))
            val nextSession = session.copy(accountSession = 10)
            assertEquals("stale_page", tools.execute(EDIT_SCENE, begin, session) { false }.code)
            assertEquals("invalid_arguments", tools.execute(EDIT_SCENE, begin, nextSession) { true }.code)
            assertNull(controller.state.value.draft)
            assertTrue(catalog.played.isEmpty())
        }

    @Test fun chatRuntimeBuildsAButtonEditsItsBudgetAndCommitsOneStoreWriteForRetriedCalls() =
        runBlocking {
            val store = Storage()
            val catalog = Catalog()
            val controller = SceneController(this, store, catalog)
            val native = ExperienceSceneTools(controller, catalog::sources, catalog::isAvailable)
            val executions = mutableListOf<String>()
            val host =
                object : ExperienceChatHost {
                    override fun context() =
                        session.copy(
                            info = JSONObject().put("page", "library").put("listeningScene", native.context()),
                            tools = sceneTools.associateBy { it.name },
                        )

                    override suspend fun execute(
                        name: String,
                        arguments: JSONObject,
                        origin: ExperienceChatContext,
                    ): ExperienceChatReceipt {
                        executions += arguments.optString("operation", name)
                        return native.execute(name, arguments, origin) { true }
                    }
                }

            fun List<JSONObject>.latestSummary(): JSONObject {
                val page = last { it.optString("content").startsWith("""{"pageData":""") }
                return JSONObject(page.getString("content")).getJSONObject("pageData").getJSONObject("listeningScene")
            }

            fun modelCall(
                name: String,
                args: JSONObject,
                id: String = name,
            ) = ExperienceChatCall(id, name, args.toString())

            fun operation(
                summary: JSONObject,
                action: String,
            ) = JSONObject().put("operation", action).put("draft", summary.getString("draft")).put("revision", summary.getLong("revision"))

            val create = "从我本地的山海专辑里挑半小时，做一个通勤按钮。"
            val adjust = "改成二十分钟。"
            val save = "按这个固定曲序保存。"
            var step = 0
            val client =
                ExperienceChatClient { _, messages, definitions ->
                    assertTrue(definitions.any { it.getJSONObject("function").getString("name") == EDIT_SCENE })
                    val last = messages.last()
                    when (++step) {
                        1 -> {
                            assertEquals(create, last.getString("content"))
                            ExperienceChatReply(null, listOf(modelCall(FIND_SCENE_SOURCES, JSONObject().put("source", "local").put("query", "山海"))))
                        }

                        2 -> {
                            val result = JSONObject(last.getString("content"))
                            assertEquals("scene_sources", result.getString("code"))
                            val ref =
                                result
                                    .getJSONObject("body")
                                    .getJSONArray("sources")
                                    .getJSONObject(0)
                                    .getString("ref")
                            val args =
                                JSONObject()
                                    .put("operation", "begin")
                                    .put("name", "通勤")
                                    .put("minutes", 30)
                                    .put("sources", JSONArray().put(ref))
                            ExperienceChatReply(null, listOf(modelCall(EDIT_SCENE, args)))
                        }

                        3, 5 -> {
                            assertEquals("scene_draft_changed", JSONObject(last.getString("content")).getString("code"))
                            ExperienceChatReply("草稿已更新。")
                        }

                        4 -> {
                            assertEquals(adjust, last.getString("content"))
                            val summary = messages.latestSummary()
                            assertEquals(30, summary.getInt("minutes"))
                            ExperienceChatReply(null, listOf(modelCall(EDIT_SCENE, operation(summary, "revise").put("minutes", 20))))
                        }

                        6 -> {
                            assertEquals(save, last.getString("content"))
                            val summary = messages.latestSummary()
                            assertEquals(20, summary.getInt("minutes"))
                            val command = modelCall(EDIT_SCENE, operation(summary, "save").put("mode", "fixed"), "commit-button")
                            ExperienceChatReply(null, listOf(command, command))
                        }

                        7 -> {
                            val returned = messages.filter { it.optString("tool_call_id") == "commit-button" }
                            assertEquals(2, returned.size)
                            assertTrue(returned.all { JSONObject(it.getString("content")).getString("code") == "scene_saved" })
                            ExperienceChatReply("已保存。")
                        }

                        else -> {
                            error("Unexpected model request")
                        }
                    }
                }

            val holder = ExperienceChatHolder(this, client, { "fixture" }, host, KotlinExperienceTurnRuntime)

            suspend fun submit(message: String) {
                holder.send(message)
                withTimeout(5_000) { holder.state.first { !it.running } }
            }
            submit(create)
            submit(adjust)
            val draft = controller.state.value.draft!!
            val order = draft.tracks.map { it.ref }
            submit(save)
            val receipts =
                holder.state.value.messages
                    .filter { it.kind == ExperienceChatMessageKind.RECEIPT }
                    .map { it.code }
            assertEquals(listOf("scene_draft_changed", "scene_draft_changed", "scene_saved"), receipts)
            assertEquals(listOf(FIND_SCENE_SOURCES, "begin", "revise", "save"), executions)
            assertEquals(1, store.writes)
            val restored = SceneController(this, store, catalog)
            restored.state.first { it.ready }
            assertTrue(restored.play(draft.id))
            assertEquals(order, catalog.played)
        }
}
