# Renditions above 1080p (spike, 2026-12-18)

**Question.** If the master playlist is requested with more codecs than `avc1`, does
Twitch offer a higher rendition (1440p or more) that VLC or ExoPlayer could play?

**What was run.** A throwaway probe (not kept) using the app's own anonymous playback
token and master request. For each live channel it fetched the master twice: with the
app's usual `supported_codecs=avc1` and with `supported_codecs=av1,h265,h264`. Earlier
it also tried `h264`, `av1,hev1,avc1`, `hev1,avc1` and `av01,hev1,avc1`. It listed the
top resolution and the video codecs of every `#EXT-X-STREAM-INF`.

**Result.** Seven live channels answered (the others were offline or refused the token),
all large and several with a 1080p source. Every codec list returned the same ladder:
1080p at most, H.264 only. Asking for AV1 or HEVC changed nothing for an anonymous
session on these channels.

**What it does not show.**
- It says nothing about a channel that broadcasts above 1080p. None of the channels that
  answered did, so there was no 1440p source to offer.
- It was not run with a signed-in token. That would use the viewer's own session, and a
  probe is not a reason to do that. If a signed-in request serves more, it would show up
  in the same ladder and the same one-line probe would find it.
- Nothing was decoded, so no claim about VLC or ExoPlayer coping with HEVC/AV1 at 1440p.

**Decision.** Nothing wired up. The app keeps asking for `avc1`, and there is no
Settings switch, because there is nothing for it to turn on. Re-run the probe on a
channel known to stream above 1080p, with and without sign-in, before spending more time.

## Live quality check (2026-12-21)

On 20 live channels, anonymous `embed` and `web` sessions requested both
`avc1` and `h264,h265,av1`. All four requests agreed on the highest advertised
resolution for each channel. Eighteen offered 1920×1080 and two offered 1280×720.
A second 20-channel check compared the current request with a v2 request
using `multigroup_video=true` and either `h264` or `h264,h265,av1`. The totals
were the same. These are playlist measurements. They cannot establish the
broadcaster's input resolution or what a particular device can decode.

An entry check on eight channels also found the same highest resolution across
`embed`, `frontpage`, `popout` and `site`. Five of the eight `site` entries
had ads in their first window. The other three types had none in this sample.
PureTV keeps its current anonymous playback request and player type order.

### How PureTV handles different quality lists

- For Auto, Source and 1080p60, a master below full HD gets up to 500 ms
  to improve on first play. Hover and focus only prepare the primary.
  The app checks the same backup sessions it prepares for ad breaks. A higher
  feed must keep the available resolutions and frame rate, and its top media
  playlist must contain playable segments and pass the ad checks.
- During a break, the matcher compares resolution and frame rate before player
  type. Once clean content arrives, it waits up to 250 ms for a better fit
  within the existing refresh deadline. A mismatched backup is temporary.
  Matching backups can keep playing across the end of the break to avoid a
  second jump in the live timeline.
- The ad-block report counts quality fallbacks per playlist refresh. To check
  advertised resolutions alongside ad incidence, run the opt-in `LiveSoakTest`
  with `-Dpuretv.soakEntries=8`. Compare rows with the same entry number in
  `core/build/reports/adblock-soak/soak.log`. The tests for mixed quality
  lists use controlled playlists because none of the sampled sessions
  demonstrated a higher clean alternative.

### Live ad-break verification

One minute across six channels produced 171 playlist refreshes. Three channels
used the usual `embed` primary and saw no ads. The three with a `site` primary
encountered one pre-roll on a 1080p60 stream and one mid-roll on a 720p60
stream. All 55 affected refreshes used matching clean `frontpage` backups.
The playlist checker detected no leaked ad segments and the player model
recorded no stalls. Both breaks were still active at the end of the run.
`BackupContinuityTest` covers switching back after a temporary quality drop.
The live check reads manifests and models the player without decoding video.

To repeat the live check from PowerShell, run

```powershell
.\gradlew.bat :core:desktopTest --tests "*LiveSoakTest*" "-Dpuretv.soak=1" "-Dpuretv.soakStress=1" "-Dpuretv.soakMinutes=1" "-Dpuretv.soakChannels=6"
```
