package com.longzhousz.ami

import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.SongAdvice
import com.longzhousz.ami.core.experience.ExperienceLayout
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.isCloudSong
import com.longzhousz.ami.core.rankLookup

internal const val CHOOSE_RECENT = "从最近常听里选"

internal fun ExperienceLayout.visibleReferenceSong(song: Song?): Song? = song?.takeIf { showsSource(if (it.isCloudSong()) MusicSource.NETEASE else MusicSource.LOCAL) }

internal const val NEW_SUGGESTIONS = "让 AI 换一组"
internal const val EDIT_SUGGESTIONS = "修改选歌要求"

/** Labels come from registered providers. No title, credit or model response is interpreted as a command. */
internal data class CardSource(
    val id: String,
    val name: String,
) {
    fun command(index: Int) = "在${name}查第${index + 1}条推荐的版本"

    fun rankCommand(index: Int) = "在${name}查聆听排行第${index + 1}项"
}

internal fun ExperienceChatContext.cardSources(albums: Boolean = false): List<CardSource> =
    capabilities
        .asSequence()
        .filter { it.key == MusicOperations.Search }
        .filter { it.providerId in setOf(MusicSource.LOCAL, MusicSource.NETEASE, MusicSource.QQ_MUSIC) }
        .filter { !albums || capabilities.includes(it.providerId, MusicOperations.AlbumTracks) }
        .distinctBy { it.providerId }
        .map { CardSource(it.providerId, it.providerLabel) }
        .toList()

internal class AdviceOptions(
    val guide: SongAdvice,
    origin: ExperienceChatContext,
) {
    val sources = origin.cardSources()

    fun referenceCommand(index: Int) = "选第${index + 1}首作参考"

    fun draftFor(command: String): String? {
        if (command == EDIT_SUGGESTIONS) return "AI 选歌 " + guide.brief.text
        val index = guide.references.indices.firstOrNull { referenceCommand(it) == command } ?: return null
        return guide.references[index].draft
    }

    fun lookup(command: String): MusicLookup? {
        for (source in sources) {
            val index = guide.songs.indices.firstOrNull { source.command(it) == command }
            if (index != null) return guide.songs[index].lookup(source.id)
        }
        return null
    }
}

internal fun ExperienceChatMessage.rankRequest(command: String): MusicLookup? {
    val brief = listening ?: return null
    for (source in listeningSources) {
        val index = brief.ranking.indices.firstOrNull { source.rankCommand(it) == command }
        if (index != null) return brief.rankLookup(index, source.id)
    }
    return null
}

/** An older card remains actionable only while checking versions launched from that exact card. */
internal fun ExperienceChatState.currentCard(): ExperienceChatMessage? {
    val last = messages.lastOrNull() ?: return null
    if (last.advice != null || last.listening != null) return last
    val id = last.parentCardId ?: return null
    return messages.lastOrNull { it.id == id && (it.advice != null || it.listening != null) }
}
