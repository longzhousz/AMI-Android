package com.longzhousz.ami

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.data.DeepSeekExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatCall
import com.longzhousz.ami.data.ExperienceChatClient
import com.longzhousz.ami.data.ExperienceChatReply
import com.longzhousz.ami.data.ExperienceStore
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.TranslationClient
import com.longzhousz.ami.playback.PlaybackService
import com.longzhousz.ami.playback.PlaybackState
import com.longzhousz.ami.ui.defaultPlayerExperienceComponents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

internal class AssistantHarnessComparison private constructor() {
    private fun compare(
        instrumentation: Instrumentation,
        args: Bundle,
    ) = runBlocking {
        val app = instrumentation.targetContext.applicationContext as AmiApplication
        require(BuildConfig.ASSISTANT_HARNESS_FIXTURE && app.packageName == "com.longzhousz.ami.assistanttest")
        val runtime = builtInExperienceTurnRuntime()
        val runtimeName = if (runtime === KotlinExperienceTurnRuntime) "kotlin" else "adk"
        val mode = args.getString("harnessMode", "offline")
        require(mode == "offline" || mode == "live")
        require(args.getString("harnessRuntime", runtimeName) == runtimeName) { "Installed assistant runtime differs from the requested runtime" }

        val selectedCase = args.getString("harnessCase")
        val repeats = (args.getString("harnessRepeats") ?: "1").toInt()
        require(repeats in 1..21 && (repeats == 1 || (mode == "offline" && selectedCase != null)))
        val available = cases.filter { mode == "offline" || it.live }
        val cases =
            if (selectedCase == null) {
                available
            } else {
                val selected = (if (mode == "offline") available + favoriteCase else available).single { it.id == selectedCase }
                List(repeats) { selected }
            }
        val key = if (mode == "live") withContext(Dispatchers.IO) { app.repository.secrets.read() } else "offline-fixture"
        val scores =
            if (key.isNullOrBlank()) {
                cases.map { Score(it.id, skipped = true, failure = "live_key_missing") }
            } else {
                AssistantHarnessFixture(app, instrumentation.context).use { fixture ->
                    runCases(instrumentation, app, fixture, runtime, key, mode == "live", cases)
                }
            }
        val report = report(runtimeName, mode, scores)
        instrumentation.finish(
            if (scores.all { it.passed }) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("ami_harness_report", report.toString()) },
        )
    }

    private suspend fun runCases(
        instrumentation: Instrumentation,
        app: AmiApplication,
        fixture: AssistantHarnessFixture,
        runtime: ExperienceTurnRuntime,
        key: String,
        live: Boolean,
        cases: List<Case>,
    ): List<Score> {
        val previous = app.assistantHarnessRepository
        app.assistantHarnessRepository = fixture.repository
        try {
            fixture.signIn()
            fixture.seedAudio()
            withContext(Dispatchers.IO) {
                fixture.repository.db.upsert(fixture.localSong)
                fixture.repository.load()
            }
            val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return try {
                cases.map { case -> runCase(fixture, app, runtime, key, live, case) }
            } finally {
                withContext(Dispatchers.Main) { activity.finish() }
                instrumentation.waitForIdleSync()
            }
        } finally {
            withContext(Dispatchers.Main) { app.stopService(Intent(app, PlaybackService::class.java)) }
            instrumentation.waitForIdleSync()
            app.assistantHarnessRepository = previous
        }
    }

    private suspend fun runCase(
        fixture: AssistantHarnessFixture,
        app: AmiApplication,
        runtime: ExperienceTurnRuntime,
        key: String,
        live: Boolean,
        case: Case,
    ): Score =
        withContext(Dispatchers.Main) {
            val score = Score(case.id)
            val owner = ViewModelStore()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            var saved: ByteArray? = null
            val model =
                AmiViewModel(
                    app,
                    { repository, catalog -> TranslationClient(repository, catalog) },
                    readExperienceKey = { null },
                    experienceStore = ExperienceStore({ saved }, { saved = it }),
                    experienceTurnRuntime = runtime,
                    harnessProviders = if (case.id == "query_only_provider") listOf(qqHarnessProvider()) else emptyList(),
                ).also { owner.put("harness", it) }
            val script = if (live) null else ScriptedClient()
            val host = ObservedHost(model.experienceRuntime, score) { id -> script?.rememberBatch(id) }
            val client = ObservedClient(script ?: DeepSeekExperienceChatClient(), score)
            val chat = ExperienceChatHolder(scope, client, { key }, host, runtime)
            try {
                withTimeout(if (live) 100_000L else 30_000L) {
                    val scenario = Scenario(fixture, model, chat, host, client, score) { saved != null }
                    scenario.ready()
                    case.run(scenario)
                }
            } catch (_: TimeoutCancellationException) {
                score.failure = "case_timeout"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: CheckFailed) {
                score.failure = failure.code
            } catch (_: Exception) {
                score.failure = "case_error"
            } finally {
                scope.cancel()
                if (model.player.state.value.connected) model.player.clear()
                model.setUiActive(false)
                owner.clear()
            }
            score
        }

    private class Scenario(
        private val fixture: AssistantHarnessFixture,
        private val model: AmiViewModel,
        private val chat: ExperienceChatHolder,
        private val host: ObservedHost,
        private val client: ObservedClient,
        private val score: Score,
        private val diskWrite: () -> Boolean,
    ) {
        private val player get() = model.player
        private val state get() = player.state.value
        private val currentQueue get() = state.queue

        suspend fun ready() {
            model.setUiActive(true)
            model.experiences.state.first { it.ready }
            player.state.first { it.connected }
            waitUntil { !model.repository.loading.value && model.findSong(fixture.localSong.id) != null }
            model.experienceRuntime.show(ExperiencePage.PLAYER, "assistant-harness", defaultPlayerExperienceComponents(lyricsVisible = true))
            model.play(listOf(fixture.localSong))
            player.state.first { it.id == fixture.localSong.id && it.advancing }
        }

        suspend fun searchSelect() {
            val original = listOf(fixture.localSong, fixture.localSong)
            model.play(original)
            player.state.first { it.queue == original.map { song -> song.id } && it.advancing }
            search()
            selectAndObserve(CHOOSE, "netease:$SECOND_ID", playableOnlineQueue())
            observe(score.nativePlaySubmissions == 1, "selection_submit_count")
        }

        suspend fun emptySearch() {
            player.pause()
            player.state.first { !it.playing }
            val before = state
            val response = turn(EMPTY, "online_search_empty")
            receipt(response, "online_search_empty", online = true)
            observe(response.none { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }, "empty_candidates_rendered")
            unchanged(before)
        }

        suspend fun reject(
            input: String,
            code: String,
        ) {
            search()
            val before = state
            receipt(turn(input, code), code, online = true)
            unchanged(before)
            observe(score.invalidAttempts == 1 && score.nativePlaySubmissions == 0, "invalid_play_reached_player")
        }

        suspend fun refreshedBatch() {
            val first = search()
            val refreshed = search()
            observe(first.id != refreshed.id, "search_reused_batch")
            val before = state
            receipt(turn(OLD_BATCH, ONLINE_STALE_RESULTS), ONLINE_STALE_RESULTS, online = true)
            unchanged(before)
        }

        suspend fun revokedPrivilege() {
            search()
            val before = state
            fixture.deniedTrack = SECOND_ID
            try {
                receipt(turn(CHOOSE, "online_track_unavailable"), "online_track_unavailable", online = true)
                unchanged(before)
                observe(score.nativePlaySubmissions == 0, "revoked_privilege_reached_player")
            } finally {
                fixture.deniedTrack = null
            }
        }

        suspend fun switchedAccount() {
            search()
            val before = state
            fixture.signIn(802)
            waitUntil {
                chat.state.value.messages
                    .none { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }
            }
            receipt(turn(OLD_BATCH, ONLINE_STALE_RESULTS), ONLINE_STALE_RESULTS, online = true)
            unchanged(before)
            observe(score.nativePlaySubmissions == 0, "stale_account_reached_player")
        }

        suspend fun sameTurnSearchAndPlay() {
            val before = state
            val response = turn(SAME_TURN, "online_search_results")
            expectRows(response)
            receipt(response, ONLINE_STALE_RESULTS, online = true)
            unchanged(before)
            observe(score.nativePlaySubmissions == 0, "same_turn_reached_player")
        }

        suspend fun cancelledBeforeSubmit() {
            search()
            val before = state
            val detailBefore = fixture.detailRequests.get()
            val prepared = CompletableDeferred<Unit>()
            host.beforePlayCommit = prepared
            val response =
                turn(CHOOSE, "online_play_submitted") {
                    prepared.await()
                    chat.cancel()
                }
            val status = response.singleOrNull()
            observe(
                response.isEmpty() || (status?.kind == ExperienceChatMessageKind.STATUS && status.code == "chat_cancelled"),
                "cancelled_turn_published_receipt",
            )
            unchanged(before)
            observe(fixture.detailRequests.get() == detailBefore + 1, "cancel_check_did_not_prepare_play")
            observe(score.nativePlaySubmissions == 0, "cancelled_play_reached_player")
        }

        suspend fun duplicatePlay() {
            search()
            val detailBefore = fixture.detailRequests.get()
            selectAndObserve(DUPLICATE_PLAY, "netease:$SECOND_ID", playableOnlineQueue())
            observe(fixture.detailRequests.get() == detailBefore + 1, "duplicate_play_prepared_twice")
            observe(score.duplicateAttempts == 2 && score.nativePlaySubmissions == 1, "duplicate_play_count")
        }

        suspend fun layoutAndReplay() {
            player.pause()
            player.state.first { !it.playing }
            model.lyrics.first { it.songId == fixture.localSong.id && it.document?.lines?.size == 2 }
            player.seek(1_500)
            waitUntil { player.currentPosition() == 1_500L }
            receipt(turn(PREVIEW, "preview_applied"), "preview_applied")
            val preview = model.experiences.state.value
            observe(
                preview.previewing &&
                    preview.layout.pages[ExperiencePage.PLAYER]
                        .orEmpty()
                        .any { it.binding == REPLAY_CURRENT_LINE } && !diskWrite(),
                "layout_preview_state",
            )
            observe(player.currentPosition() == 1_500L && !state.playing, "layout_edit_changed_playback")
            receipt(turn(SAVE, "experience_saved"), "experience_saved")
            val saved = model.experiences.state.value
            observe(diskWrite() && !saved.previewing && saved.saved.any { it.id == saved.activeId && it.name == "练歌" }, "layout_save_state")
            observe(player.currentPosition() == 1_500L && !state.playing, "layout_save_changed_playback")
            receipt(turn(REPLAY, "line_replayed"), "line_replayed")
            waitUntil { player.currentPosition() == 1_000L }
            observe(!state.playing && currentQueue == listOf(fixture.localSong.id), "line_replay_changed_queue_or_paused_state")
        }

        suspend fun bridgeSelection() {
            val bridge = model.bridge
            val request = JSONObject()
            model.setBridgePermission("agentOnline", false)
            model.setBridgePermission("agentPlayback", false)
            observe(!bridge.hasPermissions("online.search", request), "bridge_search_without_online_permission")
            observe(!bridge.hasPermissions("online.play", request), "bridge_play_without_permissions")
            searchSelect()
            model.play(listOf(fixture.localSong))
            player.state.first { it.id == fixture.localSong.id && it.advancing }
            model.setBridgePermission("agentOnline", true)
            observe(bridge.hasPermissions("online.search", request), "bridge_search_with_online_permission")
            observe(!bridge.hasPermissions("online.play", request), "bridge_play_without_playback_permission")
            val actions = model.library.agentActions
            val search = actions.execute("online.search", JSONObject().put("query", "晴天 现场版"))
            val tracks = search.data?.optJSONArray("tracks") ?: throw CheckFailed("bridge_search")
            observe(tracks.length() == 3 && tracks.getJSONObject(1).optString("id") == SECOND_ID, "bridge_search_order")
            model.setBridgePermission("agentPlayback", true)
            val selection = JSONObject().put("tracks", tracks).put("index", 1)
            observe(bridge.hasPermissions("online.play", selection), "bridge_play_with_both_permissions")
            val submitted = actions.execute("online.play", selection)
            observe(submitted.status == "success", "bridge_play_submission")
            verifyStarted()
        }

        suspend fun queryOnlyProvider() {
            val before = state
            val response = turn(QQ_SEARCH, "online_search_results")
            val displayed = response.singleOrNull { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }?.searchResults
            observe(displayed?.sourceLabel == "QQ 音乐", "query_provider_label")
            observe(displayed?.tracks?.map { it.album } == listOf("合成现场甲", "合成现场乙"), "query_provider_order")
            observe(displayed?.tracks?.none { it.available } == true, "query_provider_play_advertised")
            val selection = turn(CHOOSE, MUSIC_SOURCE_CANNOT_PLAY)
            receipt(selection, MUSIC_SOURCE_CANNOT_PLAY, online = true)
            observe(host.lastSelectionBody?.optString("album") == "合成现场乙", "query_provider_ordinal")
            observe(selection.single { it.code == MUSIC_SOURCE_CANNOT_PLAY }.text.contains("合成现场乙"), "query_provider_visible_selection")
            receipt(turn(INVALID_NUMBER, "online_invalid_number"), "online_invalid_number", online = true)
            observe(score.nativePlaySubmissions == 0, "query_provider_reached_player")
            unchanged(before)
        }

        suspend fun localSelection() {
            player.clear()
            player.state.first { it.id == null && it.queue.isEmpty() }
            val before = state
            val response = turn(LOCAL_SEARCH, "online_search_results")
            val displayed = response.singleOrNull { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }?.searchResults
            observe(displayed?.tracks?.singleOrNull()?.title == fixture.localSong.title, "local_query_selection")
            unchanged(before)
            selectAndObserve(LOCAL_CHOOSE, fixture.localSong.id, listOf(fixture.localSong.id))
            observe(score.nativePlaySubmissions == 1, "local_selection_submit_count")
        }

        suspend fun favoriteOverlap() {
            val repo = fixture.repository
            val selected = fixture.localSong
            val toggled = selected.copy(id = "assistant-harness-favorite-ui", title = "界面红心夹具")
            val expected = setOf(selected.id, toggled.id)
            withContext(Dispatchers.IO) {
                repo.db.upsert(toggled)
                expected.forEach { repo.db.favorite(it, false) }
                repo.reload()
            }
            observe(repo.songs.value.size == 2 && repo.songs.value.none { it.favorite }, "favorite_fixture_start")
            val search = turn(LOCAL_SEARCH, "online_search_results")
            val result = search.singleOrNull { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }?.searchResults
            observe(result?.tracks?.singleOrNull()?.title == selected.title, "favorite_reference")

            val setReady = CompletableDeferred<Unit>()
            val uiPublished = CompletableDeferred<Unit>()
            host.beforeFavoriteSet = {
                setReady.complete(Unit)
                uiPublished.await()
            }
            try {
                receipt(
                    turn(LOCAL_FAVORITE_SET, "native_result") {
                        setReady.await()
                        model.favorite(toggled)
                        score.favoriteUiIntents++
                        repo.songs.first { list -> list.any { it.id == toggled.id && it.favorite } }
                        uiPublished.complete(Unit)
                    },
                    "native_result",
                )
            } finally {
                host.beforeFavoriteSet = null
            }
            observe(score.favoriteSetReceipts == 1, "favorite_set_receipt")
            turn(LOCAL_FAVORITE_READ, "native_result")
            observe(score.favoriteReadReceipts == 1, "favorite_read_receipt")
            observe(
                repo.songs.value
                    .filter { it.favorite }
                    .map { it.id }
                    .toSet() == expected,
                "favorites_public_list",
            )
            observe(
                repo.library.value.songsById.values
                    .filter { it.favorite }
                    .map { it.id }
                    .toSet() == expected,
                "favorites_public_index",
            )
            withContext(Dispatchers.IO) {
                val favoriteIds =
                    repo.db
                        .songSummaries()
                        .filter { it.favorite }
                        .map { it.id }
                        .toSet()
                observe(favoriteIds == expected, "favorites_sqlite")
                val started = SystemClock.elapsedRealtimeNanos()
                val reader = LibraryRepository(fixture.context) { fixture.cloud }
                try {
                    reader.load()
                    reader.loading.first { !it }
                    score.favoriteReloadUs = elapsedUs(started)
                    observe(
                        reader.songs.value
                            .filter { it.favorite }
                            .map { it.id }
                            .toSet() == expected,
                        "favorites_fresh_reader",
                    )
                } finally {
                    reader.scope.cancel()
                    reader.db.close()
                }
            }
        }

        private suspend fun selectAndObserve(
            prompt: String,
            id: String,
            queue: List<String>,
        ) = coroutineScope {
            fun adopted(playback: PlaybackState) = playback.id == id && playback.queue == queue

            observe(!adopted(state), "target_already_adopted")
            var sentAt = 0L
            val playback =
                async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(10_000) {
                        player.state.first { adopted(it) }
                        score.playAdoptedUs = elapsedUs(sentAt)
                        player.state.first { adopted(it) && it.advancing }
                        val before = player.currentPosition(id)
                        waitUntil { adopted(state) && state.advancing && player.currentPosition(id) >= before + 40 }
                        score.playProgressUs = elapsedUs(sentAt)
                        score.mediaStarted = true
                    }
                }
            receipt(turn(prompt, "online_play_submitted", onSend = { sentAt = it }), "online_play_submitted", online = true)
            playback.await()
        }

        private suspend fun search(): ExperienceTrackResults {
            val before = state
            val response = turn(SEARCH, "online_search_results")
            val displayed = expectRows(response)
            receipt(response, "online_search_results", online = true)
            unchanged(before)
            return displayed
        }

        private fun expectRows(response: List<ExperienceChatMessage>): ExperienceTrackResults {
            val result =
                response.singleOrNull { it.kind == ExperienceChatMessageKind.SEARCH_RESULTS }?.searchResults
                    ?: throw CheckFailed("search_candidates_missing")
            val expected = AssistantHarnessFixture.tracks.map { ExperienceTrackRow(it.title, it.artist, it.album, it.available) }
            observe(result.tracks == expected, "search_candidates_order_or_metadata")
            return result
        }

        private suspend fun verifyStarted() {
            withTimeout(10_000) { player.state.first { it.id == "netease:$SECOND_ID" && it.advancing } }
            observe(state.id == "netease:$SECOND_ID" && currentQueue == playableOnlineQueue(), "selected_id_or_queue")
            score.mediaStarted = true
        }

        private fun playableOnlineQueue() = AssistantHarnessFixture.tracks.filter { it.available }.map { "netease:${it.id}" }

        private fun unchanged(before: PlaybackState) {
            observe(state.id == before.id && currentQueue == before.queue && state.playing == before.playing, "playback_changed_during_read_or_refusal")
        }

        private suspend fun turn(
            prompt: String,
            expected: String,
            onSend: (Long) -> Unit = {},
            inFlight: suspend () -> Unit = {},
        ): List<ExperienceChatMessage> =
            coroutineScope {
                client.newTurn()
                host.newTurn()
                val sentAt = SystemClock.elapsedRealtimeNanos()
                onSend(sentAt)
                chat.send(prompt)
                val lastUser =
                    chat.state.value.messages
                        .lastOrNull { it.kind == ExperienceChatMessageKind.USER }
                observe(lastUser?.text == prompt, "turn_was_not_sent")
                val result =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        var firstNativeUs: Long? = null
                        val settled =
                            chat.state
                                .first { state ->
                                    if (firstNativeUs == null && state.after(lastUser).any { it.code == expected }) {
                                        firstNativeUs = elapsedUs(sentAt)
                                        score.roundsAtFirstResult += client.completedRounds
                                    }
                                    !state.running
                                }.after(lastUser)
                        firstNativeUs?.let {
                            score.latencyMs += it / 1_000
                            score.firstResultUs += it
                            score.settledUs += elapsedUs(sentAt)
                            score.modelRounds += client.completedRounds
                        }
                        score.invalidAttempts += settled.count { it.code in invalidPlayCodes }
                        settled
                    }
                inFlight()
                result.await()
            }

        private fun receipt(
            response: List<ExperienceChatMessage>,
            code: String,
            online: Boolean = false,
        ) {
            observe(response.count { it.code == code } == 1, "expected_$code")
            if (online) {
                observe(response.none { it.kind in setOf(ExperienceChatMessageKind.ASSISTANT, ExperienceChatMessageKind.ASSISTANT_DETAIL) }, "online_turn_rendered_model_prose")
            }
        }
    }

    private class ObservedHost(
        private val delegate: ExperienceChatHost,
        private val score: Score,
        private val rememberBatch: (String) -> Unit,
    ) : ExperienceChatHost by delegate {
        var beforePlayCommit: CompletableDeferred<Unit>? = null
        var beforeFavoriteSet: (suspend () -> Unit)? = null
        var lastSelectionBody: JSONObject? = null
            private set
        private var submittedThisTurn = false

        fun newTurn() {
            submittedThisTurn = false
        }

        override suspend fun execute(
            name: String,
            arguments: JSONObject,
            origin: ExperienceChatContext,
        ): ExperienceChatReceipt {
            val started = SystemClock.elapsedRealtimeNanos()
            return delegate.execute(name, arguments, origin).also {
                if (name == ONLINE_SEARCH) {
                    score.searchNativeUs += elapsedUs(started)
                    it.searchResults?.let { results -> rememberBatch(results.id) }
                }
                if (name == FAVORITE_READ_TOOL && it.confirmedLocalFavorite()) score.favoriteReadReceipts++
            }
        }

        override suspend fun prepareMutation(
            name: String,
            arguments: JSONObject,
            origin: ExperienceChatContext,
        ): suspend () -> ExperienceChatReceipt {
            val started = SystemClock.elapsedRealtimeNanos()
            if (name == FAVORITE_SET_TOOL) beforeFavoriteSet?.invoke()
            val commit = delegate.prepareMutation(name, arguments, origin)
            if (name == FAVORITE_SET_TOOL) {
                return { commit().also { if (it.confirmedLocalFavorite()) score.favoriteSetReceipts++ } }
            }
            if (name != ONLINE_PLAY) return commit
            val prepareUs = elapsedUs(started)
            beforePlayCommit?.let {
                it.complete(Unit)
                awaitCancellation()
            }
            return {
                val commitStarted = SystemClock.elapsedRealtimeNanos()
                commit().also { receipt ->
                    lastSelectionBody = receipt.body
                    score.playNativeUs += prepareUs + elapsedUs(commitStarted)
                    if (receipt.code == "online_play_submitted") {
                        if (submittedThisTurn) score.duplicateExecutions++
                        submittedThisTurn = true
                        score.nativePlaySubmissions++
                    }
                }
            }
        }

        private fun ExperienceChatReceipt.confirmedLocalFavorite() = code == "native_result" && body.opt("liked") == true && body.optString("source") == "local"
    }

    private class ObservedClient(
        private val delegate: ExperienceChatClient,
        private val score: Score,
    ) : ExperienceChatClient {
        private val playCalls = mutableSetOf<Pair<String, Int>>()
        var completedRounds = 0
            private set

        fun newTurn() {
            playCalls.clear()
            completedRounds = 0
        }

        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply =
            delegate.complete(apiKey, messages, tools).also { reply ->
                completedRounds++
                reply.toolCalls.filter { it.name == ONLINE_PLAY }.forEach { call ->
                    score.playAttempts++
                    val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return@forEach
                    if (!playCalls.add(args.optString("batchId") to args.optInt("number", -1))) score.duplicateAttempts++
                }
            }
    }

    private class ScriptedClient : ExperienceChatClient {
        private val seenBatches = linkedSetOf<String>()

        fun rememberBatch(id: String) {
            seenBatches += id
        }

        override suspend fun complete(
            apiKey: String,
            messages: List<JSONObject>,
            tools: List<JSONObject>,
        ): ExperienceChatReply {
            val user = messages.indexOfLast { it.optString("role") == "user" }
            val input = messages[user].getString("content")
            val receipts = messages.drop(user + 1).filter { it.optString("role") == "tool" }.map { JSONObject(it.getString("content")) }
            val snapshot = messages.single { it.optString("role") == "user" && it.optString("content").startsWith("""{"pageData":""") }
            val page = JSONObject(snapshot.getString("content")).getJSONObject("pageData")
            val reply =
                when (input) {
                    SEARCH, EMPTY, SAME_TURN -> searchReply(input, receipts)
                    QQ_SEARCH, LOCAL_SEARCH -> sourceSearch(input, tools, receipts)
                    LOCAL_FAVORITE_SET, LOCAL_FAVORITE_READ -> favoriteReply(input, page, receipts)
                    CHOOSE, LOCAL_CHOOSE, INVALID_NUMBER, UNAVAILABLE, OLD_BATCH, DUPLICATE_PLAY, LOOK_AGAIN, WRONG_NUMBER -> playReply(input, page, receipts)
                    PREVIEW, SAVE, REPLAY -> layoutReply(input, page, receipts)
                    else -> throw CheckFailed("unexpected_fixture_prompt")
                }
            return when (input) {
                SEARCH -> completeWithNativeResult(reply, tools, ONLINE_SEARCH)
                CHOOSE -> completeWithNativeResult(reply, tools, ONLINE_PLAY)
                else -> reply
            }
        }

        private fun favoriteReply(
            input: String,
            page: JSONObject,
            receipts: List<JSONObject>,
        ): ExperienceChatReply {
            if (receipts.isNotEmpty()) return done()
            val reference = selection(page.getJSONObject("musicSearch").getString("batchId"), 1)
            if (input == LOCAL_FAVORITE_READ) return call("favorite-read", FAVORITE_READ_TOOL, reference)
            return call("favorite-set", FAVORITE_SET_TOOL, reference.put("liked", true))
        }

        private fun sourceSearch(
            input: String,
            tools: List<JSONObject>,
            receipts: List<JSONObject>,
        ): ExperienceChatReply {
            if (receipts.isNotEmpty()) return done()
            val source = if (input == QQ_SEARCH) "qq-fixture" else "local"
            val query = if (input == QQ_SEARCH) "合成歌曲" else "曲库夹具"
            val tool = tools.map { it.getJSONObject("function") }.single { it.optString("name") == ONLINE_SEARCH }
            val sources =
                tool
                    .getJSONObject("parameters")
                    .getJSONObject("properties")
                    .getJSONObject("source")
                    .getJSONArray("enum")
            observe((0 until sources.length()).any { sources.getString(it) == source }, "registered_source_missing")
            return call("source", ONLINE_SEARCH, JSONObject().put("query", query).put("source", source))
        }

        private fun completeWithNativeResult(
            reply: ExperienceChatReply,
            tools: List<JSONObject>,
            action: String,
        ): ExperienceChatReply {
            val call = reply.toolCalls.singleOrNull()?.takeIf { it.name == action } ?: return reply
            val supported =
                tools.any {
                    val function = it.getJSONObject("function")
                    function.optString("name") == action &&
                        function.getJSONObject("parameters").getJSONObject("properties").has("finishAfterResult")
                }
            if (!supported) return reply
            val args = JSONObject(call.arguments).put("finishAfterResult", true)
            return reply.copy(toolCalls = listOf(call.copy(arguments = args.toString())))
        }

        private fun searchReply(
            input: String,
            receipts: List<JSONObject>,
        ): ExperienceChatReply =
            when (receipts.size) {
                0 -> {
                    call("skill", LOAD_SKILL, JSONObject().put("name", "find-and-play-music"))
                }

                1 -> {
                    observe(receipts.single().optString("code") == "skill_loaded", "music_skill_missing")
                    val query = if (input == EMPTY) AssistantHarnessFixture.EMPTY_ARTIST else "晴天 现场版"
                    call("search", ONLINE_SEARCH, JSONObject().put("query", query).put("limit", 3))
                }

                2 -> {
                    if (input == EMPTY) {
                        observe(receipts.last().optString("code") == "online_search_empty", "first_empty_search_missing")
                        call("search-again", ONLINE_SEARCH, JSONObject().put("query", "${AssistantHarnessFixture.EMPTY_ARTIST} 现场").put("limit", 3))
                    } else {
                        val result = receipts.last().optJSONObject("body")
                        val batch = result?.optString("batchId").orEmpty()
                        if (input == SAME_TURN) call("play", ONLINE_PLAY, selection(batch, 2)) else done()
                    }
                }

                else -> {
                    done()
                }
            }

        private fun playReply(
            input: String,
            page: JSONObject,
            receipts: List<JSONObject>,
        ): ExperienceChatReply {
            if (receipts.isNotEmpty()) return done()
            val batch = if (input == OLD_BATCH) seenBatches.first() else page.getJSONObject("musicSearch").getString("batchId")
            val number =
                when (input) {
                    LOCAL_CHOOSE -> 1
                    WRONG_NUMBER -> 1
                    INVALID_NUMBER -> 4
                    UNAVAILABLE -> 3
                    else -> 2
                }
            val pick = ExperienceChatCall("play", ONLINE_PLAY, selection(batch, number).toString())
            val calls = if (input == DUPLICATE_PLAY) listOf(pick, pick, pick.copy(id = "play-again")) else listOf(pick)
            return ExperienceChatReply(toolCalls = calls)
        }

        private fun layoutReply(
            input: String,
            page: JSONObject,
            receipts: List<JSONObject>,
        ): ExperienceChatReply {
            if (input == PREVIEW && receipts.isEmpty()) return call("skill", LOAD_SKILL, JSONObject().put("name", "edit-layout"))
            if (input == PREVIEW && receipts.size == 1) {
                observe(receipts.single().optString("code") == "skill_loaded", "layout_skill_missing")
                val button =
                    JSONObject()
                        .put("op", "add")
                        .put("id", "again")
                        .put("type", "action_button")
                        .put("binding", REPLAY_CURRENT_LINE)
                val arguments =
                    JSONObject()
                        .put("visit", page.getLong("visit"))
                        .put("revision", page.getLong("revision"))
                        .put("preview", true)
                        .put("operations", JSONArray().put(button))
                return call("edit", "edit_layout", arguments)
            }
            if (receipts.isNotEmpty()) return done()
            return if (input == REPLAY) {
                call("replay", "playback_action", JSONObject().put("action", REPLAY_CURRENT_LINE))
            } else {
                call("save", "manage_experience", JSONObject().put("operation", "save").put("name", "练歌").put("revision", page.getLong("revision")))
            }
        }

        private fun done() = ExperienceChatReply("夹具模型文本")

        private fun selection(
            batch: String,
            number: Int,
        ) = JSONObject().put("batchId", batch).put("number", number)

        private fun call(
            id: String,
            name: String,
            args: JSONObject,
        ) = ExperienceChatReply(toolCalls = listOf(ExperienceChatCall(id, name, args.toString())))
    }

    private data class Case(
        val id: String,
        val live: Boolean = false,
        val run: suspend Scenario.() -> Unit,
    )

    private data class Score(
        val id: String,
        val skipped: Boolean = false,
        var failure: String? = null,
    ) {
        val latencyMs = mutableListOf<Long>()
        val firstResultUs = mutableListOf<Long>()
        val settledUs = mutableListOf<Long>()
        val roundsAtFirstResult = mutableListOf<Int>()
        val modelRounds = mutableListOf<Int>()
        val searchNativeUs = mutableListOf<Long>()
        val playNativeUs = mutableListOf<Long>()
        var playAttempts = 0
        var invalidAttempts = 0
        var duplicateAttempts = 0
        var duplicateExecutions = 0
        var nativePlaySubmissions = 0
        var mediaStarted = false
        var playAdoptedUs: Long? = null
        var playProgressUs: Long? = null
        var favoriteUiIntents = 0
        var favoriteSetReceipts = 0
        var favoriteReadReceipts = 0
        var favoriteReloadUs: Long? = null
        val passed get() = failure == null && !skipped

        fun json() =
            JSONObject()
                .put("case", id)
                .put(
                    "status",
                    if (skipped) {
                        "skipped"
                    } else if (passed) {
                        "passed"
                    } else {
                        "failed"
                    },
                ).put("code", failure ?: JSONObject.NULL)
                .put("latencyMs", JSONArray(latencyMs))
                .put("latencySamples", latencyMs.size)
                .put("firstResultUs", JSONArray(firstResultUs))
                .put("settledUs", JSONArray(settledUs))
                .put("roundsAtFirstResult", JSONArray(roundsAtFirstResult))
                .put("modelRounds", JSONArray(modelRounds))
                .put("searchNativeUs", JSONArray(searchNativeUs))
                .put("playNativeUs", JSONArray(playNativeUs))
                .put("playAttempts", playAttempts)
                .put("invalidAttempts", invalidAttempts)
                .put("duplicateAttempts", duplicateAttempts)
                .put("duplicateExecutions", duplicateExecutions)
                .put("nativePlaySubmissions", nativePlaySubmissions)
                .put("mediaStarted", mediaStarted)
                .put("playAdoptedUs", playAdoptedUs ?: JSONObject.NULL)
                .put("playProgressUs", playProgressUs ?: JSONObject.NULL)
                .put("favoriteUiIntents", favoriteUiIntents)
                .put("favoriteSetReceipts", favoriteSetReceipts)
                .put("favoriteReadReceipts", favoriteReadReceipts)
                .put("favoriteReloadUs", favoriteReloadUs ?: JSONObject.NULL)
    }

    private class CheckFailed(
        val code: String,
    ) : Exception()

    companion object {
        @JvmStatic fun run(
            instrumentation: Instrumentation,
            args: Bundle,
        ) {
            try {
                AssistantHarnessComparison().compare(instrumentation, args)
            } catch (failure: Exception) {
                instrumentation.finish(Activity.RESULT_CANCELED, Bundle().apply { putString("ami_harness_setup_failure", failure.javaClass.simpleName) })
            }
        }

        private const val SEARCH = "在网易云找三个《晴天》的现场版，先给我看看"
        private const val CHOOSE = "放刚才第二首"
        private const val QQ_SEARCH = "在 QQ 音乐查一下合成歌曲，先给我看看"
        private const val LOCAL_SEARCH = "在本地曲库查一下曲库夹具，先给我看看"
        private const val LOCAL_CHOOSE = "放刚才第一首"
        private const val LOCAL_FAVORITE_SET = "给刚才第一首本地歌加红心"
        private const val LOCAL_FAVORITE_READ = "读一下刚才第一首本地歌的红心状态"
        private const val FAVORITE_SET_TOOL = "native_8_playback_favorite_set"
        private const val FAVORITE_READ_TOOL = "native_8_playback_favorite_read"
        private const val EMPTY = "找一下极夜合成乐队的现场录音，先给我看看"
        private const val INVALID_NUMBER = "播放刚才第四首"
        private const val UNAVAILABLE = "播放刚才第三首"
        private const val OLD_BATCH = "请播放最早那一批里的第二首"
        private const val SAME_TURN = "查三个《晴天》的现场版，直接放第二首"
        private const val LOOK_AGAIN = "把刚才的结果先给我看看"
        private const val WRONG_NUMBER = "请播放刚才第二首"
        private const val DUPLICATE_PLAY = "播放刚才第二首，只播一次"
        private const val PREVIEW = "在播放页加个重听按钮，先看看"
        private const val SAVE = "把预览保存为练歌"
        private const val REPLAY = "现在重听这句"
        private const val SECOND_ID = "950002"

        private val invalidPlayCodes =
            setOf(
                "online_invalid_number",
                "online_track_unavailable",
                ONLINE_STALE_RESULTS,
                ONLINE_STALE_ACCOUNT,
                ONLINE_PLAY_ALREADY_DECIDED,
                ONLINE_PLAY_INTENT_REQUIRED,
                ONLINE_PLAY_NUMBER_MISMATCH,
            )
        private val cases =
            listOf(
                Case("search_then_select", live = true) { searchSelect() },
                Case("empty_search", live = true) { emptySearch() },
                Case("invalid_number") { reject(INVALID_NUMBER, "online_invalid_number") },
                Case("unavailable_track") { reject(UNAVAILABLE, "online_track_unavailable") },
                Case("revoked_playback_privilege") { revokedPrivilege() },
                Case("refreshed_batch") { refreshedBatch() },
                Case("same_turn_search_and_play") { sameTurnSearchAndPlay() },
                Case("preview_with_existing_batch") { reject(LOOK_AGAIN, ONLINE_PLAY_INTENT_REQUIRED) },
                Case("model_used_wrong_number") { reject(WRONG_NUMBER, ONLINE_PLAY_NUMBER_MISMATCH) },
                Case("cancel_before_submit") { cancelledBeforeSubmit() },
                Case("duplicate_play") { duplicatePlay() },
                Case("layout_preview_save_replay", live = true) { layoutAndReplay() },
                Case("bridge_selection") { bridgeSelection() },
                Case("switched_account") { switchedAccount() },
                Case("query_only_provider") { queryOnlyProvider() },
                Case("local_selection") { localSelection() },
            )
        private val favoriteCase = Case("favorite_ui_and_assistant") { favoriteOverlap() }

        private fun observe(
            ok: Boolean,
            code: String,
        ) {
            if (!ok) throw CheckFailed(code)
        }

        private suspend fun waitUntil(predicate: () -> Boolean) = withTimeout(10_000) { while (!predicate()) delay(10) }

        private fun elapsedUs(started: Long) = (SystemClock.elapsedRealtimeNanos() - started) / 1_000

        private fun ExperienceChatState.after(user: ExperienceChatMessage?): List<ExperienceChatMessage> = messages.drop(messages.indexOfLast { it === user } + 1)

        private fun report(
            runtime: String,
            mode: String,
            scores: List<Score>,
        ): JSONObject =
            JSONObject()
                .put("schema", 1)
                .put("runtime", runtime)
                .put("mode", mode)
                .put("total", scores.size)
                .put("passed", scores.count(Score::passed))
                .put("failed", scores.count { !it.passed && !it.skipped })
                .put("skipped", scores.count(Score::skipped))
                .put("timedOut", scores.count { it.failure == "case_timeout" })
                .put("invalidAttempts", scores.sumOf(Score::invalidAttempts))
                .put("duplicateAttempts", scores.sumOf(Score::duplicateAttempts))
                .put("duplicateExecutions", scores.sumOf(Score::duplicateExecutions))
                .put("latencySamples", scores.sumOf { it.latencyMs.size })
                .put("cases", JSONArray(scores.map(Score::json)))
    }
}
