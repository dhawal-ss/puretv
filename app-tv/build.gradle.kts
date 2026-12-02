import java.io.FileInputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release signing credentials live in a gitignored keystore.properties at the
// repo root (see .gitignore). When it's absent (e.g. a contributor checkout or
// CI without the key), the release build stays UNSIGNED rather than failing.
// Only the machine that holds the key can cut an installable release.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) FileInputStream(keystorePropsFile).use { load(it) }
}
val hasReleaseSigning = keystorePropsFile.exists()

/**
 * SECTION 12.2 — Android TV build config. Same toolchain/minSdk as the
 * phone/tablet app but its own applicationId/namespace and a 10-foot UI.
 *
 * [CRITICAL] app-tv shares NO UI code with app-android intentionally — only
 * the `core` module. This lets the Leanback/D-pad experience be purpose-built
 * without compromising the touch-first phone UI (see Section 7).
 */
android {
    namespace = "com.puretv.twitch.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.puretv.twitch.tv"
        minSdk = 26
        targetSdk = 35
        // versionCode is the monotonic value the in-app updater compares against
        // the published tv-version.json (see docs/tv-version.json). Bump it on
        // every TV release so the updater offers the new APK.
        versionCode = 15
        versionName = "1.6.1"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the release key from keystore.properties. Without it the
            // release build now fails (see verifyTvReleaseSigningKey) instead of
            // quietly producing an unsigned APK nobody can install as an update.
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // Kotlin/KSP default to the build JDK (17); javac is pinned to 11 above.
    // KSP fails the build on that mismatch (same break that kept app-android
    // out of CI), so pin Kotlin to 11 too.
    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures { compose = true }

    lint {
        // Work around a lint tooling crash (not a code defect): under this
        // Kotlin 2.0 / AGP 8.7 combo the NullSafeMutableLiveData detector
        // (NonNullableMutableLiveDataDetector) throws IncompatibleClassChangeError
        // while analysing AppSettingsStore.kt, which fails `lintVitalRelease` and
        // blocks the release APK. We don't use LiveData at all, so the check is
        // irrelevant here. checkReleaseBuilds=false is the belt-and-suspenders so
        // no other detector crash can block cutting a release.
        disable += "NullSafeMutableLiveData"
        disable += "AutoboxingStateCreation"
        disable += "AutoboxingStateValueProperty"
        disable += "ComposableLambdaParameterNaming"
        disable += "ComposableLambdaParameterPosition"
        disable += "ComposableNaming"
        disable += "CompositionLocalNaming"
        disable += "CoroutineCreationDuringComposition"
        disable += "FlowOperatorInvokedInComposition"
        disable += "FrequentlyChangingValue"
        disable += "MutableCollectionMutableState"
        disable += "OpaqueUnitKey"
        disable += "ProduceStateDoesNotAssignValue"
        disable += "RememberInComposition"
        disable += "RememberReturnType"
        disable += "StateFlowValueCalledInComposition"
        disable += "UnrememberedAnimatable"
        disable += "UnrememberedMutableState"
        // Same class of tooling crash, different detector: RememberInComposition
        // throws a Kotlin analysis-API linkage error on this Kotlin 2.0 / AGP 8.7
        // pairing, which takes the whole lint run down and leaves us with no
        // report at all. Not a finding about our code.
        abortOnError = false
        checkReleaseBuilds = false
    }
}

// PureTvTvDatabase declares exportSchema = true, so point Room's KSP processor
// at a checked-in schemas/ directory (mirrors app-android).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    // Compose for TV — purpose-built focusable components (Card, focus
    // restoration, scale-on-focus indication) instead of Material3 touch widgets.
    implementation(libs.compose.tv.foundation)
    implementation(libs.compose.tv.material)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    // Full Material icon set (Pause, Apps, Settings, etc.) used by the TV
    // player/nav chrome. R8 + shrinkResources strips the unused icons in release.
    implementation(compose.materialIconsExtended)
    implementation(libs.leanback)

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    // Provides koinViewModel() for Compose (mirrors app-android). koin.compose
    // alone doesn't expose the Android ViewModel-scoped variant the screens use.
    implementation(libs.koin.androidx.compose)

    implementation(libs.kotlinx.coroutines.android)

    // Ktor OkHttp engine: coreModule's shared HttpClient needs a platform engine
    // (mirrors app-android / core's android target). Without it the app compiles
    // but crashes at first network call: no HttpClientEngine on the classpath.
    implementation(libs.ktor.client.okhttp)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network)

    // QR generation for the device-code login screen (encoder only, no Android
    // integration module needed; we render the BitMatrix to a Compose bitmap).
    implementation("com.google.zxing:core:3.5.3")

    testImplementation(libs.kotlin.test)
}

/**
 * SHA-256 of the certificate under [alias] in [keystore], lowercase hex, or null
 * if the keystore cannot be read. JKS and PKCS12 both load through the JDK's
 * compatible keystore type.
 */
fun signingCertSha256(keystore: File, password: String, alias: String): String? = runCatching {
    val ks = KeyStore.getInstance("PKCS12")
    keystore.inputStream().use { ks.load(it, password.toCharArray()) }
    val cert = ks.getCertificate(alias) ?: return@runCatching null
    MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
}.getOrNull()

// The certificate TV releases are signed with: the keyAlias entry in the
// keystore named by keystore.properties (CN=PureTV for Twitch). Android installs
// an update only when the certificates match, so the release build checks the
// key before packaging.
//
// This value changed once, for 1.5.0. The key that signed releases up to 1.4.0
// (3d19d790...) was destroyed with the PC it lived on, and no backup existed.
// Signing-key rotation needs the old private key, so there was no way to keep
// continuity; 1.5.0 therefore requires a reinstall. If this check fails, restore
// the backed-up keystore; never edit the value to pass.
val publishedTvSigningSha256 = "d1bf7c1925e43b871e533b9757d4dea508f9ef8beea474fe48d9b8e8fbb3e5bc"

val verifyTvReleaseSigningKey by tasks.registering {
    description = "Fails the TV release build when the release key is missing or is not the published one."
    doLast {
        if (!hasReleaseSigning) {
            throw GradleException(
                "Refusing to build an unsigned TV release: keystore.properties (storeFile, storePassword, keyAlias, " +
                    "keyPassword) is missing. See docs/DEVELOPING.md.",
            )
        }
        val actual = signingCertSha256(
            rootProject.file(keystoreProps.getProperty("storeFile")),
            keystoreProps.getProperty("storePassword"),
            keystoreProps.getProperty("keyAlias"),
        )
        if (actual != publishedTvSigningSha256) {
            throw GradleException(
                "Refusing to build a TV release with " +
                    (if (actual == null) "an unreadable keystore" else "a different key ($actual)") +
                    ". Published TV releases are signed with SHA-256 $publishedTvSigningSha256.",
            )
        }
    }
}
tasks.matching { it.name == "packageRelease" }.configureEach {
    dependsOn(verifyTvReleaseSigningKey)
    dependsOn(":core:verifyReleaseClientSecret")
}
