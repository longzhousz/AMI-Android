import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    android {
        namespace = "com.longzhousz.ami.shared"
        compileSdk = 37
        minSdk = 33
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        withHostTestBuilder {}.configure {}
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    sourceSets {
        named("androidHostTest") { dependencies { implementation("org.json:json:20250517") } }
        named("desktopMain") { dependencies { implementation("org.json:json:20250517") } }
        androidMain { kotlin.srcDir("src/jvmCommonMain/kotlin") }
        named("desktopMain") { kotlin.srcDir("src/jvmCommonMain/kotlin") }
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
    }
}
