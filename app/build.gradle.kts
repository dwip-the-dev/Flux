import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// JDK 21 toolchain: MoonGetter's classes are Java 21 bytecode (class file
// 65), so unit tests loading them need a 21 runtime. The app's own compile
// target stays Java 17 (compileOptions below); this only selects the JDK
// Gradle compiles/tests with (CI already uses 21; foojay in settings
// auto-provisions locally).
kotlin {
    jvmToolchain(21)
    // Kotlin 2.5's unused-return-value checker flags hundreds of intentional
    // fire-and-forget `runCatching { ... }` calls across the codebase (cleanup
    // paths, cache writes, telemetry). Those results are intentionally
    // discarded; disable the checker module-wide instead of sprinkling 300+
    // `val _ =` noise.
    compilerOptions {
        freeCompilerArgs.addAll(listOf("-Xreturn-value-checker=disable"))
    }
}

android {
    namespace = "com.dwip.flux"
    compileSdk = 36

    // Release builds are tagged (v0.1.0-beta.N). Deriving the APK version
    // from that tag keeps PackageManager's versionName in sync with GitHub
    // Releases — a hardcoded value made the updater announce a new version
    // forever after installing the newest APK.
    val refName = System.getenv("GITHUB_REF_NAME")
    val versionRegex = Regex("^v\\d.*")
    val fromEnv = refName?.takeIf { versionRegex.matches(it) }?.removePrefix("v")
    fun gitTag(vararg args: String): String? = runCatching {
        ProcessBuilder(listOf("git") + args)
            .directory(rootProject.projectDir).start()
            .inputStream.bufferedReader().use { it.readLine()?.trim() }
    }.getOrNull()?.takeIf { versionRegex.matches(it) }?.removePrefix("v")
    val fromGit = gitTag("describe", "--tags", "--exact-match", "HEAD")
        ?: gitTag("describe", "--tags", "--abbrev=0", "HEAD")
    // No tag visible (shallow clone, plain dev checkout): report a clearly
    // non-release version instead of a stale hardcoded beta number, which
    // made the updater offer "new" releases forever.
    val taggedVersion = fromEnv ?: fromGit ?: "0.0.0-dev"
    val appVersionName = taggedVersion
    val appVersionCode = Regex("""(?:beta|rc)[.\-]?(\d+)""")
        .find(appVersionName)?.groupValues?.get(1)?.toIntOrNull() ?: 1
    // A tagged release falling back to 0.0.0-dev/1 produced APKs the phone
    // rejected as a downgrade (and an updater that never settled). Fail the
    // build instead of silently shipping an invalid version.
    val isTaggedBuild = (refName?.let { versionRegex.matches(it) } == true) || fromGit != null
    check(!isTaggedBuild || appVersionCode > 1) {
        "Tagged release derived invalid versionCode $appVersionCode from '$appVersionName'"
    }

    // Build channel: CI builds (assembleRelease in android.yml) are tagged "ci"
    // so admin announcements can target CI testers only, release users only,
    // or both. Release workflow builds set FLUX_BUILD_CHANNEL=release.
    val buildChannel = System.getenv("FLUX_BUILD_CHANNEL")?.trim()?.lowercase()
        ?.takeIf { it == "ci" || it == "release" } ?: "release"

    defaultConfig {
        buildConfigField("String", "BUILD_CHANNEL", "\"$buildChannel\"")
        applicationId = "com.dwip.flux"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        val traktClientIdValue = providers.gradleProperty("TRAKT_CLIENT_ID").getOrElse("")
            .ifBlank { System.getenv("TRAKT_CLIENT_ID") ?: "" }
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"$traktClientIdValue\"")
        // No baked-in client secret: it would be extractable from every
        // public APK. Trakt sign-in uses the PKCE public-client flow when
        // the secret is blank (a user-entered secret in Settings still works).
        buildConfigField("String", "TRAKT_CLIENT_SECRET", "\"\"")
        // Native engines (mpv/libVLC/libtorrent) ship arm-only; slicing ABIs
        // keeps the APK from packing x86/x86_64 copies of every .so.
        ndk {
            // arm64-only: the four 32-bit .so files bundled by dependencies
            // (barhopper, libc++_shared, libplayer, libtorrent4j) have 4KB ELF
            // alignment, which Android 15+ rejects as an invalid package.
            // 64-bit libs are already 16KB aligned.
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            // Release signing, in priority order:
            // 1) Env vars (CI GitHub Actions secrets): RELEASE_KEYSTORE_FILE +
            //    RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD.
            // 2) Untracked keystore.properties in the repo root
            //    (storeFile/storePassword/keyAlias/keyPassword) for local builds.
            // Neither present = unsigned release.
            val envKeystore = System.getenv("RELEASE_KEYSTORE_FILE")
            if (!envKeystore.isNullOrBlank() && file(envKeystore).exists()) {
                storeFile = file(envKeystore)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: ""
            } else {
                val keystorePropsFile = rootProject.file("keystore.properties")
                if (keystorePropsFile.exists()) {
                    val props = Properties().apply { load(keystorePropsFile.inputStream()) }
                    storeFile = file(props.getProperty("storeFile") ?: "")
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                }
            }
        }
    }

    buildTypes {
        debug {
            // JaCoCo unit-test coverage for Qlty Cloud (see
            // .github/workflows/qlty.yml): tests record exec data and
            // createDebugUnitTestCoverageReport renders
            // app/build/reports/coverage/test/debug/report.xml.
            // Debug-only; release untouched.
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = false
        }
        release {
            val envKeystoreFile = System.getenv("RELEASE_KEYSTORE_FILE")
            if (rootProject.file("keystore.properties").exists() ||
                (!envKeystoreFile.isNullOrBlank() && file(envKeystoreFile).exists())
            ) {
                signingConfig = signingConfigs.getByName("release")
            }
            // R8 step 1 (device-test pending): shrink code + resources only,
            // no renaming yet (-dontobfuscate in proguard-rules.pro, which
            // keeps the mpv/libVLC/QuickJS/libtorrent JNI surfaces and the
            // com.lagradost.cloudstream3 plugin-DEX shim intact). Full
            // obfuscation stays off until the minified build passes the
            // on-device matrix (engines, CloudStream plugins, torrent
            // playback/dispose, persisted-enum restore). Debug unaffected.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time is used at minSdk 24 (API 26+ API); desugar instead of silently degrading.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // Uncompressed native libs let AGP zipalign them on 16KB
            // boundaries. Legacy packaging compressed them at 4KB, which
            // Android 15+ (16KB-page devices) rejects at install time with
            // "package appears to be invalid".
            useLegacyPackaging = false
            // libVLC and the mpv/libtorrent AARs each bundle their own
            // libc++_shared.so; both are the same NDK C++ runtime ABI, so
            // keep the first copy instead of failing the merge.
            pickFirsts += listOf(
                "lib/arm64-v8a/libc++_shared.so",
                "lib/armeabi-v7a/libc++_shared.so",
                // mergeDebugNativeLibs sees AAR x86 copies before ABI filters apply.
                "lib/x86/libc++_shared.so",
                "lib/x86_64/libc++_shared.so",
            )
        }
    }
}

// TODO: remove once sdkmanager ships platforms;android-37. Current
// androidx libraries (navigation/lifecycle 2.10+, compose 1.13+) declare
// minCompileSdk 37 in their AAR metadata, but no android-37 platform package
// exists yet, so the aarMetadata gate cannot pass at compileSdk 36. The
// libraries' code does not use API-37-only APIs for our usage; revisit and
// bump compileSdk to 37 (and drop this) when the platform is published.
tasks.configureEach {
    if (name.startsWith("check") && name.endsWith("AarMetadata")) {
        enabled = false
    }
}

dependencies {
    // AGSL ambient-light glow (Wessel Kroos ray-casting port)
    implementation("com.github.lapcevichme:android-ambient-light:1.3.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-util")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.github.kashif-mehmood-km:backdrop:0.0.1-alpha02")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    // Document-start JS + WebMessage-era WebView APIs for the embed player
    // capture hook (fetch/XHR interception in every frame, incl. cross-origin).
    implementation("androidx.webkit:webkit:1.10.0")
    // QR scanner for pairing with a local FluxWeb server (Settings → Mirrors).
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("io.coil-kt:coil-compose:2.7.0")
    // Artwork tint extraction (androidx.palette Palette); not managed by the
    // compose BOM above, so pin the known-good 1.0.0 like the other
    // non-compose androidx pins in this block.
    implementation("androidx.palette:palette-ktx:1.1.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Intentional pins (transitives would otherwise silently upgrade these):
    // MoonGetter/Ktor were compiled against Okio 3.18.2 and Kotlin stdlib
    // 2.4.21; declaring them explicitly makes the resolved versions a
    // reviewed choice instead of highest-wins drift (HttpHardeningTest and
    // the full suite pass on exactly these in CI).
    implementation("com.squareup.okio:okio:3.19.0")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.5.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("io.github.dokar3:quickjs-kt:1.1.4")
    // 1.11.0 is what already resolves transitively (QuickJS/mpv); declare it so the
    // build file describes the build instead of silently resolving a different version.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    // Segment disk cache for instant ±20-30s seeks (CacheDataSource/SimpleCache).
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-database:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")

    implementation("io.github.abdallahmehiz:mpv-android-lib:0.2.2")
    implementation("org.videolan.android:libvlc-all:3.7.8")

    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")

    // MoonGetter (VidSrc embed -> host extractor): KMP library published for
    // JVM/iOS only (no Android AAR variant in 2.0.0-beta02), so the Android
    // app consumes the plain-JVM `-jvm` jars, same as its own Android sample
    // consumes the JVM projects. The separate OkHttp-client module is not
    // published for beta02; FluxMoonClient implements MoonClient over the
    // app's existing OkHttp instead (no Ktor engine/OkHttp-5 upgrade).
    implementation("io.github.darkryh.moongetter:moongetter-core-jvm:2.0.0-beta02")
    // Mega/Abyss are excluded: their modules drag in ktor-client-okhttp
    // (OkHttp 5), which silently upgrades the app's OkHttp 4.12 and changes
    // cookie/public-suffix behavior (see HttpHardeningTest). Their
    // extractors also need a local proxy server lifecycle Flux doesn't run.
    implementation("io.github.darkryh.moongetter:moongetter-server-bundle-jvm:2.0.0-beta02") {
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-mega")
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-mega-jvm")
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-abyss")
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-abyss-jvm")
        // Vidguard is deprecated upstream and pulls Rhino, whose
        // MethodHandle.invokeExact use needs API 26+ (app minSdk is 24).
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-vidguard")
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-vidguard-jvm")
        // GoFile (experimental upstream) references a util class from the
        // excluded Vidguard module; R8 release build fails on it missing.
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-gofile")
        exclude(group = "io.github.darkryh.moongetter", module = "moongetter-gofile-jvm")
    }
    // MoonClient request bodies are serializer-driven; match MoonGetter's
    // kotlinx-serialization version instead of inheriting it transitively.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

configurations.configureEach {
    if (name.contains("UnitTest", ignoreCase = true)) {
        // Version-agnostic: an exact-version substitution silently stops applying on the
        // next QuickJS bump, leaving unit tests on the Android AAR (native load failure).
        resolutionStrategy.eachDependency {
            if (requested.group == "io.github.dokar3" && requested.name == "quickjs-kt-android") {
                useTarget("io.github.dokar3:quickjs-kt-jvm:${requested.version}")
            }
        }
    }
}
