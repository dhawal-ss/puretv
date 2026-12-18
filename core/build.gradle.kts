import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

// ── Twitch client secret (kept OUT of version control) ───────────────────────
// The secret is injected at build time from the `TWITCH_CLIENT_SECRET` env var
// (used by CI) or a gitignored `secrets.properties` (used locally), and falls
// back to a placeholder so a fresh clone still builds. The generated file lives
// under build/ (gitignored) and is never committed — so the public repo never
// carries the real secret.
val placeholderClientSecret = "PASTE_YOUR_CLIENT_SECRET_HERE"
val secretsFile: File = rootProject.layout.projectDirectory.file("secrets.properties").asFile
fun resolveSecret(): String {
    val fromEnv = System.getenv("TWITCH_CLIENT_SECRET")?.takeIf { it.isNotBlank() }
    val fromProps = secretsFile.takeIf { it.exists() }?.let { file ->
        Properties().apply { file.inputStream().use { load(it) } }
            .getProperty("twitch.client.secret")?.trim()?.takeIf { it.isNotBlank() }
    }
    return fromEnv ?: fromProps ?: placeholderClientSecret
}

val generateTwitchSecrets by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/twitchsecrets/kotlin")
    outputs.dir(outDir)
    // A digest, never the secret itself, so Gradle's task history holds nothing
    // sensitive. Without an input the task stayed up to date after the secret
    // changed (or first appeared), quietly keeping the placeholder in the build.
    inputs.property(
        "secretDigest",
        provider {
            MessageDigest.getInstance("SHA-256")
                .digest(resolveSecret().toByteArray()).joinToString("") { "%02x".format(it) }
        },
    )
    doLast {
        val secret = resolveSecret()
        val pkgDir = outDir.get().dir("com/puretv/twitch/core/api").asFile
        pkgDir.mkdirs()
        File(pkgDir, "TwitchSecrets.kt").writeText(
            """
            |package com.puretv.twitch.core.api
            |
            |/** Generated — value injected from env TWITCH_CLIENT_SECRET or secrets.properties (both gitignored). */
            |internal object TwitchSecrets {
            |    const val CLIENT_SECRET = "$secret"
            |}
            |
            """.trimMargin(),
        )
    }
}


// Release APKs must carry the real secret. Twitch refuses to refresh a sign-in
// without it, so a build with the placeholder signs everyone out every ~4 hours
// (issue #25 on desktop, then #47 on phone and TV: the 1.5.0 APKs were built on a
// freshly wiped machine with no secrets.properties and nothing stopped them).
// The phone and TV release packaging tasks depend on this, the same way the
// desktop CI job refuses to build without TWITCH_CLIENT_SECRET.
val verifyReleaseClientSecret by tasks.registering {
    description = "Fails a release build that would ship the placeholder Twitch client secret."
    doLast {
        if (resolveSecret() == placeholderClientSecret) {
            throw GradleException(
                "Refusing to build a release without the Twitch client secret. Put " +
                    "twitch.client.secret=... in secrets.properties at the repo root (or set " +
                    "TWITCH_CLIENT_SECRET). Without it every user is signed out each time their " +
                    "~4h access token expires. See docs/DEVELOPING.md.",
            )
        }
    }
}

kotlin {
    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    jvm("desktop")

    sourceSets {
        commonMain {
            kotlin.srcDir(generateTwitchSecrets)
            dependencies {
                implementation(libs.kotlin.stdlib)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)

                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.websockets)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.json)
                implementation(libs.ktor.client.logging)

                implementation(libs.koin.core)
            }
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.android)
        }
        val desktopMain by getting {
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

android {
    namespace = "com.puretv.twitch.core"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// The ad-block replay benchmark (ReplayBenchmarkTest) reads these from the test
// JVM: a label for its JSON report, and an optional folder of real captures.
tasks.withType<Test>().configureEach {
    for (key in listOf(
        "puretv.replayLabel", "puretv.replayDir", "puretv.replayTrace", "puretv.replayGate",
        // The live soak (LiveSoakTest): off unless puretv.soak is set.
        "puretv.soak", "puretv.soakMinutes", "puretv.soakChannels", "puretv.soakEntries", "puretv.soakOut", "puretv.soakStress", "puretv.soakSessionMinutes", "puretv.soakConfigs", "puretv.soakChannelList",
    )) {
        providers.systemProperty(key).orNull?.let { systemProperty(key, it) }
    }
}
