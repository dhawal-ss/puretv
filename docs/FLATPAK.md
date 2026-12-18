# PureTV as a Flatpak

App id: `io.github.dhawal_ss.PureTV` (the form Flathub asks for when the project lives on
GitHub rather than on its own domain). Files are in `app-windows/packaging/flatpak/`.

## Status: written, not yet built

Nothing here has been run. It was written on a Windows machine with no Linux, no WSL and no
Docker. What was checked:

| Checked | How |
|---|---|
| The manifest and both workflow files are valid YAML | parsed with snakeyaml |
| The AppStream file is well-formed XML | parsed |
| The new Kotlin (`Sandbox`) compiles and its unit test passes | Gradle |
| The release tarballs and commits in the manifest are the real ones | VLC 3.0.21 and libdvbpsi 1.3.3 checksums read from videolan.org, ffmpeg `n4.4.5` commit read with `git ls-remote` |

What was **not** checked, and will be tested by the first run of the `Linux (Flatpak
bundle)` job in `desktop-platforms.yml`:

- that the ffmpeg and VLC modules compile against the Freedesktop 24.08 SDK. They are the most
  likely place to need a fix (a missing `-dev` library, a compiler warning that is an error,
  nasm not in the SDK);
- that the jpackage app image's Java runtime and Skia run on the Freedesktop runtime;
- that libVLC finds its plugins (`VLC_PLUGIN_PATH` is set in `puretv.sh`) and opens a video
  output into the AWT window under XWayland;
- that audio reaches PulseAudio or PipeWire through the sandbox;
- that a second launch hands over to the running copy (`puretv://` links) inside the sandbox.

The job installs the bundle and runs the same launch check as the `.deb` job (a live
channel under Xvfb, then 15 s later still running). The job is `continue-on-error`: a
failure shows red, but a release still goes out, and the bundle is only attached to the
draft when the job produced one.

## What is in it

- **Runtime:** `org.freedesktop.Platform` 24.08. Java comes from the jpackage app image
  (it bundles its own runtime), so the OpenJDK extension is not used. The cost is that the
  image is built outside the sandbox; the benefit is that it is the same runtime the `.deb`
  and the Windows installer ship.
- **libVLC:** built from source (VLC 3.0.21, libVLC only, plus libdvbpsi for MPEG-TS and
  ffmpeg 4.4.5 for decoding). There is no libVLC runtime or extension on Flathub, and the
  VLC app's own Flatpak is an app, not something another app can load from.
- **mpv:** not included. libmpv is an optional engine; it would be one more module. The
  Settings still lists the engine choice (it is only hidden on macOS), so this is the same situation as a `.deb` installed without the optional libmpv; how that looks was not checked.
- **Permissions** (`finish-args`): network, X11 and shared IPC, PulseAudio, DRI, and talk
  access to the notification and StatusNotifier names. No filesystem access. Browser links
  and file choosers go through the desktop portals.
  - PureTV draws through AWT, which is X11 only, so on Wayland it runs under XWayland. The
    Wayland socket is deliberately not requested.
  - Java's tray needs a StatusNotifier host. KDE has one; GNOME needs an extension, and
    without it there is no tray, the same as the `.deb`.
- **Proxy and links:** the local stream proxy on `127.0.0.1:7979` is loopback inside the
  sandbox and needs no permission of its own. `puretv://` links are handled by the desktop
  file (`MimeType=x-scheme-handler/puretv`, `Exec=puretv %u`).
- **Data:** under `~/.var/app/io.github.dhawal_ss.PureTV/config/PureTwitch` and `.../cache`.
  The single-instance lock and the activation folder live there too, so every copy started
  from the Flatpak shares them.
- **Switched off inside the sandbox** (`platform/Sandbox.kt`, set from `FLATPAK_ID`):
  - the in-app update check, because the software centre updates a Flatpak and the
    release's installers are not for it;
  - start at login, because an autostart file written inside the sandbox is never read.
    Settings says so. A Background portal request would fix it; not built.

## Building it yourself

On Ubuntu or Debian with `flatpak` and `flatpak-builder`:

```sh
flatpak remote-add --user --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
flatpak install --user flathub org.freedesktop.Platform//24.08 org.freedesktop.Sdk//24.08
./gradlew :app-windows:createReleaseDistributable
app-windows/packaging/flatpak/build.sh "app-windows/build/compose/binaries/main-release/app/PureTV for Twitch" PureTV.flatpak
flatpak install --user ./PureTV.flatpak
flatpak run io.github.dhawal_ss.PureTV
```

## Flathub: what submitting needs

The bundle above is built from a prebuilt app image. **Flathub will not take that.** Its
builds have no network and must build from source, so a submission needs the app compiled
inside the sandbox. The steps, none of which are done:

1. **Offline Gradle.** Generate the Gradle dependency sources with
   [flatpak-gradle-generator](https://github.com/flatpak/flatpak-builder-tools/tree/master/gradle)
   (it turns the resolved dependencies into `type: file` sources) and build with
   `gradle --offline`. The Compose Desktop plugin resolves a lot (Skiko natives, Kotlin
   toolchains, the Android-free `core` module), so expect several iterations. Kotlin
   Multiplatform and `settings.gradle.kts` include the Android and TV modules, and `core` has an Android target, so configuring the desktop build needs the Android SDK (a local build here needs `ANDROID_HOME`); the
   sandbox build needs the SDK as a source too, or a settings variant that leaves those modules out.
2. **A JDK.** Use the `org.freedesktop.Sdk.Extension.openjdk17` (or 21) extension to build,
   and `jpackage`/`jlink` from it to make the app image in the build, then install that.
3. **Secrets.** The real Twitch client secret is injected only for the release builds
   (`TWITCH_CLIENT_SECRET`). A Flathub build is public, so decide first what the Flatpak does
   about sign-in; the device-code flow needs the client id only, but the code that reads the
   secret has to be checked before a source build that does not have it.
4. **Source archive.** Point the `puretv` module at the tagged source tarball
   (`type: git`, tag and commit) instead of `puretv-app-image.tar.gz`.
5. **Metadata.** The AppStream file validates offline here; Flathub also runs
   `appstreamcli validate` with the network, which checks the screenshot URLs
   (`main` branch images on raw.githubusercontent.com) and wants a `<developer>` and release
   history entry per version.
6. **Open a PR** against `flathub/flathub` (branch `new-pr`) with the manifest, following
   <https://docs.flathub.org/docs/for-app-authors/submission>. Reviewers will ask about the
   `--talk-name` entries and the bundled libVLC.

Until then the `.flatpak` on the release page is the way to run it as a Flatpak.
