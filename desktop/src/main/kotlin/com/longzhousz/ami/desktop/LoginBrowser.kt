package com.longzhousz.ami.desktop

import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun interface LoginBrowser {
    suspend fun open(confirm: suspend (String) -> String): String?
}

/** AMI owns the WebView2 window and its private pipes. No browser session in arguments or files. */
internal class WindowsLoginBrowser(
    private val start: () -> Process = ::startLoginWindow,
) : LoginBrowser {
    override suspend fun open(confirm: suspend (String) -> String): String? =
        withContext(Dispatchers.IO) {
            val window = start()
            val result = CompletableDeferred<String?>()
            val listener =
                launch {
                    try {
                        window.exchange(result, confirm)
                    } catch (failure: IOException) {
                        // Closing the pipes can interrupt even the first handshake write.
                        // An I/O error in a live session still has to reach the caller.
                        ensureActive()
                        throw failure
                    }
                }
            var verified = false
            try {
                result.await().also { verified = it != null }
            } finally {
                listener.cancel()
                // EOF closes the form on success, navigation and shutdown. A pipe read on
                // Windows need not respond to thread interruption, so also bound the wait.
                try {
                    window.outputStream.use {
                        if (verified) window.reply("VERIFIED")
                    }
                } catch (_: IOException) {
                    // A closed pipe cannot undo a verified and saved account.
                }
                if (!window.waitFor(2, TimeUnit.SECONDS)) window.destroyForcibly()
                window.inputStream.close()
            }
        }

    private fun Process.reply(message: String) {
        outputStream.write((message + "\n").toByteArray(Charsets.UTF_8))
        outputStream.flush()
    }

    private suspend fun Process.exchange(
        result: CompletableDeferred<String?>,
        confirm: suspend (String) -> String,
    ) = coroutineScope {
        val requests = inputStream.bufferedReader(Charsets.UTF_8)
        reply("AMI-LOGIN-1")
        val busy = AtomicBoolean()
        var checking: Job? = null
        while (isActive) {
            val message = requests.readLine() ?: break
            ensureActive()
            if (message == "CLOSED") break
            if (!message.startsWith("SESSION ") || message.length > 16392) throw IOException("Unexpected browser response")
            // Keep reading so closing the window can cancel a slow profile request.
            if (!busy.compareAndSet(false, true)) continue
            checking =
                launch {
                    val name =
                        runCatching { confirm(message.substring(8)) }.getOrElse { error ->
                            if (error !is Exception) throw error
                            if (error is CancellationException) {
                                result.cancel(error)
                                throw error
                            }
                            ensureActive()
                            busy.set(false)
                            reply(if (error is SocketTimeoutException) "TIMEOUT" else "RETRY")
                            return@launch
                        }
                    result.complete(name)
                }
        }
        checking?.cancel()
        ensureActive()
        if (!waitFor(2, TimeUnit.SECONDS) || exitValue() != 0) throw IOException("Browser unavailable")
        result.complete(null)
        Unit
    }
}

private fun startLoginWindow(): Process {
    val resources = System.getProperty("compose.application.resources.dir") ?: throw IOException("Missing application resources")
    val helper = File(resources, "login/AmiLogin.exe").absoluteFile
    if (!helper.isFile) throw IOException("Missing login component")
    return ProcessBuilder(helper.path)
        .directory(helper.parentFile)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
}
