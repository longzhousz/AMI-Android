package com.longzhousz.ami

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.view.inspector.WindowInspector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import com.longzhousz.ami.core.experience.ExperiencePage
import com.longzhousz.ami.data.ExperienceChatFailure
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Pass one fixed assistant tool call into the live task before the host reclaims its process. */
class SettingsRecoveryShortcutReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (!isOrderedBroadcast) return
        resultCode = Activity.RESULT_CANCELED
        if (context.packageName != "com.longzhousz.ami" || intent.action != "com.longzhousz.ami.qa.OPEN_SETTINGS_FROM_ASSISTANT") return
        if (Build.HARDWARE != "ranchu" && Build.HARDWARE != "goldfish") return
        if (context.getSystemService(UserManager::class.java)?.isSystemUser != false) return
        val source =
            when (intent.getStringExtra("source")) {
                "album" -> ExperiencePage.ALBUM
                "player" -> ExperiencePage.PLAYER
                else -> return
            }
        // A Dialog can own window focus while the originating Activity is still resumed.
        val activity =
            WindowInspector
                .getGlobalWindowViews()
                .mapNotNull { it.findViewTreeViewModelStoreOwner() as? MainActivity }
                .distinct()
                .singleOrNull { it.lifecycle.currentState == Lifecycle.State.RESUMED } ?: return
        val pending = goAsync()
        activity.lifecycleScope.launch {
            try {
                val model = ViewModelProvider(activity)[AmiViewModel::class.java]
                val runtime = model.experienceRuntime
                if (runtime.presentedPage != source) return@launch
                val song =
                    model.repository.library.value.songs
                        .singleOrNull() ?: return@launch
                if (song.id != "qa-host-recovery" || song.uri != "content://com.longzhousz.ami.test.fixtures/document/album.wav") return@launch
                if (source == ExperiencePage.PLAYER && model.player.state.value.id != song.id) return@launch
                val origin = runtime.context()
                if (!runtime.hasAssistantVisit(origin.assistantVisit)) return@launch
                val arguments = JSONObject().put("operation", "open_native").put("destination", "login")
                if (runtime.execute(SYSTEM_TOOL, arguments, origin).code == "system_navigation_requested") {
                    pending.resultCode = Activity.RESULT_FIRST_USER
                }
            } catch (_: ExperienceChatFailure) {
                // The page or account changed before the runtime could supply its origin.
                pending.resultCode = Activity.RESULT_CANCELED
            } finally {
                pending.finish()
            }
        }
    }
}
