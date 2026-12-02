package com.longzhousz.ami

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Standalone login window; the test only creates a synthetic page, form and cookie. */
@RunWith(AndroidJUnit4::class)
class LoginWindowSizeTest {
    @Test fun rotatingAnInProgressLoginKeepsThePageAndCancellingClearsTheSession() {
        ActivityScenario.launch(NeteaseLoginActivity::class.java).use { scenario ->
            lateinit var login: WebView
            await {
                read(scenario) {
                    login = it
                    it.url?.startsWith("https://music.163.com/") == true
                }
            }
            scenario.onActivity {
                login.stopLoading()
                login.settings.blockNetworkLoads = true
                CookieManager.getInstance().setCookie(FIXTURE_ORIGIN, "ami_fixture=1")
                login.loadDataWithBaseURL(FIXTURE_ORIGIN, "<input id='step'>", "text/html", "UTF-8", null)
            }
            await { javascript(scenario, "document.getElementById('step') !== null") == "true" }
            assertEquals("\"step two\"", javascript(scenario, "document.getElementById('step').value='step two'"))
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            await { read(scenario) { it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE } }
            assertTrue(read(scenario) { it === login })
            assertEquals("\"step two\"", javascript(scenario, "document.getElementById('step').value"))
            assertTrue(
                CookieManager
                    .getInstance()
                    .getCookie(FIXTURE_ORIGIN)
                    .orEmpty()
                    .contains("ami_fixture=1"),
            )
        }
        await {
            !CookieManager
                .getInstance()
                .getCookie(FIXTURE_ORIGIN)
                .orEmpty()
                .contains("ami_fixture=1")
        }
    }

    private fun NeteaseLoginActivity.webView() = findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<WebView>().single()

    private fun read(
        scenario: ActivityScenario<NeteaseLoginActivity>,
        predicate: (WebView) -> Boolean,
    ): Boolean {
        var result = false
        scenario.onActivity { result = predicate(it.webView()) }
        return result
    }

    private fun javascript(
        scenario: ActivityScenario<NeteaseLoginActivity>,
        script: String,
    ): String {
        val value = AtomicReference("")
        val complete = CountDownLatch(1)
        scenario.onActivity {
            it.webView().evaluateJavascript(script) { result ->
                value.set(result)
                complete.countDown()
            }
        }
        assertTrue(complete.await(3, TimeUnit.SECONDS))
        return value.get()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Login window did not reach the expected state" }
            SystemClock.sleep(40)
        }
    }

    companion object {
        private const val FIXTURE_ORIGIN = "https://ami.invalid/"
    }
}
