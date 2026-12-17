# Developing PureTV

Everything that used to crowd the README. If you only want to run the app, the
three Gradle commands there are enough.

## Layout

Kotlin Multiplatform:

- `core` holds the Twitch API client, sign-in, the ad-block engine, chat and the
  data models. No UI, no platform types.
- `app-windows` is Compose Multiplatform with VLC (mpv is an opt-in backend).
- `app-android` is Jetpack Compose with ExoPlayer (Media3).
- `app-tv` shares `core` only. It has its own 10-foot Leanback and D-pad UI, and
  duplicates the player wiring because ExoPlayer cannot live in `core`.

## Translations

Every user-facing string lives in one shared catalogue in `core`
(`core/i18n/Str.kt` for the keys and English, `core/i18n/lang/` for the other
languages); the apps call `tr(Str.Key)` instead of writing English. A new string
needs a key in `Str.kt` and a line in each language file, or `CatalogueTest`
fails. Terms, tone and what to leave untranslated are in
[TRANSLATION-GLOSSARY.md](TRANSLATION-GLOSSARY.md).

## Running

```bash
./gradlew :app-windows:run           # needs JDK 17 and VLC installed
./gradlew :app-android:assembleDebug # needs the Android SDK
./gradlew :app-tv:assembleDebug
```

Point `local.properties` at your SDK with `sdk.dir=...`.

Sign-in needs a Twitch client secret. Copy `secrets.properties.example` to
`secrets.properties` (gitignored) and fill in your own. A debug build without it
still compiles, but release builds of the phone and TV apps refuse to package
without it: an APK carrying the placeholder signs every user out each time their
~4 hour access token expires, which is what shipped in Android and TV 1.5.0
(#47). Desktop CI reads the same secret from the `TWITCH_CLIENT_SECRET` repo
secret. If you ever press **New Secret** in the Twitch console, the old one stops
working at once for every shipped build: update `secrets.properties` and the repo
secret together, then release desktop, phone and TV.

A signed release TV APK needs a keystore. Create one and put `storeFile`,
`storePassword`, `keyAlias` and `keyPassword` in a gitignored
`keystore.properties` at the repo root. Without it the release build is
left unsigned.

## Packaging Windows

```bash
./gradlew :app-windows:bundleVlc :app-windows:packageReleaseMsi
```

This bundles VLC, so the installed app needs nothing extra.

## Packaging macOS and Linux

Each OS packages on itself (jpackage cannot cross-build). CI does both on native
runners in `.github/workflows/desktop-platforms.yml`; by hand:

```bash
# macOS (Apple Silicon), with VLC.app installed (brew install --cask vlc)
./gradlew :app-windows:bundleVlc
./gradlew :app-windows:createReleaseDistributable
codesign --force --deep --sign - "app-windows/build/compose/binaries/main-release/app/PureTV for Twitch.app"
# then hdiutil create, as the workflow does

# Linux (build on Ubuntu 22.04 or Debian 12; needs fakeroot and dpkg-dev)
./gradlew :app-windows:packageReleaseDeb
app-windows/packaging/linux/finish-deb.sh app-windows/build/compose/binaries/main-release/deb/*.deb puretv.deb
```

- macOS bundles VLC from VLC.app; mpv is not offered there. Video is drawn through
  libVLC's frame callbacks (`VideoCanvas`), since a Java window has no native view
  for VLC. `-Dpuretv.video.callback=true` forces that path on Windows or Linux.
- The `.dmg` is ad-hoc signed, not notarized: there is no Apple Developer ID. Users
  allow it once under System Settings, Privacy & Security.
- Linux uses the distro's libVLC; `finish-deb.sh` adds it as a dependency and makes
  the package installable on Ubuntu 22.04 through 24.04 and Debian 12.
- Data lives in `~/Library/Application Support/PureTwitch` (macOS) and
  `$XDG_CONFIG_HOME/PureTwitch` (Linux); caches in `~/Library/Caches/PureTwitch` and
  `$XDG_CACHE_HOME/PureTwitch`. Windows is unchanged (`%APPDATA%\PureTwitch`).
- `app-windows/packaging/smoke/launch-smoke.sh` launches an installed build on a
  live channel and checks that video plays.

## Cutting a release

### Desktop (Windows, macOS, Linux)

Bump `appVersion` in `app-windows/build.gradle.kts`, commit, then:

```bash
git tag v1.0.1
git push origin v1.0.1
```

CI builds the Windows installer, the macOS `.dmg` and the Linux `.deb`, each on its
own runner, and opens one draft release with all three plus `SHA256SUMS.txt`. The
draft waits for every OS, and the tag must equal `appVersion`. Publish it and the
in-app updater offers it on everyone's next launch (on macOS and Linux the update
opens the release page; only Windows installs in place).

### Android and TV

There is no CI workflow watching `android-v*` or `tv-v*`. Cut these by hand.

1. Bump `versionCode` and `versionName` in `app-android/build.gradle.kts` or
   `app-tv/build.gradle.kts`, and the matching `versionCode`, `versionName` and
   `notes` in `docs/android-version.json` or `docs/tv-version.json`.

2. Build the signed release APK. Both are signed by the build now, so neither
   needs a manual signing pass.

   Both `./gradlew :app-tv:assembleRelease` and
   `./gradlew :app-android:assembleRelease` are wired to `keystore.properties`
   at the repo root (gitignored). One PKCS12 keystore holds both keys: the
   phone's under `phoneKeyAlias`, the TV's under `keyAlias`.

   Phone releases up to 1.4.0 were signed with this machine's
   `~/.android/debug.keystore` instead. In November 2026 the PC holding that key
   and the TV key was reset with no backup and both were lost. Signing-key
   rotation needs the old private key, so continuity was impossible: 1.5.0 is
   signed with new keys, and everyone running an older build has to uninstall
   and reinstall once. The phone moved off the debug keystore in the same
   release, because a debug key is silently regenerated by any SDK or machine
   reinstall, which is how it was lost in the first place.

   Both release builds refuse to package with any other key. They compare the
   signing certificate's SHA-256 with the published one (phone `0da9841a...`,
   TV `d1bf7c19...`, pinned in each app's `build.gradle.kts`), and both fail
   outright without `keystore.properties` instead of producing an unsigned APK.
   If the check fails, restore the backed-up keystore; do not edit the pinned
   value.

   **Back up the keystore, `keystore.properties` and `secrets.properties`
   somewhere other than this machine, today.** These keys have already been lost once. Without them no
   future update can install over anyone's existing copy, and the only way out
   is another forced reinstall for every user.

3. **Check the signing key anyway**, because getting it wrong is unrecoverable
   for anyone already running the app:

   ```bash
   apksigner verify --print-certs new.apk
   ```

   must match the same command run against the currently published APK.
   Both are `CN=PureTV for Twitch` from 1.5.0 on; phone builds up to 1.4.0
   were `CN=Android Debug`.

4. Upload in this order. Create the versioned tag as a **pre-release**, then
   update the moving `android-latest` or `tv-latest` release: APK first, verify
   it downloads and its signature checks out, then the manifest JSON last.
   Uploading the manifest first would advertise a version nobody can download
   yet.

   ```bash
   gh release create android-v1.0.2 --prerelease ...
   gh release upload android-latest new.apk --clobber
   # verify, then:
   gh release upload android-latest docs/android-version.json --clobber
   ```

## Release channels, and why pre-release matters

Windows (`v*`), Android (`android-v*` plus the moving `android-latest`) and TV
(`tv-v*` plus `tv-latest`) all publish from this one repo, so they share
GitHub's single "Latest" pointer.

The Windows download button and the Windows in-app updater both resolve
`/releases/latest`, which GitHub points at the newest release that is not a
draft or a pre-release. So an Android or TV release that is not marked
pre-release steals "Latest" from Windows. Those releases carry only an APK, so
the Windows button would land people on an APK and the desktop updater would
find no installer and silently offer nothing.

**Rule: every Android and TV release must be created as a pre-release.**

```bash
gh release create <tag> --prerelease ...
gh release edit <tag> --prerelease     # to fix one after the fact
```

Only Windows `v*` releases stay non-pre-release. This is safe because the
Android and TV download links use pinned tag URLs, and each in-app updater
reads its own pinned `*-latest/*-version.json` manifest. None of them depend on
the "Latest" pointer. The desktop updater also skips any release without a
Windows installer as a backstop, but keep the flag right so the download button
stays correct.
