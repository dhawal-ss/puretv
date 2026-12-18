# Live latency: what is known and what is not

## Measured now

- The stats overlay on the VLC player (F3) has a **Delay** line: how old the end of the
  media playlist was the last time the proxy sent it to the player (from Twitch's
  `#EXT-X-PROGRAM-DATE-TIME` stamps against the computer's clock), and how far back from
  that end the player was told to start (6 s with Low latency on, VLC's own 15 s off).
  The two add up to roughly how far behind live the picture is. "Copy diagnostics" has the
  same edge age per player.
- It is a model, not a camera: it does not see the player's own buffer, and it is only as
  good as the computer's clock. The honest check is still a stopwatch against the web
  player on the same channel.
- mpv has no such line yet: it does not tag its requests, so the proxy cannot tell which
  reading is its own, and mpv's stats overlay is written with a different formatter.

## Not measured

- Real delay against the web player on a live channel, with Low latency on and off, on
  VLC and mpv. Needs a person with both open.
- Whether Auto quality could use prefetch promotion. Promotion is limited to one
  rendition on purpose: a segment still being written downloads at about its own bitrate
  (measured 2026-10-19), a player that picks renditions by download speed reads that as a
  slow link and steps down. Letting Auto resolve to the top rendition would remove that
  risk for promotion, but it also removes automatic step-down on a weak connection, which
  trades latency for stalls. Not changed without a measurement on a poor link.
- VLC `adaptive-livedelay` below 6 s and mpv cache/readahead for live. Both change how
  much a late segment is tolerated; they need the delay line above and a flaky-network
  run to tune against.
