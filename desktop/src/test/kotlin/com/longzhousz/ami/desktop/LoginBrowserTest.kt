package com.longzhousz.ami.desktop

import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class LoginBrowserTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun onlineOpensOneBrowserAndCancelsItOnNavigation() =
        runBlocking(Dispatchers.Main) {
            val opened = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            var windows = 0
            val browser =
                LoginBrowser {
                    windows++
                    opened.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        closed.complete(Unit)
                    }
                }
            val home = temporary.newFolder()
            val local = temporary.newFolder()
            local.silence()
            Library(home).use { it.scan(local) }
            val model = DesktopModel(home, browser = browser)
            try {
                withTimeout(5000) { while (model.busy) delay(5) }
                model.navigate(Page.Online)
                withTimeout(5000) { opened.await() }
                assertTrue(model.browserOpen)
                model.login()
                model.navigate(Page.Online)
                assertEquals(1, windows)
                model.navigate(Page.Library)
                withTimeout(5000) { closed.await() }
                assertFalse(model.browserOpen)
                assertFalse(model.cloudBusy)
                assertNull(model.cloudUser)
                model.login()
                assertEquals(1, windows)
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun browserFailureCanBeRetriedAndClosingDoesNotReopenIt() =
        runBlocking(Dispatchers.Main) {
            var attempts = 0
            val model =
                DesktopModel(
                    temporary.newFolder(),
                    browser =
                        LoginBrowser {
                            if (++attempts == 1) throw java.io.IOException("unavailable")
                            null
                        },
                )
            try {
                model.navigate(Page.Online)
                withTimeout(5000) { while (model.cloudBusy) delay(10) }
                assertEquals("login.unavailable", model.loginMessage)
                model.login()
                assertNull(model.loginMessage)
                assertFalse(model.browserOpen)
                assertEquals(2, attempts)
                assertNull(model.cloudUser)
            } finally {
                model.shutdown()
            }
        }

    @Test
    fun rejectedProfileCanBeRetriedInTheSameWindow() = retryThenVerify("retry")

    @Test
    fun timeoutReachesTheWindowAndAllowsAnotherAttempt() = retryThenVerify("timeout")

    private fun retryThenVerify(mode: String) =
        runBlocking {
            val process = fixture(mode)
            var attempts = 0
            val name =
                withTimeout(10000) {
                    WindowsLoginBrowser { process }.open { cookie ->
                        if (++attempts == 1) {
                            if (mode == "timeout") throw SocketTimeoutException()
                            error("bad profile")
                        }
                        check(cookie == "MUSIC_U=second")
                        "Verified"
                    }
                }
            assertEquals("Verified", name)
            assertEquals(2, attempts)
            assertFalse(process.isAlive)
            assertEquals(0, process.exitValue())
        }

    @Test
    fun cancellingVerificationDoesNotSendARetryOrSuccess() =
        runBlocking {
            val process = fixture("cancel")
            val login =
                async {
                    WindowsLoginBrowser { process }.open { throw CancellationException("cancelled") }
                }
            withTimeout(10000) { login.join() }
            assertTrue(login.isCancelled)
            assertEquals(0, process.exitValue())
        }

    @Test
    fun duplicateSubmissionCannotBlockClosingDuringVerification() =
        runBlocking {
            val process = fixture("close")
            var attempts = 0
            val login =
                async {
                    WindowsLoginBrowser { process }.open {
                        attempts++
                        delay(15000)
                        fail("A closed window must not complete sign-in")
                    }
                }
            withTimeout(10000) { login.join() }
            assertTrue(login.isCancelled || login.await() == null)
            assertTrue(attempts <= 1)
            assertFalse(process.isAlive)
        }

    @Test
    fun cancellingBreaksAnIdlePipeRead() =
        runBlocking {
            val process = fixture("idle")
            val started = CompletableDeferred<Unit>()
            val login =
                launch {
                    WindowsLoginBrowser { process.also { started.complete(Unit) } }.open { fail("unexpected session") }
                }
            withTimeout(10000) {
                started.await()
                login.cancelAndJoin()
            }
            assertFalse(process.isAlive)
        }

    @Test
    fun closingDuringTheHandshakePreservesCancellationButAnActiveWriteFailureStillPropagates() =
        runBlocking {
            val process = InterruptedHandshake(block = true)
            val login =
                launch {
                    WindowsLoginBrowser { process }.open { fail("unexpected profile") }
                    fail("expected cancellation")
                }
            withTimeout(10_000) {
                process.writing.await()
                login.cancelAndJoin()
            }
            assertTrue(login.isCancelled)
            assertFailsWith<IOException> {
                WindowsLoginBrowser { InterruptedHandshake(block = false) }.open { fail("unexpected profile") }
            }
            Unit
        }

    private class InterruptedHandshake(
        private val block: Boolean,
    ) : Process() {
        val writing = CompletableDeferred<Unit>()
        private val closed = CountDownLatch(1)
        private val sink =
            object : OutputStream() {
                override fun write(value: Int) {
                    writing.complete(Unit)
                    if (block) check(closed.await(10, TimeUnit.SECONDS))
                    throw IOException("closed fixture pipe")
                }

                override fun close() = closed.countDown()
            }

        override fun getOutputStream(): OutputStream = sink

        override fun getInputStream(): InputStream = InputStream.nullInputStream()

        override fun getErrorStream(): InputStream = InputStream.nullInputStream()

        override fun waitFor() = 0

        override fun exitValue() = 0

        override fun destroy() = sink.close()
    }

    private fun fixture(mode: String): Process {
        val cp =
            listOf(LoginFixture::class.java, Unit::class.java)
                .joinToString(File.pathSeparator) {
                    File(
                        it.protectionDomain.codeSource.location
                            .toURI(),
                    ).path
                }
        return ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", cp, LoginFixture::class.java.name, mode).start()
    }
}

/** A separate, offline process exercises the actual native window pipe protocol. */
object LoginFixture {
    @JvmStatic
    fun main(args: Array<String>) {
        check(readln() == "AMI-LOGIN-1")
        if (args.single() != "idle") println("SESSION MUSIC_U=fixture")
        when (args.single()) {
            "retry", "timeout" -> {
                val expected = if (args.single() == "timeout") "TIMEOUT" else "RETRY"
                check(readln() == expected)
                println("SESSION MUSIC_U=second")
                check(readln() == "VERIFIED")
            }

            "close" -> {
                println("SESSION MUSIC_U=duplicate")
                println("CLOSED")
                return
            }
        }
        check(readlnOrNull() == null)
    }
}
