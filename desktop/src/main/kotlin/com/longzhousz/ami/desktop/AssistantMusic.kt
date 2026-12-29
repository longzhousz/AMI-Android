package com.longzhousz.ami.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import com.longzhousz.ami.COMMAND_NUMBER
import com.longzhousz.ami.MusicLookup
import com.longzhousz.ami.MusicSource
import com.longzhousz.ami.NamedTrackRequest
import com.longzhousz.ami.commandNumber
import com.longzhousz.ami.core.ListeningBrief
import com.longzhousz.ami.core.SongAdvice
import com.longzhousz.ami.displayedTrackNumber
import com.longzhousz.ami.explicitNamedTrackRequest
import com.longzhousz.ami.musicSearchNeedsClarification
import com.longzhousz.ami.parseMusicLookup
import com.longzhousz.ami.playback.PlaybackState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val openAlbum = Regex("""(?:打开|查看|看看)?\s*第\s*($COMMAND_NUMBER)\s*张(?:专辑)?""")
private val enqueue = Regex("""(?:把|将)?(?:搜索结果(?:里|中)?的?)?第\s*($COMMAND_NUMBER)\s*首歌?\s*(下一首播放|排到下一首|加入队尾|加到队尾)""")

internal sealed class MusicCatalog(
    val id: String,
) {
    class Local(
        val data: LibrarySnapshot,
    ) : MusicCatalog(MusicSource.LOCAL)

    class Online(
        val session: Long,
    ) : MusicCatalog(MusicSource.NETEASE)

    fun valid(model: DesktopModel): Boolean =
        when (this) {
            is Local -> model.sourcesReady && model.data.songs === data.songs
            is Online -> model.assistantCloudSession == session
        }
}

internal sealed interface MusicCard {
    val backLabel: String

    class Guide(
        val page: SongAdvice,
    ) : MusicCard {
        override val backLabel = "advice.back"
    }

    class Chart(
        val brief: ListeningBrief,
    ) : MusicCard {
        override val backLabel = "chat.chartBack"
    }
}

/** Numbers are absolute within one result, but only the visible range can be chosen. */
internal data class MusicPage(
    val request: MusicLookup,
    val catalog: MusicCatalog,
    val matches: MusicMatches,
    val offset: Int = 0,
    val albums: MusicPage? = null,
    val parent: MusicCard? = null,
) {
    val end = (offset + request.limit).coerceAtMost(matches.items.size)
    val previous get() = offset > 0
    val next get() = end < matches.items.size

    fun valid(model: DesktopModel) = (request.source != null || model.activeSource == catalog.id) && catalog.valid(model)

    fun item(number: Int) = if (number in (offset + 1)..end) matches.items[number - 1] else null
}

/** Discovery uses its own result snapshot, independent of the main window's search and scroll position. */
internal class AssistantMusic(
    private val model: DesktopModel,
    private val assistant: Assistant,
) {
    var page by mutableStateOf<MusicPage?>(null, referentialEqualityPolicy())
        private set
    var loginRequired by mutableStateOf(false)
        private set

    var returnPage: MusicPage? = null
        private set

    fun resume(previous: MusicPage): String = if (previous.valid(model)) display(previous, desktopText("music.cancelled")) else desktopText("music.changed")

    fun clear() {
        returnPage = null
        page = null
        loginRequired = false
    }

    suspend fun request(
        input: String,
        previous: MusicPage?,
    ): String? {
        if (previous != null) followUp(input, previous)?.let { return it }
        parseMusicLookup(input)?.let { return search(it) }
        val named = explicitNamedTrackRequest(input) ?: return if (musicSearchNeedsClarification(input)) desktopText("music.clarifySource") else null
        return search(MusicLookup(named.query, named.source), named)
    }

    suspend fun search(
        request: MusicLookup,
        named: NamedTrackRequest? = null,
        parent: MusicCard? = null,
    ): String {
        val expected = model.player.state.value
        val catalog: MusicCatalog
        val matches: MusicMatches
        when (request.source ?: model.activeSource) {
            MusicSource.LOCAL -> {
                if (!model.sourcesReady) return desktopText("music.updating")
                if (!model.hasLocalMusic) return desktopText("nav.importFirst")
                catalog = MusicCatalog.Local(model.data)
                matches = catalog.data.lookup(request)
            }

            MusicSource.NETEASE -> {
                val session = model.assistantCloudSession
                if (session == null) {
                    loginRequired = true
                    return desktopText("music.login")
                }
                catalog = MusicCatalog.Online(session)
                matches = model.lookupCloud(request, session)
            }

            else -> {
                return desktopText("music.unsupported")
            }
        }
        currentCoroutineContext().ensureActive()
        val found = MusicPage(request, catalog, matches, parent = parent)
        if (!found.valid(model)) return desktopText("music.changed")
        if (matches.items.isEmpty()) return desktopText("music.none").format(found.sourceLabel(), request.query)
        val unique = named?.let { matches.uniqueTrack(it.target) }
        if (unique != null) return propose(found, unique, expected)
        return display(found, if (named == null) "" else desktopText("music.choose"))
    }

    private suspend fun followUp(
        input: String,
        previous: MusicPage,
    ): String? {
        when (input) {
            "上一页", "下一页" -> {
                return turnPage(previous, input == "下一页")
            }

            "返回专辑结果" -> {
                val parent = previous.albums ?: return null
                return if (parent.valid(model)) display(parent) else desktopText("music.changed")
            }
        }
        return select(input, previous)
    }

    private fun turnPage(
        page: MusicPage,
        forward: Boolean,
    ): String {
        if (!page.valid(model)) return desktopText("music.changed")
        val available = if (forward) page.next else page.previous
        if (!available) return display(page, desktopText("music.boundary"))
        val step = if (forward) page.request.limit else -page.request.limit
        return display(page.copy(offset = page.offset + step))
    }

    private suspend fun select(
        input: String,
        previous: MusicPage,
    ): String? {
        val album = openAlbum.matchEntire(input)
        val add = enqueue.matchEntire(input)
        val choice = album ?: add
        val number = if (choice == null) displayedTrackNumber(input) ?: return null else commandNumber(choice.groupValues[1]) ?: 0
        if (!previous.valid(model)) return desktopText("music.changed")
        val hit = previous.item(number) ?: return display(previous, desktopText("music.number"))
        if (hit !is MusicHit.Track) {
            if (album != null || commandNumber(input) != null) return open(previous, hit)
            return display(previous, desktopText("music.albumHint"))
        }
        if (album != null) return display(previous, desktopText("music.number"))
        if (!hit.available) return display(previous, desktopText("music.unavailable"))
        val next = add?.let { !it.groupValues[2].endsWith("队尾") }
        return propose(previous, hit, model.player.state.value, next)
    }

    private suspend fun open(
        parent: MusicPage,
        hit: MusicHit,
    ): String {
        val matches =
            when (hit) {
                is MusicHit.LocalAlbum -> MusicMatches.album(hit.album.songs)
                is MusicHit.OnlineAlbum -> model.assistantAlbum(hit.album, (parent.catalog as MusicCatalog.Online).session)
                is MusicHit.Track -> return display(parent, desktopText("music.number"))
            }
        currentCoroutineContext().ensureActive()
        if (!parent.valid(model)) return desktopText("music.changed")
        if (matches.items.isEmpty()) return display(parent, desktopText("music.emptyAlbum"))
        val request = MusicLookup(hit.title, parent.request.source)
        return display(MusicPage(request, parent.catalog, matches, albums = parent))
    }

    private fun display(
        result: MusicPage,
        message: String = "",
    ): String {
        page = result
        return message
    }

    private fun propose(
        result: MusicPage,
        track: MusicHit.Track,
        expected: PlaybackState,
        next: Boolean? = null,
    ): String {
        if (!expected.sameSelection(model.player.state.value)) return desktopText("buttons.changed")
        val song = track.song
        val label =
            if (next == null) {
                desktopText("music.replace")
            } else {
                if (result.catalog !is MusicCatalog.Local) return display(result, desktopText("music.localQueue"))
                expected.enqueueProblem(song, next)?.let { return display(result, it) }
                desktopText(
                    if (expected.queue.isEmpty()) {
                        "music.emptyQueue"
                    } else if (next) {
                        "music.next"
                    } else {
                        "music.append"
                    },
                )
            }
        val title = label.format(song.title, song.artist, song.album)
        returnPage = result
        return assistant.propose(title, expected) {
            when {
                !result.valid(model) -> {
                    desktopText("music.changed")
                }

                next != null -> {
                    model.queueSong(song, next, expected)
                }

                result.catalog is MusicCatalog.Local && !model.availableLocal(song) -> {
                    desktopText("queue.unavailable")
                }

                !result.valid(model) || !expected.sameSelection(model.player.state.value) -> {
                    desktopText("buttons.changed")
                }

                else -> {
                    currentCoroutineContext().ensureActive()
                    model.player.replaceQueue(listOf(song), 0, expected)
                    desktopText("music.requested").format(song.title)
                }
            }
        }
    }
}

internal fun MusicPage.sourceLabel() = desktopText(if (catalog is MusicCatalog.Local) "nav.local" else "nav.cloud")
