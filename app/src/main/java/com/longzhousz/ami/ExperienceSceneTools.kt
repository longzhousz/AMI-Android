package com.longzhousz.ami

import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.scenes.*
import org.json.JSONArray
import org.json.JSONObject

internal const val FIND_SCENE_SOURCES = "find_scene_sources"
internal const val READ_SCENE = "read_listening_scene"
internal const val EDIT_SCENE = "edit_listening_scene"

internal val sceneTools =
    listOf(
        ExperienceChatTool(
            FIND_SCENE_SOURCES,
            "查找制作听歌按钮可用的专辑、歌单和收藏。可按名称查询；同名时让用户选来源。用返回的 ref 指定来源。",
            objectSchema(mapOf("source" to choices("local", "netease"), "query" to type("string"), "offset" to type("integer")), "source"),
        ),
        ExperienceChatTool(
            READ_SCENE,
            "读取当前场景、曲序及候选曲。query 匹配歌名、艺人、专辑；candidateRef 指代确切录音。可翻页。",
            objectSchema(mapOf("query" to type("string"), "offset" to type("integer"))),
        ),
        ExperienceChatTool(
            EDIT_SCENE,
            "新建用 begin 和来源 refs、name、minutes。有草稿时每次操作带最新 draft 和 revision。revise 仅更新传入条件。" +
                "换某首用 replace 与 candidateRef（或本轮已选清单 selectionNumber）；重排用 move；pin 必选、unpin 取消、exclude 以后排除、include 取消排除。" +
                "曲序行号从 1 起。save 默认保存动态规则，mode=fixed 固定当前曲序，仅在明确要求播放时使用 play。",
            objectSchema(
                mapOf(
                    "operation" to choices("begin", "revise", "move", "replace", "pin", "unpin", "exclude", "include", "reroll", "save", "play"),
                    "draft" to type("string"),
                    "revision" to type("integer"),
                    "sources" to type("array").put("items", type("string")).put("maxItems", 24),
                    "name" to type("string"),
                    "minutes" to type("integer").put("minimum", 1).put("maximum", 240),
                    "mode" to choices("dynamic", "fixed"),
                    "selectionNumber" to type("integer"),
                    "number" to type("integer"),
                    "to" to type("integer"),
                    "candidateRef" to type("string"),
                ),
                "operation",
            ),
            mutation = true,
            cancellable = true,
        ),
    )

/** Keep storage keys, account identifiers and file-backed album keys on the device. */
internal class ExperienceSceneTools(
    private val scenes: SceneController,
    private val sources: suspend (SceneSource) -> List<SceneSourceRef>,
    private val available: suspend (SceneSourceRef) -> Boolean,
    private val selectionRef: suspend (ChatSelectedTrack) -> SceneTrackRef? = { null },
) {
    private var session: Long? = null
    private val offered = LinkedHashMap<String, SceneSourceRef>()

    fun context(): JSONObject? =
        scenes.state.value.draft
            ?.let { draftHeader(it) }

    suspend fun execute(
        name: String,
        args: JSONObject,
        origin: ExperienceChatContext,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        if (session != origin.accountSession) {
            offered.clear()
            session = origin.accountSession
        }
        if (!guard()) return ExperienceChatReceipt("stale_page")
        return when (name) {
            FIND_SCENE_SOURCES -> find(args, origin.accountSession, guard)
            READ_SCENE -> read(args)
            EDIT_SCENE -> edit(args, origin, guard)
            else -> invalid()
        }
    }

    private suspend fun find(
        args: JSONObject,
        account: Long,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        val source = SceneSource.entries.firstOrNull { it.name.equals(args.optString("source"), true) } ?: return invalid()
        val query = args.optString("query").trim()
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val matches = sources(source).filter { it.title.contains(query, ignoreCase = true) }
        if (!guard() || session != account) return ExperienceChatReceipt("stale_page")
        val results = JSONArray()
        matches.drop(offset).take(20).forEach { item ->
            val ref = digest(listOf(account, item.source, item.kind, item.owner.orEmpty(), item.id).joinToString("\u0000"))
            offered[ref] = item
            if (offered.size > 256) offered.remove(offered.keys.first())
            results.put(JSONObject().put("ref", ref).put("title", item.title.take(200)).put("kind", item.kind.name))
        }
        val body = JSONObject().put("sources", results)
        if (offset + results.length() < matches.size) body.put("nextOffset", offset + results.length())
        return ExperienceChatReceipt("scene_sources", body)
    }

    private fun read(args: JSONObject): ExperienceChatReceipt {
        val draft = scenes.state.value.draft ?: return ExperienceChatReceipt("scene_no_draft")
        val query = args.optString("query").trim()
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val ranked =
            draft.candidates.asSequence().filter {
                it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
            }
        val page = ranked.drop(offset).take(9).toList()
        val body = summary(draft).put("candidates", JSONArray(page.take(8).map { trackJson(it) }))
        if (page.size > 8 || draft.tracks.size - offset > 8) body.put("nextOffset", offset + 8)
        body.put(
            "rows",
            JSONArray(
                draft.tracks
                    .drop(offset)
                    .take(8)
                    .mapIndexed { index, track -> trackJson(track).put("number", offset + index + 1) },
            ),
        )
        return ExperienceChatReceipt("scene_preview", body)
    }

    private suspend fun edit(
        args: JSONObject,
        origin: ExperienceChatContext,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        val draft = scenes.state.value.draft
        if (!draftMatches(args, draft)) return ExperienceChatReceipt("stale_revision", context() ?: JSONObject())
        val operation = args.optString("operation")
        val result =
            when (operation) {
                "begin", "revise" -> {
                    updateSpec(operation, args, draft, guard) ?: return invalid()
                }

                "save" -> {
                    save(args, draft ?: return invalid(), guard)
                }

                "play" -> {
                    scenes.playDraft(draft?.revision ?: return invalid(), guard)
                }

                "reroll" -> {
                    scenes.reroll(draft?.revision ?: return invalid(), guard)
                }

                else -> {
                    editTracks(operation, args, origin, draft ?: return invalid(), guard) ?: return invalid()
                }
            }
        if (!result) return failed()
        val code =
            when (operation) {
                "save" -> "scene_saved"
                "play" -> "scene_play_requested"
                else -> "scene_draft_changed"
            }
        return ExperienceChatReceipt(
            code,
            scenes.state.value.draft
                ?.let(::summary) ?: JSONObject(),
        )
    }

    private suspend fun updateSpec(
        operation: String,
        args: JSONObject,
        draft: SceneDraft?,
        guard: () -> Boolean,
    ): Boolean? {
        if (operation == "begin") return parseSpec(args, null)?.let { scenes.begin(it, guard) }
        if (draft == null) return null
        val spec = parseSpec(args, draft.spec) ?: return null
        return scenes.revise(spec, draft.revision, guard)
    }

    private fun draftMatches(
        args: JSONObject,
        draft: SceneDraft?,
    ): Boolean {
        if (draft == null) return !args.has("draft")
        return args.optString("draft") == draft.id && args.optLong("revision", -1) == draft.revision
    }

    private suspend fun parseSpec(
        args: JSONObject,
        base: SceneSpec?,
    ): SceneSpec? {
        val refs =
            if (args.has("sources")) {
                val keys = args.optJSONArray("sources") ?: return null
                if (keys.length() !in 1..24) return null
                (0 until keys.length()).map { offered[keys.optString(it)]?.takeIf { source -> available(source) } ?: return null }.distinct()
            } else {
                base?.sources ?: return null
            }
        val minutes = args.optInt("minutes", base?.targetMinutes ?: 0)
        val title = args.optString("name", base?.name.orEmpty()).trim()
        val mode = mode(args, base?.mode ?: SceneMode.DYNAMIC) ?: return null
        return SceneSpec(title, refs, minutes, mode).takeIf { it.problem() == null }
    }

    private suspend fun save(
        args: JSONObject,
        draft: SceneDraft,
        guard: () -> Boolean,
    ): Boolean {
        val mode = mode(args, draft.spec.mode) ?: return false
        return scenes.save(draft.revision, mode, guard)
    }

    private suspend fun resolveCandidate(
        args: JSONObject,
        origin: ExperienceChatContext,
        draft: SceneDraft,
    ): SceneTrackRef? {
        if (args.has("selectionNumber")) {
            val track = origin.trackSelection?.tracks?.getOrNull(args.optInt("selectionNumber") - 1) ?: return null
            val ref = selectionRef(track) ?: return null
            return ref.takeIf { draft.candidates.any { track -> track.ref == ref } }
        }
        val token = args.optString("candidateRef")
        return draft.candidates.firstOrNull { trackToken(it.ref) == token }?.ref
    }

    private suspend fun editTracks(
        op: String,
        args: JSONObject,
        origin: ExperienceChatContext,
        draft: SceneDraft,
        guard: () -> Boolean,
    ): Boolean? {
        val row = args.optInt("number", 0) - 1
        val revision = draft.revision
        if (op == "move") return scenes.move(revision, row, args.optInt("to", 0) - 1, guard)
        val choice = if (args.has("candidateRef") || args.has("selectionNumber")) resolveCandidate(args, origin, draft) ?: return null else null
        val current = draft.tracks.getOrNull(row)?.ref
        val target = choice ?: current ?: return null
        return when (op) {
            "replace" -> scenes.replace(revision, current ?: return null, choice, guard)
            "pin", "unpin" -> if ((target in draft.pinned) == (op == "pin")) true else scenes.pin(revision, target, guard)
            "exclude" -> scenes.exclude(revision, target, guard)
            "include" -> scenes.include(revision, target, guard)
            else -> null
        }
    }

    private fun failed() =
        ExperienceChatReceipt(
            "scene_update_failed",
            JSONObject().put(
                "reason",
                scenes.state.value.error
                    .orEmpty(),
            ),
        )

    private fun invalid() = ExperienceChatReceipt("invalid_arguments")

    private fun mode(
        args: JSONObject,
        default: SceneMode,
    ): SceneMode? = if (args.has("mode")) SceneMode.entries.firstOrNull { it.name.equals(args.optString("mode"), true) } else default

    private fun draftHeader(draft: SceneDraft) =
        JSONObject()
            .put("draft", draft.id)
            .put("revision", draft.revision)
            .put("minutes", draft.spec.targetMinutes)
            .put("mode", draft.spec.mode.name)
            .put("count", draft.tracks.size)
            .put("actualMillis", draft.totalDurationMs)

    private fun summary(draft: SceneDraft) =
        draftHeader(draft)
            .put("name", draft.spec.name)
            .put("sources", JSONArray(draft.spec.sources.map { it.title.take(100) }))
            .put("firstRows", JSONArray(draft.tracks.take(3).mapIndexed { i, track -> trackJson(track).put("number", i + 1).put("required", track.ref in draft.pinned) }))

    private fun trackToken(ref: SceneTrackRef) = digest(listOf(ref.source, ref.id, ref.owner.orEmpty()).joinToString("\u0000"))

    private fun trackJson(track: SceneTrack) =
        JSONObject()
            .put("candidateRef", trackToken(track.ref))
            .put("title", track.title.take(120))
            .put("artist", track.artist.take(100))
            .put("album", track.album.take(120))
            .put("durationMs", track.durationMs)
}
