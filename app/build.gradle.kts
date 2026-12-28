plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val assistantAdk = providers.gradleProperty("amiAssistantAdk").map(String::toBooleanStrict).getOrElse(false)
val assistantHarnessInstrument = providers.gradleProperty("amiAssistantHarnessInstrument").map(String::toBooleanStrict).getOrElse(false)

android {
    namespace = "com.longzhousz.ami"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.longzhousz.ami"
        minSdk = 33
        targetSdk = 37
        versionCode = 66
        versionName = "0.6.12"
        testInstrumentationRunner =
            if (assistantHarnessInstrument) "com.longzhousz.ami.AssistantHarnessInstrumentation" else "com.longzhousz.ami.RecoverySeedInstrumentation"
        buildConfigField("boolean", "ASSISTANT_HARNESS_FIXTURE", "false")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    signingConfigs {
        if (System.getenv("AMI_KEYSTORE_PATH") != null) {
            create("distribution") {
                storeFile = file(System.getenv("AMI_KEYSTORE_PATH"))
                storePassword = System.getenv("AMI_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AMI_KEY_ALIAS")
                keyPassword = System.getenv("AMI_KEY_PASSWORD")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("distribution")
        }
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            matchingFallbacks += "release"
        }
        create("cloudPreview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".cloudpreview"
            versionNameSuffix = "-cloud-preview"
            matchingFallbacks += "release"
        }
        create("phonePreview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".phonepreview"
            versionNameSuffix = "-phone-preview"
            matchingFallbacks += "release"
        }
        create("neteasePreview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".neteasepreview"
            versionNameSuffix = "-netease-preview"
            matchingFallbacks += "release"
        }
        create("musicPreview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".music"
            matchingFallbacks += "release"
        }
        create("assistantTest") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".assistanttest"
            matchingFallbacks += "release"
            if (assistantHarnessInstrument) {
                buildConfigField("boolean", "ASSISTANT_HARNESS_FIXTURE", "true")
                proguardFiles("assistant-harness-target-rules.pro")
            }
        }
    }
    packaging { resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1") }
    sourceSets.named("main") { kotlin.directories.add("../shared/src/composeMain/kotlin") }
    testOptions { unitTests.isReturnDefaultValues = true }
    if (assistantHarnessInstrument) {
        testBuildType = "assistantTest"
        // The test APK starts the comparison using only Android framework APIs.
        sourceSets.named("androidTest") {
            java.setSrcDirs(listOf("src/assistantHarnessTest/java"))
            kotlin.setSrcDirs(emptyList<String>())
        }
    }
}

androidComponents {
    if (assistantAdk) {
        beforeVariants(selector().withBuildType("assistantTest")) { variant ->
            variant.hostTests.getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE).enable = true
        }
    }
    onVariants { variant ->
        val useAdk = assistantAdk && variant.buildType == "assistantTest"
        val runtime = if (useAdk) "assistantAdk" else "assistantKotlin"
        checkNotNull(variant.sources.kotlin).addStaticSourceDirectory("src/$runtime/kotlin")
        if (assistantHarnessInstrument && variant.buildType == "assistantTest") {
            checkNotNull(variant.sources.kotlin).addStaticSourceDirectory("src/assistantHarness/kotlin")
        }
        if (useAdk) {
            variant.packaging.resources.merges
                .addAll("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES")
        }
    }
    onVariants(selector().withBuildType("musicPreview")) { variant ->
        val name = providers.gradleProperty("amiMusicVersionName").orNull
        val code = providers.gradleProperty("amiMusicVersionCode").orNull
        if (name != null || code != null) {
            require(name != null && code != null) { "Set amiMusicVersionName and amiMusicVersionCode together" }
            variant.outputs.forEach { output ->
                output.versionName.set(name)
                output.versionCode.set(code.toInt())
            }
        }
    }
    onVariants(selector().withBuildType("assistantTest")) { variant ->
        val testVersion = "0.5.15-test"
        variant.outputs.forEach { output ->
            output.versionName.set(testVersion)
            output.versionCode.set(73)
            output.outputFileName.set("AMI-Android-$testVersion.apk")
        }
    }
}

dependencies {
    implementation(project(":shared"))
    if (assistantAdk) {
        add("assistantTestImplementation", "com.google.adk:google-adk-kotlin-core-android:1.6.0") {
            // Android supplies XmlPullParser. The AMI adapter uses only native tools.
            exclude(group = "net.sf.kxml", module = "kxml2")
        }
    }
    implementation(platform("androidx.compose:compose-bom:2026.03.00"))
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.json:json:20240303")
    if (!assistantHarnessInstrument) {
        androidTestImplementation("androidx.test:runner:1.7.0")
        androidTestImplementation("androidx.test.ext:junit:1.3.0")
        androidTestImplementation("androidx.test:rules:1.7.0")
        androidTestImplementation("androidx.test:core-ktx:1.7.0")
        androidTestImplementation(platform("androidx.compose:compose-bom:2026.03.00"))
        androidTestImplementation("androidx.compose.ui:ui-test-junit4")
        // Compose's older transitive Espresso uses hidden input APIs removed on API 37.
        androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    }
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
