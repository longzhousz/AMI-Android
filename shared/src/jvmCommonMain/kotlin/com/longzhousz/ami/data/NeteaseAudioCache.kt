package com.longzhousz.ami.data

import com.longzhousz.ami.core.cloudMediaUrl
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/** A caller-owned partial file is publishable only after all advertised bytes and the provider checksum match. */
fun NeteaseAudio.downloadTo(
    part: File,
    open: (String) -> HttpURLConnection = { URI(it).toURL().openConnection() as HttpURLConnection },
    elapsedRealtime: () -> Long = { System.nanoTime() / 1_000_000L },
    checkActive: () -> Unit,
): Long {
    require(bytes > 0)
    checkActive()
    val http = open(cloudMediaUrl(url))
    try {
        http.instanceFollowRedirects = false
        http.connectTimeout = 7000
        http.readTimeout = 15000
        http.setRequestProperty("Accept-Encoding", "identity")
        require(http.responseCode == 200)
        require(http.contentLengthLong == -1L || http.contentLengthLong == bytes)
        val digest = MessageDigest.getInstance("MD5")
        val started = elapsedRealtime()
        var size = 0L
        http.inputStream.use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    check(elapsedRealtime() - started < 180_000)
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    require(size <= bytes)
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
                output.fd.sync()
            }
        }
        require(size == bytes)
        if (md5 != null) require(digest.digest().joinToString("") { "%02x".format(it) } == md5)
        return size
    } finally {
        http.disconnect()
    }
}
