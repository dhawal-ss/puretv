<div align="center">

<img src="docs/images/banner.png" alt="PureTV" width="720">

**Live streams without the ads. On Windows, Mac, Linux, Android, and your TV.**

<br>

[![Windows](https://img.shields.io/badge/Windows-Download-0078D4?style=for-the-badge&logo=windows&logoColor=white)](https://github.com/dhawal-ss/puretv/releases/latest)
[![macOS](https://img.shields.io/badge/macOS-Download-000000?style=for-the-badge&logo=apple&logoColor=white)](https://github.com/dhawal-ss/puretv/releases/latest)
[![Linux](https://img.shields.io/badge/Linux-Download-FCC624?style=for-the-badge&logo=linux&logoColor=black)](https://github.com/dhawal-ss/puretv/releases/latest)
[![Android](https://img.shields.io/badge/Android-Download-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/dhawal-ss/puretv/releases/download/android-latest/PureTV-for-Twitch-Android.apk)
[![Android TV](https://img.shields.io/badge/Android_TV_&_Fire_TV-Download-6441A5?style=for-the-badge&logo=androidtv&logoColor=white)](https://github.com/dhawal-ss/puretv/releases/download/tv-latest/PureTV-FireTV-AndroidTV.apk)

<sub>Free, no ads, no tracking. If PureTV saves you from a few ad breaks, you can tip the developer.</sub><br>
[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/H2N72BO3IY)

<br>

<img src="docs/images/champions-player.png" alt="PureTV playing the Pokemon World Championships with ads blocked and chat open" width="900">

</div>

<br>

## What you get

|  | |
|---|---|
| **No ads** | Mid-rolls are stripped from the stream on your device. A small pill on the player tells you it is working. |
| **Five themes** | Violet Dusk, Ember, Teal Deep, Pure Black and Midnight Forest. Each one re-tones the whole app, not just an accent. |
| **Your follows, front and centre** | Live channels first, offline below, on every platform. |
| **Chat beside the stream** | With emotes, on desktop, phone and TV. |
| **NVIDIA RTX Video on Windows** | With an RTX card, Super Resolution sharpens streams shown bigger than they were sent, and RTX HDR turns them into HDR on a display with Windows HDR on. Both are switches in Settings and the player menu. |
| **Keeps you up to date** | It checks for new versions on launch. On Windows, phone and TV it installs in one tap; on Mac and Linux it takes you to the download. |
| **Nothing phones home** | Sign-in goes straight to Twitch. Your session stays encrypted on your device. |

<br>

<div align="center">

<img src="docs/images/browse.png" alt="Browsing categories" width="440">
&nbsp;
<img src="docs/images/settings.png" alt="Settings, with the five colour themes and the expressiveness dial" width="440">

<sub>Browse every category, and make it look how you want</sub>

<br><br>

<img src="docs/images/live-now.png" alt="The Live now grid" width="440">
&nbsp;
<img src="docs/images/channel.png" alt="A channel page with past broadcasts and stats" width="440">

<sub>Everything live right now, and a channel's past broadcasts</sub>

<br><br>

<img src="docs/images/pokemongo-player.png" alt="A stream playing with chat beside it" width="900">

<sub>Chat sits beside the stream, emotes and all</sub>

</div>

<br>

## Get it

<details>
<summary><b>Windows</b></summary>

<br>

1. [Download the installer](https://github.com/dhawal-ss/puretv/releases/latest) and open it.
2. If Windows shows a blue "Windows protected your PC" screen, click **More info**, then **Run anyway**. That only appears because the app is not code-signed yet.
3. Open PureTV and sign in.

Everything it needs, including the video engine, is in the installer.

</details>

<details>
<summary><b>macOS (Apple Silicon)</b></summary>

<br>

1. [Download the `.dmg`](https://github.com/dhawal-ss/puretv/releases/latest) (`PureTV-for-Twitch-<version>-macos-arm64.dmg`), open it and drag **PureTV for Twitch** into **Applications**.
2. The app is not notarized by Apple yet, so the first time you open it macOS refuses. Go to **System Settings, Privacy & Security**, scroll down and click **Open Anyway**.
3. Open PureTV and sign in.

VLC is inside the app. Intel Macs are not supported yet. New versions are announced in the app; installing one is the same drag into Applications.

</details>

<details>
<summary><b>Linux (Ubuntu, Debian, Mint, Pop!_OS)</b></summary>

<br>

Needs Ubuntu 22.04, Debian 12 or newer, on a 64-bit PC.

1. [Download the `.deb`](https://github.com/dhawal-ss/puretv/releases/latest) (`puretv-for-twitch_<version>_amd64.deb`).
2. Install it with `sudo apt install ./puretv-for-twitch_*_amd64.deb`. That also installs VLC, which PureTV plays through.
3. Open **PureTV for Twitch** from your applications menu and sign in.

Go-live alerts need a system tray. GNOME has none unless you add the AppIndicator extension; KDE, Cinnamon and Xfce have one. New versions are announced in the app.

</details>

<details>
<summary><b>Android</b></summary>

<br>

Sideloaded, not on the Play Store. Needs Android 8.0 or newer.

1. [Download the APK](https://github.com/dhawal-ss/puretv/releases/download/android-latest/PureTV-for-Twitch-Android.apk) on your phone and open it.
2. Android will ask to allow installs from your browser the first time. Turn it on, then tap **Install**.
3. Open PureTV, tap **Copy code**, then go to **twitch.tv/activate** and paste it.

You also get Picture-in-Picture and a fullscreen that can fill the whole display including the camera cutout (the aspect button in the controls switches fill and fit). Double-tap the video to go fullscreen and double-tap again to come back to the player with chat.

</details>

<details>
<summary><b>Android TV and Fire TV</b></summary>

<br>

A separate build with a 10-foot layout you drive entirely with the remote. It installs through the free **Downloader** app by AFTVnews.

1. Install **Downloader** on your TV, from the Amazon Appstore or Google Play, and open it.
2. First time only, your TV has to allow installs from Downloader. Fire TV prompts you. On Google TV it is under *Settings, Apps, Security & restrictions, Unknown sources*.
3. Rather than pecking out a long URL with the remote, get a short code: on your phone open **[aftv.news](https://aftv.news)**, paste the link below, and it gives you a 6 or 7 digit code. Type that into Downloader and press Go.

   ```
   https://github.com/dhawal-ss/puretv/releases/download/tv-latest/PureTV-FireTV-AndroidTV.apk
   ```

   The link is permanent, so one code keeps working for every future release.
4. Choose **Install**, then open PureTV and sign in: scan the QR with your phone, or go to **twitch.tv/activate** and type the big code on screen.

**Remote controls:** D-pad to move, Select to open, Back to go back. On a stream, Left or Right shows chat, Play/Pause pauses, and Fast-Forward or Rewind changes quality.

</details>

<br>

> [!NOTE]
> The Android and TV builds are signed with a development key, so your device will call them apps from an "unknown source". That is just how sideloading works.

<br>

## FAQ

<details>
<summary><b>Why does the picture sometimes drop to 720p?</b></summary>

<br>

Choose **Source** for the highest available picture or **Auto** to let the player adapt to your connection. If the first stream offers less than 1080p, PureTV briefly checks its backups for a higher clean feed. Some channels only offer 720p to PureTV. Upscaling can make the image fit a larger screen, but it cannot recover the original detail.

During an ad break, PureTV looks for a clean stream at the same resolution and frame rate. If only a lower quality is available, it keeps checking for a match and switches back when the original stream is clean. Battery saver on Android limits Auto to 720p, and desktop multi-stream limits three or four tiles to 720p each.

</details>

<details>
<summary><b>Does PureTV earn Twitch Drops?</b></summary>

<br>

No. Twitch only counts Drops watched in its own player, so a stream watched in PureTV does not progress them, on any platform. What PureTV does on desktop and phone: it marks live streams that have Drops turned on with a small **Drops** badge, offers a switch in Settings so go-live alerts can be limited to those streams, and has a button that opens Twitch's Drops page. Claim and progress happen on twitch.tv.

</details>

<details>
<summary><b>Why is there a short gap or pause during some ad breaks?</b></summary>

<br>

PureTV cuts ads out of the stream on your device, using the playlists Twitch itself sends. When it can, it switches to an ad-free copy of the stream for the length of the break. Sometimes Twitch offers no ad-free copy at all. PureTV then waits rather than showing the ad, and the player shows an **AD BREAK, WAITING** pill while it does. That wait can last as long as the break itself, often 30 seconds to a minute and sometimes longer, and the picture comes back as soon as clean video is available. If an ad gets through, or the picture stays black after the break is over, use **Settings > Report a problem**. On desktop, turning on **Settings > Ad-break capture** first lets you attach a file of what Twitch sent.

</details>

<details>
<summary><b>How do I move or resize chat on desktop?</b></summary>

<br>

With chat open, press **O** to float it over the video. Drag the handle at the top to move chat anywhere in the player. Drag an edge or corner to resize it. PureTV remembers the size and position across sessions. Double-click the top handle to reset both.

Press **O** again to dock chat. Drag the divider or use **Settings > Chat width** to adjust the docked width separately. Double-click the divider to reset it.

</details>

<details>
<summary><b>The picture flickers or the window stutters with the NVIDIA overlay, Discord or another overlay on</b></summary>

<br>

Overlay and capture software hooks into every program that draws with the GPU, and PureTV has a few things drawing at once. Open **Settings > Compatibility** (desktop). It lists the overlays actually hooked into PureTV, and offers two switches that stay out of their way: **Interface drawing** (try OpenGL) and **Video output** (try Compatible). Each applies after a restart. If it still happens, use **Settings > Report a problem**: the report names the overlays and the choices you tried.

</details>

<details>
<summary><b>Something is broken. How do I report it?</b></summary>

<br>

Open **Settings > Report a problem** (desktop, phone or TV). On desktop and phone it copies the details of your setup (app version, system, player, a few settings) and opens a new GitHub issue for you to paste them into. On TV it shows a QR code that opens the same page on your phone. Nothing is sent by PureTV itself, and the details never include your password, sign-in code or Twitch tokens. The copied text is plain, so read it before you post.

</details>

<br>

## Build it yourself

Kotlin Multiplatform. A shared `core` module holds the API client, sign-in, ad-block engine and chat; each app builds its own UI on top. The desktop app (Windows, macOS, Linux; the module is still called `app-windows`) uses Compose Multiplatform with VLC, Android and TV use Jetpack Compose with ExoPlayer.

```bash
./gradlew :app-windows:run          # desktop, needs JDK 17 and VLC
./gradlew :app-android:assembleDebug
./gradlew :app-tv:assembleDebug
```

Full setup, signing and release instructions live in **[docs/DEVELOPING.md](docs/DEVELOPING.md)**.

The ad-block engine is a Kotlin port of [pixeltris/TwitchAdSolutions](https://github.com/pixeltris/TwitchAdSolutions) (`vaft`). The upstream version and hash it tracks are pinned in **[docs/ADBLOCK-REFERENCE.md](docs/ADBLOCK-REFERENCE.md)**; no third-party script is vendored, bundled or executed by any build.

<br>

## Support PureTV

PureTV is built by one person, in spare time, and it will stay free: no ads, no
accounts, no tracking. If it's earned a spot on your screen and you'd like to
say thanks, a tip on Ko-fi goes straight into keeping it going.

[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/H2N72BO3IY)

Not in a position to tip? Starring the repo, reporting bugs and sharing ideas
helps just as much.

<br>

## License

PureTV is free software under the **GNU General Public License v3.0**, see [LICENSE](LICENSE).

You can use, study, share and change it. If you share a changed version, it has to stay open under the same license, with its source available. Versions up to Android 1.5.1, Android TV 1.5.1 and desktop 1.17.3 were released under MIT, and those copies stay MIT.

The desktop player's optional upscaling shaders in `app-windows/shaders/` come from Anime4K (MIT and Unlicense) and AMD FidelityFX CAS (MIT), and keep their own license headers.

Copyright (C) 2026 dhawal-ss. Issues and pull requests are very welcome.
