import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(21)
    sourceSets.named("main") { kotlin.srcDir(rootProject.file("shared/src/composeMain/kotlin")) }
}

dependencies {
    implementation(project(":shared"))
    implementation("org.jetbrains.compose.ui:ui:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.compose.material:material:1.13.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    implementation("org.json:json:20250517")
    implementation("com.google.zxing:core:3.5.4")
    implementation("net.jthink:jaudiotagger:3.0.1")
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation(kotlin("test-junit"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

// Windows SDK C++/WinRT supplies the OS media controls only. A source-only
// workstation without MSVC can still run the desktop client with foreground keys.
val windowsHost = System.getProperty("os.name").startsWith("Windows")
val mediaBridge = providers.gradleProperty("amiWindowsMedia").map(String::toBooleanStrict).orElse(true)
if (windowsHost && mediaBridge.get()) {
    val mediaResources = layout.buildDirectory.dir("generated/windowsMedia")
    val compileWindowsMedia =
        tasks.register<Exec>("compileWindowsMedia") {
            val sources = layout.projectDirectory.dir("src/windows")
            val output = mediaResources.get().dir("windows-x64")
            inputs.files(sources.file("build.cmd"), sources.file("MediaControls.cpp"))
            outputs.dir(mediaResources)
            workingDir(temporaryDir)
            commandLine("cmd.exe", "/d", "/c", sources.file("build.cmd").asFile.absolutePath, output.asFile.absolutePath)
        }
    sourceSets.main { resources.srcDir(compileWindowsMedia) }
}

// Place the WebView2 host beside the application's resources, never in a user cache.
val loginResources = layout.buildDirectory.dir("generated/loginResources")
val includeLogin = windowsHost || providers.gradleProperty("amiWindowsLogin").orNull == "true"
if (includeLogin) {
    val compileWindowsLogin =
        tasks.register<Exec>("compileWindowsLogin") {
            val sources = layout.projectDirectory.dir("src/windows/login")
            val output = loginResources.get().dir("common/login").asFile
            inputs.dir(sources)
            inputs.file("ami.ico")
            outputs.dir(output)
            commandLine(
                "dotnet",
                "build",
                sources.file("AmiLogin.csproj").asFile.absolutePath,
                "-c",
                "Release",
                "-o",
                output.absolutePath,
                "-p:BaseIntermediateOutputPath=${temporaryDir.invariantSeparatorsPath}/obj/",
            )
        }
    tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(compileWindowsLogin) }
}

compose.desktop {
    application {
        mainClass = "com.longzhousz.ami.desktop.MainKt"
        nativeDistributions {
            if (includeLogin) appResourcesRootDir.set(loginResources)
            targetFormats(TargetFormat.Msi)
            packageName = "AMI"
            packageVersion = providers.gradleProperty("amiWindowsVersion").getOrElse("0.6.2")
            vendor = "longzhousz"
            modules("java.sql", "java.naming", "java.net.http", "jdk.crypto.ec", "jdk.charsets", "jdk.unsupported", "jdk.localedata")
            windows {
                iconFile.set(project.file("ami.ico"))
                upgradeUuid = "15b45bb0-55b4-4bfc-947e-5711a416e3ea"
                perUserInstall = true
                // Keep the MSI in its own per-user folder. jpackage recursively
                // removes INSTALLDIR on uninstall, including any unrelated files.
                dirChooser = false
                menu = true
                shortcut = true
            }
        }
    }
}
