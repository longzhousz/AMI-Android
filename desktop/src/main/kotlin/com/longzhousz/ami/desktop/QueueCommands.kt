package com.longzhousz.ami.desktop

import com.longzhousz.ami.chineseTrackNumber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val NUMBER = """第\s*([0-9]{1,7}|[一二两三四五六七八九十]{1,3})\s*首(?:歌)?"""
private val queueMove = Regex("""(?:把|将)?\s*(?:播放)?队列的?\s*$NUMBER\s*(?:移到|移至|挪到|调整到)\s*$NUMBER""")
private val queueAdd = Regex("""(?:把|将)?\s*「([^」]{1,160})」\s*(加入队尾|加到队尾|排到下一首|下一首播放)""")

private fun String.queueIndex() = (toIntOrNull() ?: chineseTrackNumber(this.replace('两', '二')) ?: 0) - 1

internal suspend fun DesktopModel.queueCommand(input: String): String? {
    val text = input.replace('“', '「').replace('”', '」')
    queueMove.matchEntire(text)?.let {
        val (from, to) = it.destructured
        return requestMove(from.queueIndex(), to.queueIndex())
    }
    val (title, action) = queueAdd.matchEntire(text)?.destructured ?: return null
    val songs = data.songs
    val expected = player.state.value
    val name = title.trim()
    val song =
        withContext(Dispatchers.Default) { songs.singleOrNull { it.title.equals(name, ignoreCase = true) } }
            ?: return desktopText("queue.match")
    if (songs !== data.songs || !sourcesReady || !expected.sameSelection(player.state.value)) return desktopText("queue.changed")
    val next = !action.endsWith("队尾")
    expected.enqueueProblem(song, next)?.let { return it }
    val label = if (expected.queue.isEmpty()) desktopText("queue.start") else action
    return assistant.propose("将「${song.title}」$label", expected) {
        if (songs !== data.songs) desktopText("queue.unavailable") else queueSong(song, next, expected)
    }
}

private fun DesktopModel.requestMove(
    from: Int,
    to: Int,
): String {
    val expected = player.state.value
    if (from !in expected.queue.indices || to !in expected.queue.indices) return desktopText("queue.outside")
    if (from == expected.currentIndex) return desktopText("queue.fixed")
    if (from == to) return desktopText("queue.same")
    val song = player.queue.value.getOrNull(from)
    if (song == null || expected.queue[from] != song.id) return desktopText("queue.changed")
    return assistant.propose("把队列第 ${from + 1} 首「${song.title}」移到第 ${to + 1} 首", expected) {
        player.move(from, to, expected)
        desktopText("queue.added")
    }
}
