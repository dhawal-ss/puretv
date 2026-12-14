# Baseline profiles for the phone and TV apps

PureTV's APKs are sideloaded, so Play's cloud profiles never reach them. After
every install or update, app code (Compose screens, chat, the Ktor and
serialization paths) runs interpreted or JIT-compiled until ART gets around to
compiling it in the background. A baseline profile shipped inside the APK lets
ART compile those paths at install time. The usual gain is 20 to 40% faster
cold start and less jank on the first scrolls and the first stream open.

Generating a profile needs a device or emulator (API 28 or newer, rooted or a
userdebug image is not needed for API 33+). That is why no module has been
added yet: it cannot be checked without one. These are the steps.

## 1. Versions

In `gradle/libs.versions.toml`:

```toml
[versions]
baselineprofile = "1.3.3"      # works with AGP 8.7
benchmark = "1.3.3"
uiautomator = "2.3.0"
profileinstaller = "1.4.1"

[libraries]
androidx-profileinstaller = { module = "androidx.profileinstaller:profileinstaller", version.ref = "profileinstaller" }
androidx-benchmark-macro = { module = "androidx.benchmark:benchmark-macro-junit4", version.ref = "benchmark" }
androidx-uiautomator = { module = "androidx.test.uiautomator:uiautomator", version.ref = "uiautomator" }
androidx-test-junit = { module = "androidx.test.ext:junit", version = "1.2.1" }

[plugins]
android-test = { id = "com.android.test", version.ref = "agp" }
baselineprofile = { id = "androidx.baselineprofile", version.ref = "baselineprofile" }
```

Add both plugins to the root `build.gradle.kts` with `apply false`.

## 2. Generator modules

Add `include(":baselineprofile-phone", ":baselineprofile-tv")` to
`settings.gradle.kts`. Each module's `build.gradle.kts`:

```kotlin
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.puretv.twitch.baselineprofile.phone"   // .tv for the TV module
    compileSdk = 35
    defaultConfig {
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":app-android"                      // ":app-tv"
}

baselineProfile { useConnectedDevices = true }

dependencies {
    implementation(libs.androidx.benchmark.macro)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.test.junit)
}
```

## 3. The journeys

`src/main/kotlin/.../BaselineProfileGenerator.kt` in each module, using
`BaselineProfileRule.collect(packageName = "com.puretv.twitch.android")`
(`com.puretv.twitch.tv` on TV). Cover what a viewer does first:

1. Cold start to Home (`pressHome(); startActivityAndWait()`).
2. Scroll Home and Browse (`device.findObject(By.scrollable(true)).fling(Direction.DOWN)`).
3. Open the first stream card and stay 10 seconds so chat runs.
4. Back, then open Following.
5. TV only: drive it with `device.pressDPadDown()` / `pressDPadCenter()` instead of taps.

Sign-in is not needed: the signed-out Home and a top stream exercise the same
code. Keep the journeys free of anything that needs a real account.

## 4. Wire it into the apps

In `app-android/build.gradle.kts` and `app-tv/build.gradle.kts`:

```kotlin
plugins { alias(libs.plugins.baselineprofile) }

dependencies {
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile-phone"))      // ":baselineprofile-tv"
}
```

`profileinstaller` matters for sideloaded APKs: it writes the profile for ART
on first launch, since no store does it at install.

## 5. Generate and commit

```sh
./gradlew :app-android:generateReleaseBaselineProfile
./gradlew :app-tv:generateReleaseBaselineProfile
```

The profiles land in `app-*/src/release/generated/baselineProfiles/`. Commit
them; release builds then pick them up without a device. Regenerate after big
UI changes (once a release or two is enough).

## 6. Measure

Add a `StartupBenchmark` (`MacrobenchmarkRule`, `StartupMode.COLD`,
`CompilationMode.Partial()` against `CompilationMode.None()`) and a
`FrameTimingMetric` run over the Home scroll and a stream open to the same
modules, so later performance work can be measured rather than estimated.

## R8 keep rules

`app-*/proguard-rules.pro` keep media3, Koin, `androidx.tv`, `leanback`,
`core.model` and `core.api` whole, which stops R8 shrinking and inlining them.
Each library ships consumer rules, and kotlinx-serialization's rules cover the
models. Narrowing them is worth doing together with the profile work, but only
with a release build smoke-tested on a device (stream playback, chat, sign-in
and the update check), since a missing keep only fails at runtime.
