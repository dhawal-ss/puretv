package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import com.puretv.twitch.desktop.platform.AppDirs
import com.puretv.twitch.desktop.platform.HostOs
import com.puretv.twitch.core.api.DeviceAuth
import com.puretv.twitch.core.api.TokenRefreshException
import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.core.model.ChatOverlayBounds
import com.puretv.twitch.core.model.CategorySort
import com.puretv.twitch.core.model.PlaybackBackend
import com.puretv.twitch.core.model.UpscalingMode
import com.puretv.twitch.core.vod.VodSpeed
import com.puretv.twitch.desktop.auth.CURRENT_AUTH_SCHEMA
import com.puretv.twitch.desktop.auth.needsAuthReset
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * SECTION 08.5 — desktop persistence. Two files under `%APPDATA%/PureTwitch/`:
 *
 *  - `settings.json`  — plaintext JSON, mirrors [AppSettings] (quality,
 *    ad-block strategy, theme, etc.) — nothing sensitive.
 *  - `tokens.enc`     — AES-256-GCM-encrypted blob holding the OAuth
 *    access/refresh tokens. The key is derived from a per-machine secret
 *    (Section 14 Gotcha #6: true DPAPI requires JNA/JNI; we derive a stable
 *    machine key from `HKEY_LOCAL_MACHINE`'s MachineGuid via `reg query`,
 *    falling back to a generated `.keyseed` file if that fails). This is
 *    encryption-at-rest only — it is NOT a substitute for OS-level credential
 *    storage, and the derived key is recoverable by another process running as
 *    the same user (the seed/MachineGuid are not themselves secret). A
 *    best-effort owner-only permission is applied to the key material, but the
 *    honest protection here is the AES-GCM envelope, not the file ACL. A future
 *    hardening is to wrap the blob with Windows DPAPI (`CryptProtectData`) via
 *    the JNA the app already bundles.
 *
 * This class is intentionally synchronous + file-based: desktop has no
 * DataStore/Room equivalent in this module's dependency set, and settings
 * I/O is small + infrequent enough that blocking calls on `Dispatchers.IO`
 * (handled by callers) are perfectly fine.
 */
class DesktopSettingsStore(
    private val tokenHolder: TokenHolder,
    private val appDataDir: File = AppDirs.data,
) {

    private val settingsFile = File(appDataDir, "settings.json")
    private val tokensFile = File(appDataDir, "tokens.enc")
    private val keyFile = File(appDataDir, ".keyseed")
    private val authSchemaFile = File(appDataDir, ".authschema")

    // Compact JSON: machine-only files (plaintext settings + the encrypted token
    // payload). prettyPrint only inflated bytes/CPU; loaders are whitespace-insensitive.
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    // settings.json is written off the calling thread — it used to fsync on the EDT for
    // every theme/quality/animate-emotes toggle and every in-player gear-menu change
    // (upscaling/backend), each a UI freeze. Tokens stay synchronous (security + the
    // init/refresh ordering depend on the write being durable on return).
    private val settingsWriter = AtomicJsonWriter(settingsFile)

    // Serializes settings + token read-modify-writes so concurrent callers can't
    // lose an update or interleave writes (audit F2).
    private val lock = Any()

    // In-memory mirror of session state so hot UI flows don't decrypt the token
    // file on every emission (audit U9). Updated on init/save/clear.
    @Volatile private var cachedLoggedIn: Boolean = false
    @Volatile private var cachedLogin: String? = null
    @Volatile private var cachedUserId: String? = null

    // Observable mirror of cachedLoggedIn so the shell can react to sign-in/out (the followed
    // rail reloads the instant the user signs in, not on the next 60s poll). Updated wherever
    // cachedLoggedIn is: init restore, saveTokens, clearTokens.
    private val _loggedIn = MutableStateFlow(false)
    val loggedInState: StateFlow<Boolean> = _loggedIn.asStateFlow()

    /** Whether a session token is present — no disk/crypto, safe in hot flows. */
    val isLoggedIn: Boolean get() = cachedLoggedIn

    /** The logged-in user's login (cached in memory), or null. */
    val sessionLogin: String? get() = cachedLogin

    /** The logged-in user's Twitch user id (cached in memory), or null. Needed for GET /channels/followed. */
    val sessionUserId: String? get() = cachedUserId

    private val _settings = MutableStateFlow(loadSettingsFromDisk())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /**
     * Per-machine AES-256 key, derived ONCE and memoized. We try the Windows
     * `MachineGuid` registry value first (stable across reinstalls, unique per
     * Windows install); if unavailable (non-Windows dev machine, registry access
     * denied) we fall back to a randomly generated seed persisted to `.keyseed`.
     * Lazy so the `reg query` subprocess runs at most once per session instead of
     * on every encrypt/decrypt.
     *
     * MUST be declared ABOVE [init]: this `by lazy` delegate is a backing field
     * initialized in source order, and [init] decrypts the saved token on the very
     * first line of work. Declared after `init` (as it once was), the delegate was
     * still null when `init` -> loadTokens -> decrypt first touched `machineKey`,
     * throwing NullPointerException("Cannot invoke kotlin.Lazy.getValue()"), which
     * loadTokens swallowed to null — so the restored session was silently dropped
     * and the user was asked to sign in again on EVERY launch.
     */
    private val machineKey: SecretKeySpec by lazy {
        val seed = readMachineGuid() ?: readOrCreateKeySeedFile()
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        SecretKeySpec(digest, "AES")
    }

    /**
     * The key from an existing seed file, without creating one; null when there is
     * none. Declared before `init` for the same reason as [machineKey].
     */
    private val seedFileKey: SecretKeySpec? by lazy {
        runCatching {
            keyFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { seed ->
                SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8)), "AES")
            }
        }.getOrNull()
    }

    init {
        appDataDir.mkdirs()
        runMigrations()
        // Cold-start restoration: push the saved access token into the shared
        // TokenHolder so TwitchApiClient/TwitchGqlClient can authenticate on the
        // very first call, before the user has to "log in again" after a restart.
        // Mirrors the Android/TV AppSettingsStore.init pattern.
        loadTokens()?.let { tokenHolder.update(it.accessToken); cachedLoggedIn = true; cachedLogin = it.login; cachedUserId = it.userId }
        _loggedIn.value = cachedLoggedIn
    }

    /**
     * One-time re-login on the upgrade that introduced Device Code Grant: tokens
     * minted under the old authorization_code flow can't be refreshed without the
     * client_secret, so clear them once and let the user sign in again.
     */
    private fun runMigrations() {
        val storedSchema = runCatching { authSchemaFile.readText().trim().toInt() }.getOrDefault(0)
        if (needsAuthReset(storedSchema, CURRENT_AUTH_SCHEMA, hasSession = tokensFile.exists())) {
            clearTokens()
        }
        // Only when it changes: an atomic write fsyncs, and this ran on every launch
        // before the first window.
        if (storedSchema != CURRENT_AUTH_SCHEMA) {
            runCatching { AtomicFile.writeTextAtomically(authSchemaFile, CURRENT_AUTH_SCHEMA.toString()) }
        }
    }

    // ---- Settings (plaintext JSON) -----------------------------------------
    //
    // [AppSettings] (in `core`) is a plain `data class`, not `@Serializable` —
    // it's normally persisted via Android DataStore on phone/TV. Desktop has
    // no DataStore, so we mirror its fields in a small `@Serializable` DTO
    // and convert both ways. Keep this DTO's fields in lockstep with
    // [AppSettings] if the model ever changes.

    @Serializable
    private data class SettingsDto(
        val preferredQuality: String = "auto",
        val lowLatencyMode: Boolean = true,
        val adBlockEnabled: Boolean = true,
        val adBlockStrategy: String = "proxy",
        val customProxyUrl: String = "",
        val chatEnabled: Boolean = true,
        val chatFontSize: Float = 14f,
        val showBadges: Boolean = true,
        val showBttvEmotes: Boolean = true,
        val show7tvEmotes: Boolean = true,
        val showFfzEmotes: Boolean = true,
        val chatTimestamps: Boolean = false,
        val animateEmotes: Boolean = true,
        val chatHistory: Boolean = true,
        val theme: String = "dark",
        val shapeIntensity: String = "expressive",
        val compactMode: Boolean = false,
        val upscalingMode: String = "off",
        val playbackBackend: String = "vlc",
        // Go-live alerts and the tray.
        val liveNotifications: Boolean = true,
        val notifyMutedLogins: List<String> = emptyList(),
        val closeToTray: Boolean = false,
        val startWithWindows: Boolean = false,
        val trayHintShown: Boolean = false,
        val trayNoticeShown: Boolean = false,
        // Missing from older files, which then load with it off: minimize goes to the taskbar.
        val minimizeToTray: Boolean = false,
        val showSevenTvPaints: Boolean = true,
        // Audio normalizer (Wave 4). Missing from older files, which then load with it off.
        val audioNormalizer: Boolean = false,
        // Its strength, by AudioLevelling.key. Missing from older files, which then load at
        // Balanced; anything unknown loads at Balanced too (see AudioLevelling.parse).
        val audioLevelling: String = "balanced",
        // Browse order (1.17.0). Missing from older files, which then load most viewers first.
        val browseSort: String = "viewers",
        // NVIDIA RTX Video. Missing from older files, which then load with Super
        // Resolution and HDR off (see AppSettings).
        val audioBoostPercent: Int = 100,
        val rtxSuperResolution: Boolean = false,
        // Which RTX defaults the file was written under. Super Resolution used to default
        // to on, so a file from before [RTX_DEFAULTS_VERSION] loads with it off once; a
        // viewer who turns it back on after that keeps it (every save writes the current version).
        val rtxDefaultsVersion: Int = 0,
        val rtxHdr: Boolean = false,
        // Local ad-break capture. Missing from older files, which then load with it off.
        val adBreakCapture: Boolean = false,
        // Per-channel go-live alerts. Missing from older files, which then load with none.
        val notifyChannels: List<String> = emptyList(),
        val notifyOnlyDrops: Boolean = false,
        val perChannelNoteDismissed: Boolean = false,
        // The chat panel. Missing from older files, which then load with chat open beside
        // the video at the default width.
        val desktopChatWidthDp: Float = ChatLayout.DEFAULT_W,
        val desktopChatPlacement: String = "side",
        val desktopLiveOpen: String = "watch",
        val desktopRailLiveFirst: Boolean = false,
        val showRoomModes: Boolean = true,
        val desktopRenderApi: String = "auto",
        val desktopVideoOutput: String = "auto",
        val desktopChatWidthHintSeen: Boolean = false,
        val desktopChatOverlayOpacity: Float = 0.72f,
        val desktopChatOverlayBounds: ChatOverlayBounds? = null,
        val desktopChatOpen: Boolean = true,
        // The player's sound. Missing from older files, which then start at half volume, unmuted.
        val playerVolume: Int = 50,
        val playerMuted: Boolean = false,
        // How fast past broadcasts play. Missing from older files, which then load at normal speed.
        val vodPlaybackSpeed: Float = 1f,
        // The in-app mini player. Missing from older files, which then load with it on.
        val miniPlayerOnLeave: Boolean = true,
        // UI language. Missing from older files, which then follow the system.
        val language: String = "system",
    )

    private fun SettingsDto.toAppSettings() = AppSettings(
        preferredQuality = preferredQuality,
        lowLatencyMode = lowLatencyMode,
        adBlockEnabled = adBlockEnabled,
        adBlockStrategy = adBlockStrategy,
        customProxyUrl = customProxyUrl,
        chatEnabled = chatEnabled,
        chatFontSize = chatFontSize,
        showBadges = showBadges,
        showBttvEmotes = showBttvEmotes,
        show7tvEmotes = show7tvEmotes,
        showFfzEmotes = showFfzEmotes,
        chatTimestamps = chatTimestamps,
        animateEmotes = animateEmotes,
        chatHistory = chatHistory,
        theme = theme,
        shapeIntensity = shapeIntensity,
        compactMode = compactMode,
        upscalingMode = parseUpscalingMode(upscalingMode),
        playbackBackend = parsePlaybackBackend(playbackBackend),
        liveNotifications = liveNotifications,
        notifyMutedLogins = notifyMutedLogins.mapTo(LinkedHashSet()) { it.lowercase() },
        closeToTray = closeToTray,
        startWithWindows = startWithWindows,
        trayHintShown = trayHintShown,
        trayNoticeShown = trayNoticeShown,
        minimizeToTray = minimizeToTray,
        showSevenTvPaints = showSevenTvPaints,
        audioNormalizer = audioNormalizer,
        audioLevelling = AudioLevelling.parse(audioLevelling),
        browseSort = CategorySort.parse(browseSort),
        audioBoostPercent = com.puretv.twitch.core.audio.AudioBoost.clamp(audioBoostPercent),
        rtxSuperResolution = rtxSuperResolutionAfterReset(rtxSuperResolution, rtxDefaultsVersion),
        rtxHdr = rtxHdr,
        adBreakCapture = adBreakCapture,
        notifyChannels = notifyChannels.mapTo(LinkedHashSet()) { it.lowercase() },
        notifyOnlyDrops = notifyOnlyDrops,
        perChannelNoteDismissed = perChannelNoteDismissed,
        desktopChatWidthDp = ChatLayout.sanitize(desktopChatWidthDp),
        desktopChatPlacement = desktopChatPlacement,
        desktopLiveOpen = desktopLiveOpen,
        desktopRailLiveFirst = desktopRailLiveFirst,
        showRoomModes = showRoomModes,
        desktopRenderApi = desktopRenderApi,
        desktopVideoOutput = desktopVideoOutput,
        desktopChatWidthHintSeen = desktopChatWidthHintSeen,
        desktopChatOverlayOpacity = desktopChatOverlayOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.72f,
        desktopChatOverlayBounds = desktopChatOverlayBounds?.takeIf {
            it.widthDp > 0 && it.heightDp > 0 && it.x in 0f..1f && it.y in 0f..1f
        },
        desktopChatOpen = desktopChatOpen,
        playerVolume = playerVolume.coerceIn(0, 100),
        playerMuted = playerMuted,
        vodPlaybackSpeed = VodSpeed.coerce(vodPlaybackSpeed),
        miniPlayerOnLeave = miniPlayerOnLeave,
        language = language,
        // `accessToken`/`username`/`userId` live in the encrypted token store
        // on desktop, not in plaintext settings — left at AppSettings defaults.
    )

    private fun AppSettings.toDto() = SettingsDto(
        preferredQuality = preferredQuality,
        lowLatencyMode = lowLatencyMode,
        adBlockEnabled = adBlockEnabled,
        adBlockStrategy = adBlockStrategy,
        customProxyUrl = customProxyUrl,
        chatEnabled = chatEnabled,
        chatFontSize = chatFontSize,
        showBadges = showBadges,
        showBttvEmotes = showBttvEmotes,
        show7tvEmotes = show7tvEmotes,
        showFfzEmotes = showFfzEmotes,
        chatTimestamps = chatTimestamps,
        animateEmotes = animateEmotes,
        chatHistory = chatHistory,
        theme = theme,
        shapeIntensity = shapeIntensity,
        compactMode = compactMode,
        upscalingMode = upscalingMode.name.lowercase(),
        playbackBackend = playbackBackend.name.lowercase(),
        liveNotifications = liveNotifications,
        notifyMutedLogins = notifyMutedLogins.sorted(),
        closeToTray = closeToTray,
        startWithWindows = startWithWindows,
        trayHintShown = trayHintShown,
        trayNoticeShown = trayNoticeShown,
        minimizeToTray = minimizeToTray,
        showSevenTvPaints = showSevenTvPaints,
        audioNormalizer = audioNormalizer,
        audioLevelling = audioLevelling.key,
        browseSort = browseSort.key,
        audioBoostPercent = com.puretv.twitch.core.audio.AudioBoost.clamp(audioBoostPercent),
        rtxSuperResolution = rtxSuperResolution,
        rtxDefaultsVersion = RTX_DEFAULTS_VERSION,
        rtxHdr = rtxHdr,
        adBreakCapture = adBreakCapture,
        notifyChannels = notifyChannels.sorted(),
        notifyOnlyDrops = notifyOnlyDrops,
        perChannelNoteDismissed = perChannelNoteDismissed,
        desktopChatWidthDp = desktopChatWidthDp,
        desktopChatPlacement = desktopChatPlacement,
        desktopLiveOpen = desktopLiveOpen,
        desktopRailLiveFirst = desktopRailLiveFirst,
        showRoomModes = showRoomModes,
        desktopRenderApi = desktopRenderApi,
        desktopVideoOutput = desktopVideoOutput,
        desktopChatWidthHintSeen = desktopChatWidthHintSeen,
        desktopChatOverlayOpacity = desktopChatOverlayOpacity,
        desktopChatOverlayBounds = desktopChatOverlayBounds,
        desktopChatOpen = desktopChatOpen,
        playerVolume = playerVolume,
        playerMuted = playerMuted,
        vodPlaybackSpeed = VodSpeed.coerce(vodPlaybackSpeed),
        miniPlayerOnLeave = miniPlayerOnLeave,
        language = language,
    )

    fun updateSettings(transform: (AppSettings) -> AppSettings) = synchronized(lock) {
        val updated = transform(_settings.value)
        // In-memory update is synchronous so the UI reflects the toggle instantly; the
        // serialize + fsync run off-thread (conflated) so the click never blocks the EDT.
        _settings.value = updated
        settingsWriter.enqueue { json.encodeToString(updated.toDto()) }
    }

    /** Block until pending settings writes are durable. Tests + shutdown only — never the UI thread. */
    fun flush() = settingsWriter.flush()

    private fun loadSettingsFromDisk(): AppSettings {
        if (!settingsFile.exists()) return AppSettings()
        val text = runCatching { settingsFile.readText() }.getOrNull() ?: return AppSettings()
        return runCatching { json.decodeFromString(SettingsDto.serializer(), text).toAppSettings() }
            .getOrElse {
                // Preserve the unparseable settings before falling back to defaults (audit F3).
                AtomicFile.quarantineCorrupt(settingsFile)
                AppSettings()
            }
    }

    // ---- Tokens (AES-256-GCM encrypted) -------------------------------------

    @Serializable
    private data class StoredTokens(
        val accessToken: String,
        val refreshToken: String?,
        val expiresAtEpochSeconds: Long,
        val userId: String?,
        val login: String?,
    )

    fun saveTokens(accessToken: String, refreshToken: String?, expiresAtEpochSeconds: Long, userId: String?, login: String?) {
        synchronized(lock) {
            val payload = StoredTokens(accessToken, refreshToken, expiresAtEpochSeconds, userId, login)
            val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
            runCatching {
                appDataDir.mkdirs()
                AtomicFile.writeBytesAtomically(tokensFile, encrypt(plaintext))
                restrictToOwner(tokensFile)
            }
        }
        // Keep the in-memory holder in lockstep with disk so any API call made
        // immediately after this returns sees the new token.
        tokenHolder.update(accessToken)
        cachedLoggedIn = true
        cachedLogin = login
        cachedUserId = userId
        _loggedIn.value = true
    }

    fun loadTokens(): StoredTokensResult? = runCatching {
        if (!tokensFile.exists()) return null
        val plaintext = decrypt(tokensFile.readBytes())
        val stored = json.decodeFromString(StoredTokens.serializer(), String(plaintext, Charsets.UTF_8))
        StoredTokensResult(
            accessToken = stored.accessToken,
            refreshToken = stored.refreshToken,
            expiresAtEpochSeconds = stored.expiresAtEpochSeconds,
            userId = stored.userId,
            login = stored.login,
        )
    }.getOrNull()

    fun clearTokens() {
        synchronized(lock) { runCatching { tokensFile.delete() } }
        tokenHolder.update(null)
        cachedLoggedIn = false
        cachedLogin = null
        cachedUserId = null
        _loggedIn.value = false
    }

    /**
     * Refresh the stored access token if it is at/near expiry (audit F2). Twitch
     * user access tokens live ~4h; without this the desktop session silently
     * dies and every Helix/GQL call 401s until the user logs out and back in —
     * even though a valid refresh token is sitting encrypted on disk. Safe to
     * call at startup: a no-op when not logged in, when there's no refresh token,
     * or when the token is still fresh (or its expiry is unknown — we never
     * gamble a working token on a refresh). Only a refresh token Twitch reports
     * as dead ([TokenRefreshException.revoked]) clears the session so the user is
     * prompted to sign in again. Anything else (network errors, 5xx, a refused
     * client secret) leaves the session alone for the next attempt: clearing on
     * "invalid client secret" is what signed every Windows user out daily.
     *
     * Called at startup and then on a timer for the life of the process (see
     * main.kt), so a session left open past the token's lifetime stays signed in.
     * [refreshMutex] keeps two overlapping calls from both spending the same
     * refresh token, since Twitch may rotate it on use.
     */
    suspend fun refreshIfNeeded(
        http: HttpClient,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
        force: Boolean = false,
    ) = refreshMutex.withLock {
        val current = loadTokens() ?: return@withLock
        val refresh = current.refreshToken ?: return@withLock
        if (current.expiresAtEpochSeconds <= 0) return@withLock
        // `force` is for a 401: Twitch dropped the token early, so the expiry on file is wrong.
        if (!force && nowEpochSeconds < current.expiresAtEpochSeconds - REFRESH_LEEWAY_SECONDS) return@withLock
        runCatching { DeviceAuth.refreshToken(http, refresh) }
            .onSuccess { fresh ->
                saveTokens(
                    accessToken = fresh.accessToken,
                    refreshToken = fresh.refreshToken ?: refresh,
                    expiresAtEpochSeconds = nowEpochSeconds + fresh.expiresInSeconds,
                    userId = current.userId,
                    login = current.login,
                )
            }
            .onFailure { e -> if (e is TokenRefreshException && e.revoked) clearTokens() }
        Unit
    }

    private val refreshMutex = Mutex()

    data class StoredTokensResult(
        val accessToken: String,
        val refreshToken: String?,
        val expiresAtEpochSeconds: Long,
        val userId: String?,
        val login: String?,
    )

    // ---- Encryption helpers --------------------------------------------------

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val key = machineKey
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext)
        // Layout: [12-byte IV][ciphertext+tag] — self-describing, no extra metadata needed.
        return iv + ciphertext
    }

    /**
     * Decrypts with [machineKey], then with the seed file's key when there is one.
     * Windows once read MachineGuid by launching `reg.exe`; where that was blocked
     * (policy, AppLocker, antivirus) the tokens were sealed with the seed file
     * instead, and the registry API now reads the real MachineGuid on those same
     * machines. Trying both keeps everyone signed in whichever key sealed them.
     */
    private fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 12) { "Encrypted token blob too short" }
        val iv = blob.copyOfRange(0, 12)
        val ciphertext = blob.copyOfRange(12, blob.size)
        var failure: Exception? = null
        for (key in listOfNotNull(machineKey, seedFileKey?.takeIf { it != machineKey })) {
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                return cipher.doFinal(ciphertext)
            } catch (e: Exception) {
                failure = e
            }
        }
        throw failure ?: IllegalStateException("No key to decrypt with")
    }

    /**
     * Windows' MachineGuid, the token key's seed; null elsewhere (the seed file is
     * used instead). Read through the registry API: launching `reg.exe` for it cost
     * a process start (plus antivirus) before the first window on every launch.
     * The 64-bit view, as `reg.exe` from this 64-bit app saw it, so the key and every
     * saved session stay exactly the same; `reg.exe` stays as a fallback.
     */
    private fun readMachineGuid(): String? {
        if (HostOs.current != HostOs.WINDOWS) return null
        return readMachineGuidFromRegistry() ?: readMachineGuidWithRegExe()
    }

    private fun readMachineGuidFromRegistry(): String? = runCatching {
        com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(
            com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE,
            "SOFTWARE\\Microsoft\\Cryptography",
            "MachineGuid",
            com.sun.jna.platform.win32.WinNT.KEY_WOW64_64KEY,
        )?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun readMachineGuidWithRegExe(): String? = runCatching {
        val process = ProcessBuilder(
            "reg", "query", "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid"
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        Regex("MachineGuid\\s+REG_SZ\\s+(\\S+)").find(output)?.groupValues?.get(1)
    }.getOrNull()

    private fun readOrCreateKeySeedFile(): String {
        if (keyFile.exists()) return runCatching { keyFile.readText().trim() }.getOrElse { generateAndPersistSeed() }
        return generateAndPersistSeed()
    }

    private fun generateAndPersistSeed(): String {
        val seed = Base64.getEncoder().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        runCatching {
            appDataDir.mkdirs()
            AtomicFile.writeTextAtomically(keyFile, seed)
            restrictToOwner(keyFile)
        }
        return seed
    }

    /**
     * Best-effort owner-only restriction on sensitive key material. On POSIX
     * this becomes `chmod 600`; on Windows the `File` permission bits are a
     * no-op for ACLs (the real protection remains the AES-GCM envelope), so this
     * is defence-in-depth, not the primary control. Never throws.
     */
    private fun restrictToOwner(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        }
    }
}

/** Refresh the access token this many seconds before its declared expiry. */
private const val REFRESH_LEEWAY_SECONDS = 300L

/** Lenient string -> enum: anything unrecognized (or null/legacy-missing) falls back to OFF. */
internal fun parseUpscalingMode(raw: String?): UpscalingMode =
    UpscalingMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UpscalingMode.OFF

/** Lenient string -> enum: anything unrecognized (or null/legacy-missing) falls back to VLC. */
internal fun parsePlaybackBackend(raw: String?): PlaybackBackend =
    PlaybackBackend.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PlaybackBackend.VLC

/**
 * Bumped when an RTX Video default changes in a way existing installs should get too.
 * 1: Super Resolution off by default (it looked over-exposed on some SDR displays).
 */
internal const val RTX_DEFAULTS_VERSION = 1

/** Super Resolution as saved, switched off once for a file written before [RTX_DEFAULTS_VERSION]. */
internal fun rtxSuperResolutionAfterReset(saved: Boolean, fileVersion: Int): Boolean =
    saved && fileVersion >= RTX_DEFAULTS_VERSION
