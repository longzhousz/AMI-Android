package com.longzhousz.ami.desktop

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only preferences for this computer. Never included in ami.personal or shared with other devices. */
internal data class DesktopOptions(
    val gain: Float = 1f,
    val muted: Boolean = false,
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
            val json = JSONObject().put("gain", gain).put("muted", muted)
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
                )
            } catch (_: IOException) {
                DesktopOptions()
            } catch (_: JSONException) {
                DesktopOptions()
            }
        }
    }
}
