import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

/** Short commit hash, with "+" when there are uncommitted changes; "unknown" outside a git checkout. */
fun gitRevision(): String = try {
    fun git(vararg args: String) = ProcessBuilder("git", *args).directory(rootDir).redirectErrorStream(true).start()
        .let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
    val rev = git("rev-parse", "--short", "HEAD")
    // Tracked files only, so stray editor files don't count.
    val dirty = git("status", "--porcelain", "--untracked-files=no").isNotEmpty()
    if (rev.isEmpty() || rev.contains(" ")) "unknown" else rev + if (dirty) "+" else ""
} catch (e: Exception) {
    "unknown"
}

android {
    namespace = "io.github.mtsprout.halfnav"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.mtsprout.halfnav"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "2.6.0"
        buildConfigField("String", "TOMTOM_KEY", "\"${localProps.getProperty("TOMTOM_KEY", "")}\"")
        // Optional: search suggestions from Google Places. Without it, search uses TomTom.
        buildConfigField("String", "GOOGLE_PLACES_KEY", "\"${localProps.getProperty("GOOGLE_PLACES_KEY", "")}\"")
        // Shown on the splash screen, so you can tell which build is on the phone.
        buildConfigField("String", "BUILD_TIME", "\"${SimpleDateFormat("MMM d HH:mm").format(Date())}\"")
        buildConfigField("String", "GIT_REV", "\"${gitRevision()}\"")
    }

    // Release signing key lives outside the repo; its location and password are in
    // local.properties (RELEASE_STORE_FILE etc.). Without them, release builds are unsigned.
    val releaseStore = localProps.getProperty("RELEASE_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = releaseStore
                storePassword = localProps.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProps.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProps.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Strip unused code and resources, and optimize: smaller, faster, not debuggable.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // Native symbol tables in the bundle, so Play can read crashes in the map engine.
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
        }
    }

    // The map engine is native code, ~12 MB per processor type. Build one APK per type instead
    // of one carrying all of them: arm64 for phones, 32-bit ARM for old phones, x86_64 for emulators.
    splits {
        abi {
            // Not for app bundles: Play makes its own per-processor downloads from the bundle.
            isEnable = gradle.startParameter.taskNames.none { it.contains("bundle", ignoreCase = true) }
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// Name the APKs after the app and version. The arm64 release (what phones use) is plain
// HalfNav-1.2.apk; others say what they're for, e.g. HalfNav-1.2-x86_64.apk, HalfNav-1.2-debug.apk.
@Suppress("DEPRECATION")
android.applicationVariants.all {
    val variant = this
    outputs.all {
        val out = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
        val abi = out.getFilter(com.android.build.OutputFile.ABI)
        val parts = listOfNotNull(
            variant.buildType.name.takeIf { it != "release" },
            abi?.takeIf { it != "arm64-v8a" },
        )
        out.outputFileName = "HalfNav-${variant.versionName}" + parts.joinToString("") { "-$it" } + ".apk"
    }
}

dependencies {
    implementation(project(":core"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("org.maplibre.gl:android-sdk:11.13.5")

    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")

    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
}
