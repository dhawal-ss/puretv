# Ad breaks: what is known, what is measured, what is not

This is the state of the "long ad / black screen" work. It separates what the code and the
replay harness show from what needs a live capture. Nothing here was measured against live
Twitch; where a number appears, it comes from the replay harness
(`core/src/desktopTest/.../replay`), whose playlists are synthetic.

## What the viewer sees when there is no clean session

When every session shows the pod, the cleaner strips the ad segments and the window is empty.
The refresh is then held (`MediaPlaylistCleaner.hold`, up to 40 s) and the player sees a slow
playlist load. If the pod outlasts the hold, the player gets an empty live playlist: the usual
header with an advanced media sequence, no segments, no `#EXT-X-ENDLIST`. It reloads, and the
next refresh holds again. So the picture is black for about the length of the pod and returns
on the first content segment after it.

Replay harness, nothing clean to switch to (same on the desktop and ExoPlayer profiles):

| Pod | Ad segments leaked | Longest black |
|---|---|---|
| 45 s, class renamed inside the ad family, unrelated numeric titles | 0 | 49.9 s (desktop) |
| 120 s (five spots), stripped and held | 0 | 125.1 s desktop, 121.1 s ExoPlayer |

Black time here is the pod plus about two playlist refreshes. It cannot go lower without a
bridge (a lower-quality or audio-only session that is itself ad-free), and whether such a
session exists at the moment of a break needs a live probe. That is the open item.

## Changes made

- **Detection.** Any `#EXT-X-DATERANGE` in Twitch's ad family (a `twitch-ad…` class, the
  `X-TV-TWITCH-AD-…` attributes) is an ad marker, not only the `stitched` class. Ranges of
  other kinds and segment paths that merely mention an ad are left alone. The fixtures are
  written by hand to those shapes; they are not captures.
- **Restarts.** The stall watchdog's first restart reuses the cached session, since a fresh
  session can open on a pre-roll of its own. Only a restart that follows one that did not
  get the picture moving mints a new session. The ad-break capture records which it was.
  The watchdog already waits while a hold is active (`adHoldActivityMs`) and for a grace
  period after; that is unchanged.
- **Pill.** `AD_BREAK_HELD` is a pill state on all three apps, so the pill no longer says
  "ad blocked" while the picture is black.
- **Capture.** The opt-in, local, redacted ad-break capture (Settings > Ad blocking) is the
  tool for getting the missing evidence below.

## Layer 4 (player-side guard): nothing consumes it today

`AdBlockConfig.fallbackToBlackFrame` and `BlackFrameHeuristics` (`ManifestRewriter.kt`) are
defined and tested but no player reads them: VLC, mpv and ExoPlayer have no guard that
reacts to a mid-stream resolution or audio-format change. Building it is a player change on
three engines and needs a leaked-ad sample to tune against, so it is not started.

## Still needs a live capture

- Which player types show the pod at the moment of a break, and whether any capped type is
  ad-free then (bridge). A mid-stream resolution change also has to be tried in VLC, mpv
  and ExoPlayer before shipping.
- What markers, titles and URL patterns a leaked ad carries. If one leaks, turn on the
  capture, let it happen, save the capture, and add the playlists as fixtures.
- Whether a restart on a fresh session really is what produces the long ad.
- A visible "ad break, skipping" card with a countdown (the pod length is in the DATERANGE
  `DURATION`). It sits over the native video surface on desktop and wants a screen to build.
- Prewarming followed channels. `PlayableStreamCache` keeps a resolution for 60 s, so a
  passive prewarm would have to refresh every minute for every channel it covers; that is a
  lot of token mints for Twitch to see. A bounded version (the two most recently watched
  live follows, only while Home or Following is on screen and the window is focused) is the
  one worth trying, with the owner's say-so.
- A signed, fetched ad-rules config for repair without a release: a design question (who
  signs, where it is hosted, what it may change), not started.
