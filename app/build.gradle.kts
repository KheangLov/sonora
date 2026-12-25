import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Every CI build gets a higher versionCode (from the GitHub Actions run number), so Android
// treats it as an update. Local builds stay at 1.
val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val appVersionCode = if (ciRun != null) 100 + ciRun else 1
val appVersionName = if (ciRun != null) "1.1.$ciRun" else "1.1.0-dev"

// One stable release key, so a new APK installs over the old app and keeps your library.
// CI decodes it from the SIGNING_KEYSTORE_BASE64 secret (see README, "Signing").
// Locally, put the same values in keystore.properties (git-ignored) or leave them out.
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(prop)?.takeIf { it.isNotBlank() }
val releaseStoreFile = signingValue("SONORA_KEYSTORE_FILE", "storeFile")?.let { file(it) }?.takeIf { it.exists() }
val releaseStorePassword = signingValue("SONORA_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("SONORA_KEY_ALIAS", "keyAlias") ?: "sonora"
val releaseKeyPassword = signingValue("SONORA_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
val releaseStoreType = signingValue("SONORA_KEYSTORE_TYPE", "storeType")
val hasReleaseKey = releaseStoreFile != null && releaseStorePassword != null

android {
    namespace = "com.sonora.music"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sonora.music"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        // Where the in-app updater looks for new builds (GitHub Releases of this repo).
        buildConfigField("String", "UPDATE_REPO", "\"KheangLov/sonora\"")
        buildConfigField("boolean", "RELEASE_SIGNED", hasReleaseKey.toString())
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                releaseStoreType?.let { storeType = it }
            }
        }
    }

    buildTypes {
        release {
            // R8 full-mode shrinking + resource shrinking = small, fast APK.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The release key when it's set up; otherwise the debug key, which CI makes fresh on
            // every run (such an APK only installs after uninstalling the old one).
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses java.time / java.nio APIs
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.3")

    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.webkit:webkit:1.12.1")
    // Installs the baseline profiles (ours in src/main/baseline-prof.txt + Compose's own) when the
    // APK is sideloaded, so the code is compiled ahead of time: smoother scrolling and animations
    // from the first launch instead of after days of background compilation.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // Home screen widget
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Playback
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("com.google.guava:guava:33.3.1-android")

    // Offline library + downloads
    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Network + images
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // YouTube extraction (same engine NewPipe uses). If YouTube breaks playback,
    // bump this to the newest tag at https://github.com/TeamNewPipe/NewPipeExtractor/releases
    // Note: v0.27.2 and later are partly written in Kotlin 2.5, so bumping past v0.27.1
    // also means moving this project's Kotlin plugin (and AGP/KSP to match) to 2.4 or newer.
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")

    // Live YouTube smoke test (app/src/test); see the opt-in switch below.
    testImplementation("junit:junit:4.13.2")
}

// The YouTube smoke test talks to the real YouTube, so it only runs when asked:
//   ./gradlew :app:testDebugUnitTest -Psonora.smoke=true
// The weekly "Build APK" run in GitHub Actions turns it on.
tasks.withType<Test>().configureEach {
    if (!project.hasProperty("sonora.smoke")) {
        exclude("**/*SmokeTest*")
    }
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
