plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.android.kotlin.multiplatform.library") version "9.4.1" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.5.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.compose") version "1.13.0" apply false
    id("com.diffplug.spotless") version "8.11.0"
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
}

// Pin the formatter inputs for CI as well as editor integrations.
val kotlinStyle =
    mapOf(
        "ktlint_code_style" to "ktlint_official",
        "max_line_length" to "160",
        "ktlint_standard_no-wildcard-imports" to "disabled",
        "ktlint_standard_max-line-length" to "disabled",
        "ktlint_function_naming_ignore_when_annotated_with" to "Composable",
    )

spotless {
    kotlin {
        target("app/src/**/*.kt", "shared/src/**/*.kt", "desktop/src/**/*.kt")
        ktlint("1.8.0").editorConfigOverride(kotlinStyle)
    }
    kotlinGradle {
        target("*.gradle.kts", "app/*.gradle.kts", "shared/*.gradle.kts", "desktop/*.gradle.kts")
        ktlint("1.8.0").editorConfigOverride(kotlinStyle)
    }
}

detekt {
    toolVersion = "1.23.8"
    buildUponDefaultConfig = false
    source.setFrom("app/src/main/java", "shared/src/commonMain/kotlin", "shared/src/jvmCommonMain/kotlin", "shared/src/composeMain/kotlin", "desktop/src/main/kotlin")
    config.setFrom("config/detekt.yml")
    baseline = file("config/detekt-baseline.xml")
}
