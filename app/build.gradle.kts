plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // The plug-in manifest/ registry uses kotlinx.serialization (the dependency is already in libs, core is also used)
    alias(libs.plugins.kotlin.serialization)
}

// Build number on about page: short hash of the current commit; without git (such as compiling from a source package) write dev
val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

// Release signature: CI Inject the warehouse secret into these four environment variables before building (see .github/workflows/ci.yml).
// The release signature configuration is created only when all four are present; when they are not present locally, the behavior is the same as before (release remains unsigned).
val releaseSigningValues = listOf(
    "HMX_RELEASE_KEYSTORE",
    "HMX_RELEASE_KEYSTORE_PASSWORD",
    "HMX_RELEASE_KEY_ALIAS",
    "HMX_RELEASE_KEY_PASSWORD",
).map { System.getenv(it) }
val hasReleaseSigning = releaseSigningValues.all { !it.isNullOrBlank() }

android {
    namespace = "com.hmx.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hmx.assistant"
        minSdk = 29
        targetSdk = 35
        versionCode = 53
        versionName = "0.1.52"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // The Beta mark after the version number of the About page; it will be changed to false when the official version is published.
        buildConfigField("boolean", "BETA", "true")
        buildConfigField("boolean", "ADB_LOGS", "false")
    }

    // The sandbox program only has the arm64 version (jniLibs/arm64-v8a); APK is not limited to ABI. Other devices will be installed as usual and "This device does not support sandboxing" will be displayed.
    // The sandbox program must be executed directly from nativeLibraryDir, and the disk must be retrieved during installation.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Offline recognition (sherpa-onnx AAR) only uses arm64-v8a; libraries for other architectures in AAR are not entered into APK, and other devices display "This device does not support offline recognition".
            // Exclude by file name prefix (sherpa/onnxruntime libraries added in future versions will also be excluded); do not exclude the entire directory, ML Kit and other libraries and other structures will be included as usual.
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi -> listOf("lib/$abi/libsherpa-onnx*.so", "lib/$abi/libonnxruntime*.so") }
        }
    }

    // The distribution packages (perf, release) are released according to the architecture: in addition to the full architecture package, there is also a small package with only the arm64-v8a native library.
    // The codes, resources, version numbers, and signatures of the two packages are the same, except for other architectures under lib/; each is a complete APK, not a split package installed together.
    // Product: app-universal-<Type>.apk, app-arm64-v8a-<Type>.apk. Splitting takes effect on all build types,
    // Therefore, it is only opened when the perf/release package is produced in this build. When the debug package is built separately, the product is still app-debug.apk.
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    // The built-in running environment (assets/runtime/rootfs.tar.xz, tools/sandbox/build-runtime.py generated) is already xz, no need to press it again
    androidResources { noCompress += "xz" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The evaluation task set (warehouse root directory eval/tasks) is entered into the test package assets, and the real machine evaluation runner reads the questions from there.
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("eval/tasks"))

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseSigningValues[0]!!)
                storePassword = releaseSigningValues[1]
                keyAlias = releaseSigningValues[2]
                keyPassword = releaseSigningValues[3]
            }
        }
    }

    buildTypes {
        // release is only signed if CI has the signature environment variable injected; otherwise it produces unsigned APK as before.
        getByName("release") {
            signingConfig = signingConfigs.findByName("release")
        }
        // Install side by side during real machine acceptance, retaining the release version and user data; the default build identification remains unchanged.
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "MAX Dev")
        }
        // The package used to check the fluency: it is not debuggable like the release version (the debugging package is not pre-compiled, the interface is several times slower, and the feel does not count),
        // With native debugging signatures, the debugging package can be directly overwritten and the data retained; it can be sampled by performance tools. ./gradlew :app:assemblePerf
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // To compare the sliding feel of the real machine, the optimization package is also used, and the .dev test version is still covered and its data is retained.
            if (providers.gradleProperty("devInstall").isPresent) {
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "MAX Dev")
            }
        }
        // Local log checking package: side-by-side installation, allows adb run-as, logging verbose Trace on first launch.
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "MAX Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.protobuf.lite)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.xz)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    // Both recognition models are installed with APK; first-time use does not depend on the Play service download.
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    // The QR code bound to WeChat is only encoded locally and does not call online image services.
    implementation(libs.zxing.core)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Offline speech recognition: sherpa-onnx 2.0.3 (static link onnxruntime), not on Maven, placed on app/libs, see app/libs/README.md for check value
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Sandbox path contract (core of testFixtures): AndroidSandbox runs the same set on both JVM and the real machine
    testImplementation(testFixtures(project(":core")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // The old pass-through version of Compose BOM called the removed InputManager.getInstance on Android 17.
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

// JVM The single test is only run on debug: The code of release/perf/logs is the same as debug. Compiling and running each one is just repetition (naked: app:test will not have enough memory)
androidComponents {
    beforeVariants { variant -> if (variant.buildType != "debug") variant.enableUnitTest = false }
}

// LicensesTest Read the licenses/THIRD_PARTY_NOTICES.md: of the warehouse and let it participate in the incremental judgment of the test
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
}
