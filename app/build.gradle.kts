import com.android.build.api.variant.FilterConfiguration
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import java.util.Properties

val localProps = Properties()
val localPropsFile = rootProject.file("local.properties")
if (localPropsFile.exists()) localProps.load(localPropsFile.inputStream())

// Release identity lives in version.properties so the APK, BuildConfig,
// Settings UI, tag gate, and release docs cannot drift apart.
// scripts/make-release.sh is the only supported way to bump these values.
val releaseProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use(::load)
}
val appVersionCode = releaseProps.getProperty("versionCode")?.trim()?.toIntOrNull()
    ?: error("version.properties must define a numeric versionCode")
val appVersionName = releaseProps.getProperty("versionName")?.trim()?.takeIf { it.isNotEmpty() }
    ?: error("version.properties must define versionName")

// Build-matrix toggles (override via -PenableAbiSplits=false or -PminifyRelease=true):
//   - enableAbiSplits defaults to true so release builds emit universal + per-ABI APKs
//     (arm64-v8a, armeabi-v7a, x86_64, x86) with monotonic versionCode offsets.
//   - minifyRelease defaults to false so 2 GiB local build hosts stay fast and auditable;
//     pass -PminifyRelease=true (used by CI slim builds) to run R8 + resource shrinking.
val enableAbiSplits = providers.gradleProperty("enableAbiSplits")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(true)
    .get()
val minifyRelease = providers.gradleProperty("minifyRelease")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)
    .get()

// Release keystore resolution order (first hit wins):
//   1. Environment variables (used by GitHub Actions CI):
//        KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
//      (CI writes KEYSTORE_BASE64 secret to $RUNNER_TEMP/release.keystore
//       and exports KEYSTORE_PATH to it — see .github/workflows/build-release.yml)
//   2. local.properties (local dev machine, never committed):
//        KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
fun signingValue(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(name)?.takeIf { it.isNotBlank() }

val keystorePath = signingValue("KEYSTORE_PATH")
val keystoreFile = keystorePath?.let { rootProject.file(it).takeIf { f -> f.exists() } }
    ?: keystorePath?.let { file(it).takeIf { f -> f.exists() } }
val hasReleaseKey = keystoreFile != null &&
    signingValue("KEYSTORE_PASSWORD") != null &&
    signingValue("KEY_ALIAS") != null &&
    signingValue("KEY_PASSWORD") != null

if (!hasReleaseKey) {
    logger.warn(
        "[fork] No release keystore configured (KEYSTORE_PATH/KEYSTORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD). " +
        "Release builds will fall back to the debug key. " +
        "For Play-store-quality releases set up a keystore — see docs/RELEASE.md."
    )
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    // NOTE (fork): namespace stays "social.tbone" on purpose.
    // The namespace controls generated code (R, BuildConfig, Hilt) and all
    // Kotlin sources live under social.tbone.* — keeping it avoids touching
    // 200+ files. Install identity comes from applicationId below, which IS
    // different from upstream, so T-Post installs side-by-side with T-Bone
    // (social.tbone) and every other fork in this lineage without replacing
    // any of them.
    namespace = "social.tbone"
    compileSdk = 34

    // F-Droid / IzzyOnDroid reproducible-build requirement: never embed the
    // opaque Google Play dependency signing block inside APKs or AABs.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    defaultConfig {
        // FORK IDENTITY — side-by-side with every upstream install.
        applicationId = "social.tpost"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("boolean", "IS_BETA", "false")
        buildConfigField("boolean", "IS_MINIFIED", minifyRelease.toString())
    }

    // Only one distribution remains. The `fdroid` flavor was scrapped in 0.8.4
    // (see CHANGELOG): maintaining a second, self-updater-free build with its own
    // manifest overlay cost more than it delivered, and Zapstore publishes the very
    // same `direct` APK. The flavor *name* is kept because it is baked into a year of
    // task names, output paths, release manifests and docs — renaming it to nothing
    // would break all of them for no user-visible gain.
    flavorDimensions += "distribution"
    productFlavors {
        create("direct") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("String", "DISTRIBUTION", "\"direct\"")
            buildConfigField("boolean", "ENABLE_SELF_UPDATER", "true")
        }
    }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            // Per-ABI APKs keep each APK ~67 MiB with bundled yt-dlp + FFmpeg
            // instead of a ~210 MiB fat universal APK (same strategy as DBase/F-Droid).
            isUniversalApk = false
        }
    }

    signingConfigs {
        getByName("debug") {
            // Match release signing schemes (v1 + v2 + v3) so debug APKs also
            // install cleanly on GrapheneOS and other strict Android installers.
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        create("release") {
            if (hasReleaseKey) {
                storeFile = keystoreFile
                storePassword = signingValue("KEYSTORE_PASSWORD")
                keyAlias = signingValue("KEY_ALIAS")
                keyPassword = signingValue("KEY_PASSWORD")
            } else {
                // Fallback: sign release with the debug key so CI / local
                // builds never break when no keystore is configured.
                // The workflow marks such APKs clearly in the release notes.
                //
                // NOTE: we must go through signingConfigs.getByName("debug").
                // The bare `debug` accessor is only available inside
                // buildTypes { } (AGP registers it there), so referencing
                // `debug.signingConfig` from inside signingConfigs { } fails
                // Kotlin DSL script compilation and breaks the whole build.
                val debugSigning = signingConfigs.getByName("debug")
                storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
                    .takeIf { it.exists() }
                    ?: debugSigning.storeFile
                storePassword = debugSigning.storePassword
                keyAlias = debugSigning.keyAlias
                keyPassword = debugSigning.keyPassword
            }
            // Sign with v1 + v2 + v3 for maximum installer compatibility
            // (GrapheneOS and other strict installers are happiest with v1
            // present). The v1 JAR signature used to be corrupted by
            // BouncyCastle's META-INF/versions/** OSGi entries, which carry
            // POSIX permission bits; those entries are excluded in the
            // packaging block below so v1 is clean.
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            // Unminified by default for fast 2 GiB local builds and easy source
            // auditing; pass -PminifyRelease=true to build the R8-shrunk APK.
            isMinifyEnabled = minifyRelease
            isShrinkResources = minifyRelease
            if (minifyRelease) {
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro"
                )
            }
            // IS_BETA is referenced in SettingsScreen.kt; define it for release
            // too so directRelease compiles. beta overrides it to true below.
            buildConfigField("boolean", "IS_BETA", "false")
            // Omit VCS metadata from release APKs for reproducible FOSS builds.
            vcsInfo {
                include = false
            }
        }
        create("beta") {
            initWith(getByName("release"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            buildConfigField("boolean", "IS_BETA", "true")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

// Small build hosts (2 GiB, no swap) cannot hold the Gradle daemon *and* a
// default-512m forked javac at the same time — the pair gets OOM-killed mid
// `compileDirectReleaseJavaWithJavac`. Generated Java (Hilt/KSP/Room) compiles
// comfortably in 320m.
tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach {
    options.forkOptions.memoryMaximumSize = "320m"
}

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Unit tests run on the plain JVM; let android.* stubs return defaults.
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            // Required by youtubedl-android so bundled Python, yt-dlp, and FFmpeg
            // binaries are extracted into nativeLibraryDir and executable on Android 10+.
            useLegacyPackaging = true
        }
        resources {
            // BouncyCastle ships multi-release OSGi manifests under
            // META-INF/versions/ with POSIX permission attributes that corrupt
            // the v1 (JAR) APK signature. They're unused at runtime — excluding
            // them keeps the v1 signature valid so the APK installs everywhere
            // (including GrapheneOS).
            excludes += "META-INF/versions/**"
            excludes += "META-INF/services/**"
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Monotonic per-ABI versionCode offsets (Obtainium / F-Droid / Zapstore standard):
//   universal   = appVersionCode * 10 + 0  (e.g. 70 for versionCode=7)
//   armeabi-v7a = appVersionCode * 10 + 1  (e.g. 71)
//   arm64-v8a   = appVersionCode * 10 + 2  (e.g. 72)
//   x86         = appVersionCode * 10 + 3  (e.g. 73)
//   x86_64      = appVersionCode * 10 + 4  (e.g. 74)
// Every future versionCode (N+1)*10+0 strictly exceeds N*10+4, so switching
// between universal and ABI-specific APKs never hits an Android downgrade error.
androidComponents {
    if (enableAbiSplits) {
        val abiOffsets = mapOf(
            "armeabi-v7a" to 1,
            "arm64-v8a" to 2,
            "x86" to 3,
            "x86_64" to 4
        )
        onVariants { variant ->
            variant.outputs.forEach { output ->
                val abiFilter = output.filters.find {
                    it.filterType == FilterConfiguration.FilterType.ABI
                }?.identifier
                val offset = if (abiFilter == null) 0 else (abiOffsets[abiFilter] ?: 0)
                output.versionCode.set(appVersionCode * 10 + offset)
            }
        }
    }
}

// Reproducible archive metadata across builds.
tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

dependencies {
    implementation(project(":shared-core"))

    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    // Networking
    implementation(libs.okhttp)

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Crypto
    implementation(libs.bouncycastle.prov)

    // Images
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)

    // Logging
    implementation(libs.timber)

    // Media3 — image/video compression/transcoding (also strips embedded metadata)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.common)
    implementation(libs.media3.container)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    // Linked media downloader (yt-dlp + FFmpeg — 1,750+ sites, audio & video)
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)

    // Unit tests (JVM only — build-time, never shipped in the APK)
    testImplementation("junit:junit:4.13.2")
    // Unit-test HTTP against a real socket: verifies the exact bytes/headers
    // an upload sends, which is where the Blossom breakage lived.
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
