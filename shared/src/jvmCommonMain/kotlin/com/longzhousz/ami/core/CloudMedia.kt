package com.longzhousz.ami.core

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** Only official NetEase CDN URLs returned by the authenticated service reach media loaders. */
fun cloudMediaUrl(
    raw: String,
    artwork: Boolean = false,
): String {
    val uri = URI(raw)
    val host = uri.host?.lowercase(Locale.ROOT) ?: error("网易云音频地址无效")
    require(
        uri.scheme in setOf("https", "http") && uri.userInfo == null && uri.port in setOf(-1, 443) &&
            if (artwork) host.matches(Regex("p[0-9]+\\.music\\.126\\.net")) else host.endsWith(".music.126.net"),
    ) { "网易云媒体地址无效" }
    require(raw.length <= 8192)
    return URI("https://$host${uri.rawPath}${uri.rawQuery?.let { "?$it" }.orEmpty()}").toASCIIString()
}

fun cloudPicture(row: JSONObject) = row.optString("cover").takeIf { it.isNotBlank() && it != "null" }?.let { cloudMediaUrl(it, true) }

fun cloudTrack(
    row: JSONObject,
    id: (String) -> String = ::neteaseId,
): CloudTrack {
    val original = row.getString("originalId")
    require(original.matches(Regex("[0-9]{1,20}")))
    return CloudTrack(
        id(row.getString("id")),
        original,
        row.getString("title").take(200),
        row.getString("artist").take(200),
        row.getString("album").take(200),
        row.getLong("duration").coerceIn(0, 86_400_000),
        cloudPicture(row),
        row.optBoolean("available"),
        row.optString("primaryArtistId").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) },
        row.optString("primaryArtistName").takeIf { it.isNotBlank() && it != "null" }?.take(200),
        row.optString("albumId").takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) },
        row.optInt("releaseYear").takeIf { it in 1000..9999 },
    )
}
