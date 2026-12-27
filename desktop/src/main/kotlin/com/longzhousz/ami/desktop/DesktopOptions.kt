package com.longzhousz.ami.desktop

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class WindowAnchor(
    val x: Int,
    val y: Int,
)

private fun JSONObject.anchor(name: String): WindowAnchor? {
    val keys = optJSONObject(name) ?: return null
    val x = keys.optInt("x", Int.MAX_VALUE)
    val y = keys.optInt("y", Int.MAX_VALUE)
    return if (x in -100_000..100_000 && y in -100_000..100_000) WindowAnchor(x, y) else null
}

private fun WindowAnchor.json() = JSONObject().put("x", x).put("y", y)

/** Only preferences for this computer. Never included in ami.personal or shared with other devices. */
internal data class DesktopOptions(
    val gain: Float = 1f,
    val muted: Boolean = false,
    val systemMedia: Boolean = true,
    val pinned: Boolean = true,
    val captionSize: Int = 28,
    val secondLine: Boolean = true,
    val miniAnchor: WindowAnchor? = null,
    val lyricsAnchor: WindowAnchor? = null,
) {
    val volume get() = if (muted) 0f else gain

    fun withVolume(level: Float): DesktopOptions =
        when {
            !level.isFinite() -> this
            level <= 0 -> copy(muted = true)
            else -> copy(gain = level.coerceAtMost(1f), muted = false)
        }

    fun write(home: File) {
        val target = home.toPath().resolve(NAME)
        val temp = Files.createTempFile(home.toPath(), ".desktop-", ".tmp")
        try {
            val json =
                JSONObject()
                    .put("gain", gain)
                    .put("muted", muted)
                    .put("systemMedia", systemMedia)
                    .put("pinned", pinned)
                    .put("captionSize", captionSize)
                    .put("secondLine", secondLine)
            miniAnchor?.let { json.put("miniAnchor", it.json()) }
            lyricsAnchor?.let { json.put("lyricsAnchor", it.json()) }
            Files.writeString(temp, json.toString())
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        private const val NAME = "desktop.json"

        fun read(home: File): DesktopOptions {
            val target = home.resolve(NAME)
            if (!target.isFile || target.length() !in 1..4096L) return DesktopOptions()
            return try {
                val json = JSONObject(target.readText())
                DesktopOptions(
                    gain = json.optDouble("gain").toFloat().takeIf { it > 0f && it <= 1f } ?: 1f,
                    muted = json.optBoolean("muted"),
                    systemMedia = json.optBoolean("systemMedia", true),
                    pinned = json.optBoolean("pinned", true),
                    captionSize = json.optInt("captionSize", 28).coerceIn(18, 40),
                    secondLine = json.optBoolean("secondLine", true),
                    miniAnchor = json.anchor("miniAnchor"),
                    lyricsAnchor = json.anchor("lyricsAnchor"),
                )
            } catch (_: IOException) {
                DesktopOptions()
            } catch (_: JSONException) {
                DesktopOptions()
            }
        }
    }
}
