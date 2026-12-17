package com.puretv.twitch.core.i18n

/**
 * Every user-facing string in PureTV, with its English text. The key is the
 * entry's name; each language file in `lang/` maps the same names to its own text.
 *
 * Placeholders are `{name}`, filled by [tr]'s named arguments, so a translation can
 * put them in whatever order reads naturally. Plural entries hold a one and an
 * other form (the second constructor) and are read with [trn]; both forms carry
 * `{count}` because French and Portuguese use the "one" form for 0 as well.
 *
 * Grouped by where the text shows up. Shared words (tabs, buttons used everywhere)
 * sit in Common; text only one app shows sits under that app.
 */
@Suppress("unused")
enum class Str(val en: String, val plural: Boolean = false) {
    // ── Language setting ─────────────────────────────────────────────────────
    LanguageSystemDefault("System default"),
    LanguageTitle("Language"),
    LanguageHint("PureTV follows your system language unless you pick one here."),

    // ── Numbers and durations ────────────────────────────────────────────────
    CompactThousands("{n}K"),
    CompactMillions("{n}M"),
    DurationSeconds("{count} second", "{count} seconds"),
    DurationMinutes("{count} minute", "{count} minutes"),
    DurationHours("{count} hour", "{count} hours"),
    DurationDays("{count} day", "{count} days"),
    DurationWeeks("{count} week", "{count} weeks"),

    // ── Chat commands (core) ─────────────────────────────────────────────────
    ChatCmdSignIn("Sign in to use chat commands."),
    ChatCmdRateLimited("Twitch says that's too many requests. Wait a moment and try again."),
    ChatCmdUnreachable("Couldn't reach Twitch. Check your connection and try again."),
    ChatCmdWhisperSent("Whisper sent to {user}."),
    ChatCmdBlocked("Blocked {user}."),
    ChatCmdUnblocked("Unblocked {user}."),
    ChatCmdBanned("Banned {user}."),
    ChatCmdTimedOut("Timed out {user} for {duration}."),
    ChatCmdUnbanned("Unbanned {user}."),
    ChatCmdUntimedOut("Lifted {user}'s timeout."),
    ChatCmdMessageDeleted("Message deleted."),
    ChatCmdSlowOff("Slow mode is off."),
    ChatCmdSlowOn("Slow mode is on ({duration})."),
    ChatCmdFollowersOff("Followers-only chat is off."),
    ChatCmdFollowersOn("Followers-only chat is on."),
    ChatCmdFollowersOnFor("Followers-only chat is on ({duration} of following)."),
    ChatCmdSubsOn("Subscriber-only chat is on."),
    ChatCmdSubsOff("Subscriber-only chat is off."),
    ChatCmdEmoteOnlyOn("Emote-only chat is on."),
    ChatCmdEmoteOnlyOff("Emote-only chat is off."),
    ChatCmdUniqueOn("Unique-chat mode is on."),
    ChatCmdUniqueOff("Unique-chat mode is off."),
    ChatCmdColorSet("Your name colour is now {color}."),
    ChatCmdWhoAmIFailed("Couldn't tell which Twitch account you're signed in as. Try again in a moment."),
    ChatCmdNoSuchUser("There's no Twitch user named {user}."),
    ChatScopeWhispers("send whispers"),
    ChatScopeBlock("block and unblock people"),
    ChatScopeBan("ban and time out people"),
    ChatScopeDelete("delete chat messages"),
    ChatScopeModes("change chat modes"),
    ChatScopeColor("change your name colour"),
    ChatScopeAnnounce("post announcements"),
    ChatCmdMissingScope("Sign out and back in to let PureTV {action}."),
    ChatCmdTwitchSaid("Twitch said: {message}"),
    ChatCmdError401("Twitch didn't accept your sign-in for that. Sign out and back in, then try again."),
    ChatCmdError403("Twitch didn't allow that. Moderator commands only work in channels you moderate."),
    ChatCmdError404("Twitch couldn't find that."),
    ChatCmdError5xx("Twitch is having trouble right now. Try again in a moment."),
    ChatCmdErrorOther("Twitch couldn't do that (error {code})."),
    ChatUsage("Usage: {form}"),
    ChatArgUsername("username"),
    ChatArgMessage("message"),
    ChatArgReason("reason"),
    ChatArgDuration("duration"),
    ChatArgMessageId("message id"),
    ChatArgSeconds("seconds"),
    ChatArgFollowersDuration("duration, e.g. 10m, 1h, 1d"),
    ChatNotAUsername("\"{text}\" isn't a Twitch username."),
    ChatTimeoutRange("A timeout can last from 1 second to 2 weeks."),
    ChatSlowRange("Slow mode can be 3 to 120 seconds."),
    ChatFollowersRange("Followers-only chat can ask for up to 3 months of following."),
    ChatColorUsage("/color <colour>, e.g. blue, coral, hot_pink (or #9146FF with Turbo or Prime)"),
    ChatUnknownColor("\"{text}\" isn't a colour Twitch knows. Try one of: {colors}, or #RRGGBB with Turbo or Prime."),
    ChatUnknownCommand("Unknown command {command}. Type /help to see the commands PureTV supports."),
    ChatCommandsHelp(
        "Commands: /me <text>, /w <user> <message>, /block <user>, /unblock <user>, /user <user>, " +
            "/color <colour>. Moderators: /ban <user> [reason], /unban <user>, " +
            "/timeout <user> [duration] [reason], /untimeout <user>, /delete <message id>, /clear, " +
            "/slow [seconds], /slowoff, /followers [duration], /followersoff, /subscribers, /subscribersoff, " +
            "/emoteonly, /emoteonlyoff, /uniquechat, /uniquechatoff, /announce <message>.",
    ),

    // ── Chat room (core) ─────────────────────────────────────────────────────
    UnitSecondsShort("{n}s"),
    UnitMinutesShort("{n} min"),
    UnitHoursShort("{n} h"),
    ChatModeSlow("Slow mode: {wait}"),
    ChatModeEmoteOnly("Emote-only chat"),
    ChatModeFollowers("Followers-only chat"),
    ChatModeFollowersFor("Followers-only chat ({duration})"),
    ChatModeSubs("Subscriber-only chat"),
    ChatClearedByMod("Chat cleared by a moderator"),

    // ── Follows and history (core) ───────────────────────────────────────────
    FollowedInPureTv("Following in PureTV"),
    FollowTwitchExplanation("You follow {name} on Twitch. Only Twitch's own apps can unfollow, so that happens on twitch.tv."),
    HistoryToday("Today"),
    HistoryThisWeek("This week"),
    HistoryEarlier("Earlier"),
    FilterAll("All"),
    FilterLive("Live"),
    FilterVideos("Videos"),
    HistoryLive("Live"),
    HistoryLiveAt("Live, {time} in"),
    HistoryVideo("Video"),
    HistoryVideoOf("Video, {time} of {total}"),
    HistoryVideoAt("Video, {time}"),
    HistoryUntitledLive("Live broadcast"),
    HistoryUntitledVideo("Past broadcast"),

    // ── Shared words ─────────────────────────────────────────────────────────
    Off("Off"),
    On("On"),
    ListAnd("{first} and {last}"),
    ViewerCount("{count} viewer", "{count} viewers"),

    // ── Links, failures, notices (core) ──────────────────────────────────────
    LinkClipsUnsupported("PureTV can't play clips here, and this link doesn't say whose clip it is."),
    LinkClipGone("This clip can't be found. It may have been deleted."),
    LinkClipLookupFailed("Couldn't look up this clip. Check your connection and try again."),
    LinkVideoGone("This video can't be found. It may have been deleted."),
    LinkVideoLookupFailed("Couldn't look up this video. Check your connection and try again."),
    UnitHoursMinutesShort("{h} h {m} min"),
    SleepWarningButton(
        "Stopping in {count} second. Press any button to keep watching",
        "Stopping in {count} seconds. Press any button to keep watching",
    ),
    SleepWarningKey(
        "Stopping in {count} second. Press any key to keep watching",
        "Stopping in {count} seconds. Press any key to keep watching",
    ),
    SleepRemaining("Sleep: {n} min left"),
    VodChatReplayError("Couldn't load chat replay. It may catch up shortly."),
    VodGone("This video is no longer available."),
    VodCouldNotLoad("Couldn't load this video. Try again."),
    VodSubscribersOnly("This video is for subscribers only."),
    FailOfflineTitle("This channel is offline"),
    FailOfflineAdvice("Check back when they go live."),
    FailRestrictedTitle("This stream is restricted"),
    FailRestrictedAdvice("The channel limits who can watch it, for example to subscribers, and PureTV can't play it."),
    FailRegionTitle("Not available where you are"),
    FailRegionAdvice("Twitch blocks this stream in your region."),
    FailTwitchDownTitle("Twitch isn't responding"),
    FailTwitchDownAdvice("Twitch is having trouble right now. Try again in a minute."),
    FailRateLimitedTitle("Twitch asked us to slow down"),
    FailRateLimitedAdvice("Wait a minute, then try again."),
    FailSessionTitle("Your Twitch sign-in expired"),
    FailSessionAdvice("Sign in again to carry on."),
    FailNoInternetTitle("Can't reach Twitch"),
    FailNoInternetAdvice("Check your internet connection, then try again."),
    FailUnknownTitle("Something went wrong"),
    FailUnknownAdvice("Try again in a moment."),
    FailSentence("{context}. {reason}"),
    FailTitleAdvice("{title}. {advice}"),
    GoLiveBellOn("You'll be told when {name} goes live"),
    GoLiveBellOff("Alerts off for {name}"),
    GoLivePerChannelNote("Alerts are now per channel. Open a channel and tap the bell."),
    GoLiveIsLive("{name} is live"),
    GoLiveAreLive("{names} are live"),
    GoLiveManyLive("{count} channels went live"),
    GoLiveAndMore("{names} and {count} more"),
    GoLivePlaying("Playing {game}"),
    GoLiveStreamingNow("Streaming now"),
    AgeToday("Today"),
    AgeYesterday("Yesterday"),
    AgeDaysAgo("{count} day ago", "{count} days ago"),
    AgeWeeksAgo("{count} week ago", "{count} weeks ago"),
    AgeMonthsAgo("{count} month ago", "{count} months ago"),
    AgeYearsAgo("{count} year ago", "{count} years ago"),
    SpeedNormal("Normal"),
    UptimeHoursMinutes("{h}h {m}m"),
    UptimeMinutes("{m}m"),

    // ── Settings values shared by every app (core) ───────────────────────────
    SortMostViewers("Most viewers"),
    SortFewestViewers("Fewest viewers"),
    SortAToZ("A to Z"),
    TextSizeSmall("Small"),
    TextSizeDefault("Default"),
    TextSizeLarge("Large"),
    TextSizeLarger("Larger"),
    TextSizeHuge("Huge"),
    ClipPeriod7Days("Last 7 days"),
    ClipPeriod30Days("Last 30 days"),
    ClipPeriodAllTime("All time"),
    QualitySource("Source"),
    QualityAudioOnly("Audio Only"),
    QualityAuto("Auto"),
    UpscaleSharp("Sharp"),
    UpscaleAnime("Anime"),
    AudioLight("Light"),
    AudioLightHint("Takes the edge off sudden loud moments."),
    AudioBalanced("Balanced"),
    AudioBalancedHint("Brings quiet voices and music closer to loud ones."),
    AudioStrong("Strong"),
    AudioStrongHint("Keeps everything at about one level, good for quiet listening."),

    ; // end of keys

    constructor(one: String, other: String) : this("$one$PLURAL_SEPARATOR$other", true)
}
