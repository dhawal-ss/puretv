# Channel points: can PureTV claim the bonus chest?

Checked 2026-12-17 against Twitch's developer documentation (Channel Points API
reference, EventSub reference, access token scopes).

## Answer

No, not with credentials PureTV legitimately holds. Auto-claim and a points
button stay out.

## Why

- **What Twitch's public API offers for channel points is broadcaster-side.**
  Create, update and read custom rewards and their redemptions need
  `channel:manage:redemptions` or `channel:read:redemptions`, with a token for the
  broadcaster's own channel. A redemption can only be updated by the app that
  created the reward. None of this is something a viewer's app can use.
- **EventSub** reports redemptions to a broadcaster's app. It has no viewer-side
  event for the "claim bonus" chest and no way for a viewer to claim.
- **No public endpoint reads a viewer's balance or claims the chest.** The
  twitch.tv site does both through its own internal GraphQL, as a signed-in web
  session with the web client's id and integrity checks. A device-flow token for
  PureTV's own client id is not that session.
- PureTV already uses the web client's id once, to ask for a playback token.
  Reusing it, or a viewer's web cookie or token, to claim points would be using
  someone else's identity against Twitch's terms, and it is out of scope for this
  project (see the brief's rules on credentials).

## What PureTV can do within the rules

- Show a shared watch streak and the channel points it earned, from the chat
  notice (done: `viewermilestone` banner on the phone).
- Say nothing about points otherwise. Tell viewers who ask that claiming has to
  be done on twitch.tv or in Twitch's own app.

## Revisit if

Twitch adds a viewer-side channel points endpoint or scope. Search the reference
for a "claim" or "balance" call under Channel Points and the scopes page, and
re-check before building anything.
