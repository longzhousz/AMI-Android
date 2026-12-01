package com.longzhousz.ami.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val SKILLS_UNAUTHORIZED = 11_534_343

internal class QqMusicSkillsFailure(
    val code: String,
) : IOException(code)

/** The bearer key is sent only to the documented search endpoint. */
internal class QqMusicSkillsClient(
    private val open: (String) -> HttpURLConnection = { URI(it).toURL().openConnection() as HttpURLConnection },
) {
    private val closer = Dispatchers.IO.limitedParallelism(1)

    suspend fun search(
        key: String,
        query: String,
        page: Int,
        beforeSend: () -> Unit,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("params", JSONObject().put("keyword", query).put("type", "0").put("page", page))
                    .put("comm", JSONObject().put("skill_version", "0.0.3"))
            val connection = open("https://a.y.qq.com/discover/search")
            suspendCancellableCoroutine { response ->
                val worker =
                    launch {
                        try {
                            ensureActive()
                            beforeSend()
                            response.resume(read(connection, key, body))
                        } catch (
                            @Suppress("TooGenericExceptionCaught") error: Exception,
                        ) {
                            if (response.isActive) response.resumeWithException(error)
                        } finally {
                            connection.disconnect()
                        }
                    }
                response.invokeOnCancellation {
                    worker.cancel()
                    closer.dispatch(EmptyCoroutineContext) { runCatching { connection.disconnect() } }
                }
            }
        }

    private fun read(
        connection: HttpURLConnection,
        key: String,
        body: JSONObject,
    ): JSONObject {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 7_000
        connection.readTimeout = 10_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $key")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        when (connection.responseCode) {
            HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN -> throw QqMusicSkillsFailure(QQ_MUSIC_KEY_REJECTED)
            429 -> throw QqMusicSkillsFailure(QQ_MUSIC_RATE_LIMITED)
            !in 200..299 -> throw QqMusicSkillsFailure(QQ_MUSIC_SEARCH_FAILED)
        }
        val limit = 256 * 1024
        val bytes = connection.inputStream.use { it.readNBytes(limit + 1) }
        if (bytes.size > limit) throw QqMusicSkillsFailure(QQ_MUSIC_SEARCH_FAILED)
        val result = JSONObject(bytes.toString(Charsets.UTF_8))
        if (result.optInt("ret") == SKILLS_UNAUTHORIZED) throw QqMusicSkillsFailure(QQ_MUSIC_KEY_REJECTED)
        if (result.hasErrorCode("ret") || result.hasErrorCode("sub_ret")) {
            throw QqMusicSkillsFailure(QQ_MUSIC_SEARCH_FAILED)
        }
        return result
    }

    private fun JSONObject.hasErrorCode(name: String): Boolean = !isNull(name) && opt(name).toString().toDoubleOrNull() != 0.0
}
