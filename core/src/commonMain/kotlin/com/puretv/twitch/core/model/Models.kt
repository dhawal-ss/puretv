package com.puretv.twitch.core.model

import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Core data models shared across PureTV for Twitch (Android, Android TV, Windows Desktop).
 */

@Serializable
data class StreamInfo(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String,
    @SerialName("user_name") val userName: String,
    @SerialName("game_id") val gameId: String = "",
    @SerialName("game_name") val gameName: String = "",
    val title: String = "",
    @SerialName("viewer_count") val viewerCount: Int = 0,
    @SerialName("started_at") val startedAt: String = "",
    val language: String = "en",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val tags: List<String> = emptyList(),
)

@Serializable
data class ChannelInfo(
    val id: String,
    val login: String,
    @SerialName("display_name") val displayName: String,
    val description: String = "",
    @SerialName("profile_image_url") val profileImageUrl: String = "",
    @SerialName("offline_image_url") val offlineImageUrl: String = "",
    @SerialName("view_count") val viewCount: Int = 0,
    @SerialName("broadcaster_type") val broadcasterType: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class GameInfo(
    val id: String,
    val name: String,
    @SerialName("box_art_url") val boxArtUrl: String = "",
    /**
     * People watching right now. Anonymous GQL (signed out) says; Helix does not, so
     * it is null signed in, where the list order (most watched first) is all there is.
     */
    val viewers: Long? = null,
)

/** Quality variants parsed out of the Twitch HLS master playlist. */
enum class StreamQuality(private val fixedLabel: String, val sortOrder: Int, private val labelKey: Str? = null) {
    SOURCE("Source", 0, Str.QualitySource),
    P1080P60("1080p60", 1),
    P720P60("720p60", 2),
    P480P("480p", 3),
    P360P("360p", 4),
    AUDIO_ONLY("Audio Only", 5, Str.QualityAudioOnly),
    AUTO("Auto", -1, Str.QualityAuto);

    /** Resolutions read the same everywhere; the worded ones follow the UI language. */
    val label: String get() = labelKey?.let { tr(it) } ?: fixedLabel

    companion object {
        fun fromVariantName(name: String): StreamQuality = when {
            name.contains("chunked", ignoreCase = true) -> SOURCE
            name.contains("1080") -> P1080P60
            name.contains("720") -> P720P60
            name.contains("480") -> P480P
            name.contains("360") -> P360P
            name.contains("audio", ignoreCase = true) -> AUDIO_ONLY
            else -> AUTO
        }

        /**
         * The quality saved as `AppSettings.preferredQuality`. Every app stores the
         * enum name in lower case ("auto", "p1080p60", "audio_only"); anything
         * unreadable means Auto.
         */
        fun fromSetting(value: String?): StreamQuality =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: AUTO

        /**
         * What a quality picked in the player saves as the preference, or null when
         * it should not stick. Audio only is a choice for this moment (screen off,
         * saving data); opening the next stream with no picture would look broken.
         */
        fun preferenceFor(picked: StreamQuality): String? =
            if (picked == AUDIO_ONLY) null else picked.name.lowercase()
    }
}

data class PlaylistVariant(
    val quality: StreamQuality,
    val resolution: String,
    val frameRate: Double,
    val bandwidth: Long,
    val url: String,
)

data class StreamToken(
    val value: String,
    val signature: String,
)

/** Result returned by [com.puretv.twitch.core.adblock.AdBlockEngine.resolveCleanStream]. */
sealed class CleanStreamResult {
    data class Success(
        val playlistContent: String,
        val variants: List<PlaylistVariant>,
        val strategyUsed: AdBlockStrategyResult,
    ) : CleanStreamResult()

    data class Failure(val reason: String) : CleanStreamResult()
}

enum class AdBlockStrategyResult { PROXY, MANIFEST_REWRITE, PASSTHROUGH_BLOCKED, DISABLED }

data class FilteredPlaylist(
    val content: String,
    val adSegmentsRemoved: Int,
    val containedAds: Boolean,
)

// ---- Chat models ----

data class ChatMessage(
    val id: String,
    val channel: String,
    val username: String,
    val displayName: String,
    val color: String,
    val message: String,
    val parsedParts: List<MessagePart>,
    val badges: List<Badge>,
    val timestamp: Long,
    val isSubscriber: Boolean,
    val isModerator: Boolean,
    val isBroadcaster: Boolean,
    /** The id of the message this one replies to (IRC `reply-parent-msg-id`); lets a reply jump to its parent. */
    val replyParentId: String? = null,
    val replyParentDisplayName: String? = null,
    val replyParentBody: String? = null,
    /** Set when a moderator deletes this message (CLEARMSG) or times out / bans the
     *  author (CLEARCHAT). Rendered as a greyed "<message deleted>" placeholder. */
    val deleted: Boolean = false,
    /** A non-user system line (sub/resub/raid USERNOTICE, "chat cleared", etc.).
     *  Rendered centred and muted, without a username or badges. */
    val isSystem: Boolean = false,
    /** This incoming message @-mentions the local viewer; drives row highlighting.
     *  Viewer-relative, so it is computed at receipt (when selfLogin is known). */
    val mentionsSelf: Boolean = false,
    /** The author's numeric Twitch id (IRC `user-id` tag). Blank when unknown, for
     *  example on system rows. Looks up per-user extras such as 7TV name paints. */
    val userId: String = "",
    /** Loaded from the recent-messages service when chat opened, not seen live.
     *  Drawn slightly dimmed so the viewer can tell where live chat starts. */
    val isHistory: Boolean = false,
    /** A viewer milestone notice (a shared watch streak): drawn as a highlighted banner rather than a plain system line. */
    val isMilestone: Boolean = false,
)

/** A non-base emote drawn over a base emote (7TV zero-width / overlay cosmetics). */
data class EmoteLayer(
    val url: String,
    val name: String,
    val provider: EmoteProvider,
    val animated: Boolean = false,
    /** A still of an animated emote, for when animation is off (see [ChannelEmote.staticUrl]). */
    val staticUrl: String? = null,
)

sealed class MessagePart {
    data class Text(val content: String) : MessagePart()
    data class TwitchEmote(
        val id: String,
        val name: String,
        val overlays: List<EmoteLayer> = emptyList(),
    ) : MessagePart()
    data class ThirdPartyEmote(
        val url: String,
        val name: String,
        val provider: EmoteProvider,
        val animated: Boolean = false,
        val overlays: List<EmoteLayer> = emptyList(),
        /** A still of an animated emote, for when animation is off (see [ChannelEmote.staticUrl]). */
        val staticUrl: String? = null,
    ) : MessagePart()
}

data class Badge(val setId: String, val version: String)

enum class EmoteProvider { BTTV, FFZ, SEVENTV, TWITCH }

sealed class ChatEvent {
    data class Message(val message: ChatMessage) : ChatEvent()
    data class UserNotice(
        val systemMessage: String,
        val raw: ChatMessage?,
        /** Set for a `viewermilestone` notice (a viewer sharing a watch streak and the like). */
        val milestone: ViewerMilestone? = null,
    ) : ChatEvent()
    data class ClearChat(val targetUser: String?, val durationSeconds: Int?) : ChatEvent()
    data class ClearMessage(val targetMessageId: String) : ChatEvent()
    /**
     * The room's chat modes. Twitch sends every mode on join, then a partial
     * update carrying only the tag that changed, so null means "unchanged by this
     * update" and the receiver merges (see `ChatRoomModes.merge`).
     */
    data class RoomState(
        val slowModeSeconds: Int? = null,
        val emoteOnly: Boolean? = null,
        /** -1 off, 0 any follower, N minutes of following. */
        val followersOnlyMinutes: Int? = null,
        val subsOnly: Boolean? = null,
    ) : ChatEvent()
    /** The viewer's own identity. [userId] comes only with GLOBALUSERSTATE; USERSTATE leaves it blank. */
    data class SelfState(
        val displayName: String,
        val color: String,
        val badges: List<Badge>,
        val userId: String = "",
        /** The `emote-sets` tag: ids of every emote set the viewer may use. Empty when absent. */
        val emoteSets: List<String> = emptyList(),
    ) : ChatEvent()
    data class ConnectionState(val connected: Boolean, val reason: String? = null) : ChatEvent()
    /**
     * A NOTICE from Twitch addressed to this viewer, usually about a message they
     * just tried to send ("This room is in subscribers-only mode", "You are
     * permanently banned from talking in this channel"). [msgId] is Twitch's code
     * for it; [text] is already written for people.
     */
    data class Notice(val msgId: String, val text: String) : ChatEvent()
    /**
     * The room's recent chat from before the viewer joined (see `RecentMessages`),
     * sent once per joined channel, possibly after the first live lines. [events]
     * are in the order they happened: messages, notices and moderation.
     */
    data class History(val channel: String, val events: List<ChatEvent>) : ChatEvent()
}

@Serializable
data class ChannelEmote(
    val id: String,
    val name: String,
    val url: String,
    val provider: EmoteProvider,
    val animated: Boolean,
    val zeroWidth: Boolean = false,
    /**
     * A still image of an animated emote, far smaller than [url], for when animation
     * is off. Null when there is none (or the emote is already still). Defaulted so
     * lists cached before it existed still decode.
     */
    val staticUrl: String? = null,
)

// ---- Settings ----

/** [AppSettings.tvChatMode]: chat floats over the video (the default). */
const val TV_CHAT_OVER_VIDEO = "overlay"

/** [AppSettings.tvChatMode]: chat gets its own column and the video shrinks beside it. */
const val TV_CHAT_BESIDE_VIDEO = "side"

/** GPU video upscaling mode. STANDARD/ANIME are effective only on the mpv
 *  backend (VLC ignores them); that gating lives in the player + settings UI,
 *  not here — this enum is backend-agnostic data.
 *  - OFF     — bilinear; native resolution (the A/B baseline).
 *  - STANDARD ("Sharp") — ewa_lanczossharp + CAS sharpening; general / live-action content.
 *  - ANIME   — Anime4K Mode-A shader pipeline; line sharpening + artefact reduction for animation.
 *  NOTE: persistence keys off the enum NAME (see parseUpscalingMode), so the label is free to change. */
enum class UpscalingMode(private val labelKey: Str) {
    OFF(Str.Off), STANDARD(Str.UpscaleSharp), ANIME(Str.UpscaleAnime);

    val label: String get() = tr(labelKey)
}

/** Selects which media-player backend handles playback.
 *  VLC  — VLCJ / libVLC (current default; stable, battle-tested).
 *  MPV  — libmpv via JNA (opt-in; enables GPU upscaling via libplacebo/Anime4K). */
enum class PlaybackBackend(val label: String) { VLC("VLC"), MPV("mpv") }

/** Desktop floating chat. Position is a fraction of the space left after fitting the panel. */
@Serializable
data class ChatOverlayBounds(val x: Float, val y: Float, val widthDp: Int, val heightDp: Int)

data class AppSettings(
    // Playback
    val preferredQuality: String = "auto",
    val lowLatencyMode: Boolean = true,
    val upscalingMode: UpscalingMode = UpscalingMode.OFF,
    val playbackBackend: PlaybackBackend = PlaybackBackend.VLC,
    // Keep a stream's audio going after leaving the app, with a media
    // notification to control it. Android phone only for now.
    val backgroundPlay: Boolean = true,
    // Float the video in a picture-in-picture window on Home. Off sends the
    // stream straight to background play instead. Android phone only.
    val pipOnLeave: Boolean = true,
    // During background play with nothing on screen, fetch only the audio-only
    // rendition instead of video nobody sees. Android phone only.
    val audioOnlyInBackground: Boolean = true,
    // Leaving a live stream for another screen of the app keeps it playing in a small
    // player docked in the corner (Windows, macOS, Linux and the phone). Off ends the
    // stream on leaving, as before. TV does not have one.
    val miniPlayerOnLeave: Boolean = true,

    // Go-live alerts, per channel. Windows shows a tray notification, the phone a
    // system notification, TV an in-app banner. liveNotifications is the global
    // on/off; notifyChannels holds the lowercased logins the viewer turned the bell
    // on for (any channel, followed or not), and only those are ever announced.
    // notifyMutedLogins is from the old everyone-you-follow model and is no longer
    // read; it stays so older settings files still load.
    val liveNotifications: Boolean = true,
    val notifyMutedLogins: Set<String> = emptySet(),
    val notifyChannels: Set<String> = emptySet(),
    // Only announce a go-live when the stream has Drops switched on. Off by default.
    val notifyOnlyDrops: Boolean = false,
    // The "alerts are now per channel" note in Settings was dismissed.
    val perChannelNoteDismissed: Boolean = false,
    // closeToTray and trayHintShown are unused now: the close button always quits and
    // minimizing always goes to the tray. They stay so older settings files still load.
    val closeToTray: Boolean = false,
    // Windows only: PureTV can start hidden in the tray when Windows starts.
    val startWithWindows: Boolean = false,
    val trayHintShown: Boolean = false,
    // Windows only: the one-time "PureTV is still running in the tray" notice was shown
    // the first time minimizing hid the app (Windows may tuck the icon in the overflow flyout).
    val trayNoticeShown: Boolean = false,
    // Windows/Linux: minimizing the main window hides PureTV in the tray instead of the
    // taskbar. Off by default (1.17.0): a plain minimize keeps the stream playing.
    val minimizeToTray: Boolean = false,

    // Ad Block
    val adBlockEnabled: Boolean = true,
    val adBlockStrategy: String = "proxy", // proxy, rewrite, disabled
    val customProxyUrl: String = "",

    // Chat
    val chatEnabled: Boolean = true,
    val chatFontSize: Float = 14f,
    val showBadges: Boolean = true,
    val showBttvEmotes: Boolean = true,
    val show7tvEmotes: Boolean = true,
    val showFfzEmotes: Boolean = true,
    val chatTimestamps: Boolean = false,
    val animateEmotes: Boolean = true,
    val chatFraction: Float = 0.5f,
    // Show the room's last messages from before you joined (recent-messages service).
    val chatHistory: Boolean = true,
    // The one-time "uploaded images are public" notice was accepted. Android phone only.
    val imageUploadNoticeSeen: Boolean = false,
    // Desktop chat panel: the side column width in dp, where chat sits ("side",
    // "overlay" or "overlay_immersive": over the video always, or only in theater and
    // fullscreen), how solid it is over the video (0 to 1), and whether it was left open.
    val desktopChatWidthDp: Float = 340f,
    val desktopChatPlacement: String = "side",
    /** Desktop: what opening a live channel does, "watch" or "page" (see LiveOpen). */
    val desktopLiveOpen: String = "watch",
    /** Desktop: the sidebar puts Live now above the navigation instead of below it. */
    val desktopRailLiveFirst: Boolean = false,
    /** Desktop: slow / emote-only / followers-only chips above the chat box. */
    val showRoomModes: Boolean = true,
    /** Desktop: how the interface is drawn (Skia backend); "auto", "d3d", "gl" or "software". Applies after a restart. */
    val desktopRenderApi: String = "auto",
    /** Desktop: "auto" or "compatible" video output, for overlay and capture software. Applies after a restart. */
    val desktopVideoOutput: String = "auto",
    /** Desktop: the one-time "drag the edge to resize chat" hint has been shown. */
    val desktopChatWidthHintSeen: Boolean = false,
    val desktopChatOverlayOpacity: Float = 0.72f,
    val desktopChatOverlayBounds: ChatOverlayBounds? = null,
    val desktopChatOpen: Boolean = true,
    // The player's volume (0 to 100) and mute, kept between sessions. Desktop only for now.
    val playerVolume: Int = 50,
    val playerMuted: Boolean = false,

    // UI
    val theme: String = "dark", // palette key: dark (Violet Dusk), ember, teal, amoled, forest
    // How far corners round and morph: calm, expressive, maximal. Desktop only for
    // now; the Android/TV UIs have their own shape language.
    val shapeIntensity: String = "expressive",
    val compactMode: Boolean = false,

    // Account
    val accessToken: String = "",
    val username: String = "",
    val userId: String = "",

    // TV chat placement (TV only)
    // Where chat sits: TV_CHAT_OVER_VIDEO floats it over the picture,
    // TV_CHAT_BESIDE_VIDEO shrinks the video to make room.
    val tvChatMode: String = TV_CHAT_OVER_VIDEO,
    // How solid the chat panel is, from 0.4 (see-through) to 1.
    val tvChatOpacity: Float = 0.85f,

    // 7TV name paints (Windows only for now)
    // Draw chatters' 7TV name paints (gradient names) in chat.
    val showSevenTvPaints: Boolean = true,

    // Audio normalizer (Wave 4): evens out loud and quiet audio with the shared
    // curve in `audio.AudioNormalizerProfile`. Off by default because it changes
    // the broadcaster's mix. Switches live everywhere (VLC by moving to another instance).
    val audioNormalizer: Boolean = false,
    // How strongly it works when on (1.17.0). Older files load with the default level.
    val audioLevelling: AudioLevelling = AudioLevelling.DEFAULT,

    // How Browse orders the categories (1.17.0). Most watched first, like Twitch.
    val browseSort: CategorySort = CategorySort.DEFAULT,

    // NVIDIA RTX Video, Windows with an RTX card only. Super Resolution sharpens the
    // video when it is shown larger than it was sent (on by default). HDR turns SDR
    // streams into HDR on a display in Windows HDR mode; it changes the broadcaster's
    // look a lot, so it is the viewer's choice (off by default). mpv only.
    // Desktop: volume boost above 100%, as a percentage (100 = none, see AudioBoost).
    val audioBoostPercent: Int = 100,
    // Off until the viewer turns it on: its effect depends on the driver and the display, and it costs GPU.
    val rtxSuperResolution: Boolean = false,
    val rtxHdr: Boolean = false,

    // Desktop only. Keeps a local, redacted record of recent ad breaks (see AdBreakCapture),
    // saved to a file on a long hold or a player restart. Off unless the viewer turns it on.
    val adBreakCapture: Boolean = false,

    // Remote control (Wave 4), TV only. With the player controls hidden, Up and Down
    // change channel; off, they show the controls instead (the Channel Up/Down keys
    // always change channel).
    val tvRemoteFlip: Boolean = true,

    // Phone player (issue #46): a vertical swipe on the left half of the video sets
    // the screen brightness, on the right half the volume. Android phone only.
    val playerSwipeGestures: Boolean = true,

    // How fast past broadcasts play, 0.5x to 2x (see vod.VodSpeed). VODs only: live
    // keeps its own small speed changes for latency. Phone and TV for now; older
    // settings files load at normal speed.
    val vodPlaybackSpeed: Float = 1f,

    // UI language: "system" (follow the device) or an AppLanguage tag such as "de".
    // Older settings files load following the system. See i18n.LanguageSetting.
    val language: String = "system",
)

/**
 * A viewer milestone Twitch announced in chat (USERNOTICE `msg-id=viewermilestone`),
 * for example someone sharing a watch streak. [category] is Twitch's own word for it
 * (`watch-streak`), [value] the number it reached, and [rewardPoints] the channel
 * points it earned them when Twitch says so.
 */
data class ViewerMilestone(
    val login: String,
    val category: String,
    val value: Int?,
    val rewardPoints: Int?,
) {
    val isWatchStreak: Boolean get() = category == "watch-streak"
}
