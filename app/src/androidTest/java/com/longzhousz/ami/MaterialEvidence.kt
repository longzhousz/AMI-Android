package com.longzhousz.ami

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Opt-in, private export of the synthetic fixture images and the pixels used by its assertions. */
internal class MaterialEvidence private constructor(
    private val directory: File,
    private val samples: File,
) {
    fun image(
        name: String,
        bitmap: Bitmap,
    ) {
        File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    /** Device frame including the app, Dialog window and IME in a synthetic fixture. */
    fun screen(name: String) {
        val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            image(name, bitmap)
            row("$name.png")
        } finally {
            bitmap.recycle()
        }
    }

    fun row(vararg values: Any) {
        samples.appendText(values.joinToString(",") + "\n")
    }

    companion object {
        fun open(
            scenario: String,
            header: String,
        ): MaterialEvidence? {
            val run = InstrumentationRegistry.getArguments().getString("amiMaterialEvidence") ?: return null
            require(run.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")))
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val directory = File(context.filesDir, "qa/material/$run/$scenario")
            check(directory.mkdirs() || directory.isDirectory)
            val configuration = context.resources.configuration
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            val version = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            val environment =
                JSONObject()
                    .put("scenario", scenario)
                    .put("package", context.packageName)
                    .put("versionName", version.versionName)
                    .put("versionCode", version.longVersionCode)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("model", Build.MODEL)
                    .put("densityDpi", configuration.densityDpi)
                    .put("fontScale", configuration.fontScale.toDouble())
                    .put("orientation", configuration.orientation)
                    .put("displayRefreshHz", display?.refreshRate?.toDouble() ?: JSONObject.NULL)
            File(directory, "environment.json").writeText(environment.toString(2))
            val samples = File(directory, "samples.csv").apply { writeText("$header\n") }
            return MaterialEvidence(directory, samples)
        }
    }
}

internal fun evidenceArgb(pixel: Int): String = String.format(Locale.ROOT, "#%08X", pixel)
