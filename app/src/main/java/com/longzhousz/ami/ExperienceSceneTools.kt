package com.longzhousz.ami

import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
            "读取当前场景与曲序。query 可组合歌名、艺人、专辑。可选 forAction 只列该操作的候选曲，unpin 看必听，include 看已排除，replace 看可替换曲目。沿用 nextOffset 翻页。用最新返回的 candidateRef 指定录音。",
            objectSchema(mapOf("query" to type("string"), "offset" to type("integer"), "forAction" to choices("pin", "unpin", "replace", "exclude", "include"))),
        ),
        ExperienceChatTool(
            EDIT_SCENE,
            "新建用 begin 和来源 refs、name、minutes。有草稿时每次操作带最新 draft 和 revision。revise 仅更新传入条件。" +
                "用 replace 换歌，可传 candidateRef 或本轮 selectionNumber，不传时选时长最接近的。move 重排，pin 必选，unpin 取消，exclude 排除候选曲，include 取消排除。" +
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
    private val offered = sceneReferences<SceneSourceRef>()
    private val recordings = sceneReferences<Pair<String, SceneTrackRef>>()

    fun context(): JSONObject? =
        scenes.state.value.draft
            ?.let { draftHeader(it) }

    suspend fun execute(
        name: String,
        args: JSONObject,
        origin: ExperienceChatContext,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        if (!guard()) return ExperienceChatReceipt("stale_page")
        if (session != origin.accountSession) {
            offered.clear()
            recordings.clear()
            session = origin.accountSession
        }
        return when (name) {
            FIND_SCENE_SOURCES -> find(args, origin.accountSession, guard)
            READ_SCENE -> read(args, guard)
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
        val options = sources(source)
        val page = withContext(Dispatchers.Default) { options.findSources(query, offset, 21) }
        if (!guard() || session != account) return ExperienceChatReceipt("stale_page")
        val results = JSONArray()
        page.take(20).forEach { item ->
            val ref = digest(listOf(account, item.source, item.kind, item.owner.orEmpty(), item.id).joinToString("\u0000"))
            offered[ref] = item
            results.put(JSONObject().put("ref", ref).put("title", item.title.take(200)).put("kind", item.kind.name))
        }
        val body = JSONObject().put("sources", results)
        if (page.size > 20) body.put("nextOffset", offset + 20)
        return ExperienceChatReceipt("scene_sources", body)
    }

    private suspend fun read(
        args: JSONObject,
        guard: () -> Boolean,
    ): ExperienceChatReceipt {
        val draft = scenes.state.value.draft ?: return ExperienceChatReceipt("scene_no_draft")
        val action =
            if (args.has("forAction")) {
                ScenePick.entries.firstOrNull { it.name.equals(args.optString("forAction"), true) } ?: return invalid()
            } else {
                null
            }
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val query = args.optString("query")
        val page = withContext(Dispatchers.Default) { draft.findTracks(query, action, offset, 9) }
        if (!guard()) return ExperienceChatReceipt("stale_page")
        if (draft !== scenes.state.value.draft) return ExperienceChatReceipt("stale_revision", context() ?: JSONObject())
        val body = description(draft)
        val candidates = JSONArray()
        page.take(8).forEach { ref -> candidates.put(draft.trackJson(ref, draft.candidates[ref])) }
        body.put("candidates", candidates)
        if (page.size > 8 || (action == null && draft.tracks.size - offset > 8)) body.put("nextOffset", offset + 8)
        val rows = JSONArray()
        if (action == null) {
            val end = offset + (draft.tracks.size - offset).coerceIn(0, 8)
            for (index in offset until end) {
                val track = draft.tracks[index]
                rows.put(draft.trackJson(track.ref, track).put("number", index + 1))
            }
        }
        body.put("rows", rows)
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
            return ref.takeIf { it in draft.candidates }
        }
        val (id, ref) = recordings[args.optString("candidateRef")] ?: return null
        if (draft.id != id) return null
        return when (args.optString("operation")) {
            "include" -> ref.takeIf { it in draft.excluded }
            "unpin" -> ref.takeIf { it in draft.pinned || it in draft.candidates }
            else -> ref.takeIf { it in draft.candidates }
        }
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
            .put("requiredCount", draft.pinned.size)
            .put("excludedCount", draft.excluded.size)
            .put("actualMillis", draft.totalDurationMs)

    private fun description(draft: SceneDraft) =
        draftHeader(draft)
            .put("name", draft.spec.name)
            .put("sources", JSONArray(draft.spec.sources.map { it.title.take(100) }))

    private fun summary(draft: SceneDraft) =
        description(draft)
            .put("firstRows", JSONArray(draft.tracks.take(3).mapIndexed { i, track -> draft.trackJson(track.ref, track).put("number", i + 1) }))

    private fun SceneDraft.trackJson(
        ref: SceneTrackRef,
        track: SceneTrack?,
    ): JSONObject {
        val token = digest(listOf(id, ref.source, ref.id, ref.owner.orEmpty()).joinToString("\u0000"))
        recordings[token] = id to ref
        val body =
            JSONObject()
                .put("candidateRef", token)
                .put("source", ref.source.name.lowercase())
                .put("required", ref in pinned)
                .put("excluded", ref in excluded)
        if (track == null) return body.put("available", false)
        return body
            .put("title", track.title.take(120))
            .put("artist", track.artist.take(100))
            .put("album", track.album.take(120))
            .put("durationMs", track.durationMs)
    }
}

// Only return identifiers the caller has actually seen. Draft revisions may reuse them while the recording remains eligible.
private fun <V> sceneReferences(): MutableMap<String, V> =
    object : LinkedHashMap<String, V>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > 256
    }
