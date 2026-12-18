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
