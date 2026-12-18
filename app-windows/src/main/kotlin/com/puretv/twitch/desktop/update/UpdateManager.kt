package com.puretv.twitch.desktop.update

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.AppBuildConfig
import com.puretv.twitch.desktop.platform.AppDirs
import com.puretv.twitch.desktop.platform.HostOs
import com.puretv.twitch.desktop.platform.Sandbox
import com.puretv.twitch.desktop.platform.openInBrowser
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * SECTION 09 — in-app auto-updater over GitHub Releases (notify + one-click).
 *
 * Koin singleton so the update banner (App) and Settings observe one [state].
 *
 * Networking uses the JDK [HttpClient], deliberately NOT the shared Twitch Ktor
 * client: that client injects a Twitch `Authorization` header, which `api.github.com`
 * would reject with 401. This client is unauthenticated and sends only the
 * `Accept`/`User-Agent` GitHub expects.
 *
 * Self-update is gated to PACKAGED builds (jpackage sets
 * `compose.application.resources.dir`); a `gradle run` dev session never nags or
 * tries to msiexec over itself.
 */
class UpdateManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    // Built on first use (a check runs in the background): building the JDK client cost
    // 106 to 170 ms on the UI thread while the first window was being shown.
    private val http by lazy {
        HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        // Force HTTP/1.1. The JDK client defaults to HTTP/2, and GitHub's API +
        // asset CDN recycle h2 connections aggressively (GOAWAY). The client will
        // reuse a pooled connection the server has already half-closed and throw
        // IOException ("GOAWAY received" / "EOF reached") on the NEXT request —
        // the root cause of "the first download attempt errors, a retry works".
        // HTTP/1.1 avoids the stale-h2-connection failure mode entirely; the
        // retry below handles any remaining transient blips.
        .version(HttpClient.Version.HTTP_1_1)
        // A GitHub release asset URL (browser_download_url) does NOT serve the
        // file: it 302-redirects to a short-lived signed release-assets.github
        // usercontent.com URL. The JDK HttpClient defaults to Redirect.NEVER,
        // so without this the download aborts on the 302 with
        // "Download failed (HTTP 302)". NORMAL follows the HTTPS->HTTPS redirect
        // while still refusing any HTTPS->HTTP downgrade.
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String get() = AppBuildConfig.VERSION

    /**
     * True only on Windows, where the updater downloads, verifies and runs the installer
     * itself. Elsewhere an update is announced and opens the release page.
     */
    val canSelfInstall: Boolean = HostOs.current == HostOs.WINDOWS

    private val isPackaged: Boolean =
        System.getProperty("compose.application.resources.dir") != null

    /**
     * Checks GitHub for a newer release. [force] bypasses the packaged-build gate
     * (used by the manual "Check for updates" button so it works in dev too).
     * Any failure (offline, rate-limited, no asset) leaves state at [UpdateState.Idle].
     */
    fun checkForUpdates(force: Boolean = false) {
        // A Flatpak is updated by the software centre; the release page's installers are not for it.
        if (Sandbox.isFlatpak) return
        if (!isPackaged && !force) return
        scope.launch {
            val failedVersion = consumeFailedInstallVersion()
            val info = runCatching { fetchLatest() }.getOrNull()
            _state.value = when {
                info == null || !Semver.isNewer(AppBuildConfig.VERSION, info.version) -> UpdateState.Idle
                // The last attempt at this exact update rolled back. Say so once,
                // rather than offering it again as if nothing happened; Retry
                // re-checks and brings the Update button back.
                failedVersion == info.version -> {
                    updateLog("previous install of ${info.version} did not finish")
                    UpdateState.Error(INSTALL_DID_NOT_FINISH, resolveReleaseUrl(info.htmlUrl))
                }
                else -> UpdateState.Available(info)
            }
        }
    }

    private suspend fun fetchLatest(): UpdateInfo? = withContext(Dispatchers.IO) {
        // LIST releases (newest page) rather than /releases/latest. Windows, Android,
        // and TV publish from the same repo and share GitHub's single "Latest"
        // pointer: a newer APK-only TV/Android release makes /releases/latest resolve
        // to a release with no Windows installer, silently killing desktop
        // auto-update. We instead pick the newest PUBLISHED release that actually
        // carries an installer (see latestInstallerRelease), so a mis-flagged sibling
        // release on another channel can't hijack the updater. per_page=100 (one page,
        // no pagination) keeps it robust against a burst of non-Windows releases.
        val url = "https://api.github.com/repos/${AppBuildConfig.GITHUB_OWNER}/${AppBuildConfig.GITHUB_REPO}/releases?per_page=100"
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "PureTV-Updater")
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build()
        val response = withUpdateRetry {
            val r = http.send(request, HttpResponse.BodyHandlers.ofString())
            // 5xx is a transient GitHub hiccup worth retrying; 4xx (e.g. rate
            // limit) is not and falls through to the null-handling below.
            if (r.statusCode() in 500..599) throw TransientUpdateException("GitHub API ${r.statusCode()}")
            r
        }
        if (response.statusCode() != 200) return@withContext null
        // Unauthenticated list-releases never returns drafts; latestInstallerRelease
        // still filters draft/prerelease defensively and requires an installer asset.
        val releases = json.decodeFromString(ListSerializer(GithubRelease.serializer()), response.body())
        val os = HostOs.current
        val arch = System.getProperty("os.arch", "")
        val release = latestInstallerRelease(releases, os, arch) ?: return@withContext null
        val asset = release.installerAsset(os, arch) ?: return@withContext null
        UpdateInfo(
            version = release.tag_name,
            downloadUrl = asset.browser_download_url,
            sizeBytes = asset.size,
            // Friendly changelog (from CHANGELOG.md via the release body); the
            // banner shows its first line. Falls back to the release name/tag.
            notes = release.body.trim().ifBlank { release.name.ifBlank { release.tag_name } },
            htmlUrl = release.html_url,
            signatureUrl = release.signatureAsset(asset)?.browser_download_url,
        )
    }

    /**
     * Downloads [info]'s installer with progress, then hands off to a detached
     * script that waits for this process to exit, runs the installer (per-user →
     * no UAC), and relaunches. Quits the app so the in-place upgrade can replace
     * locked files.
     */
    fun downloadAndInstall(info: UpdateInfo, exitApplication: () -> Unit) {
        if (!canSelfInstall) {
            // macOS and Linux: the new .dmg or .deb is installed by the viewer (a
            // package manager or a drag to Applications), so the update opens its page.
            openInBrowser(resolveReleaseUrl(info.htmlUrl))
            return
        }
        scope.launch {
            runCatching {
                // Anti-rollback (audit F2): refuse to install a version that is not
                // strictly newer than the running one — even a validly-signed older
                // build. Ed25519 signing prevents forgery but NOT replay of a
                // genuinely-signed, known-vulnerable old artifact. checkForUpdates
                // only gates the banner; this gates the actual install.
                if (!Semver.isNewer(AppBuildConfig.VERSION, info.version)) {
                    error("Refusing to install ${info.version}: not newer than the current ${AppBuildConfig.VERSION}.")
                }
                updateLog("=== apply ${AppBuildConfig.VERSION} -> ${info.version}  url=${info.downloadUrl} ===")
                _state.value = UpdateState.Downloading(0f)
                val installer = downloadAndVerify(info)
                launchInstaller(installer, info.version)
                updateLog("installer launched; exiting app to apply")
            }.onSuccess {
                SwingUtilities.invokeLater { exitApplication() }
            }.onFailure { e ->
                updateLog("apply FAILED: ${e.message}")
                _state.value = UpdateState.Error(e.message ?: tr(Str.UpdateFailedShort), resolveReleaseUrl(info.htmlUrl))
            }
        }
    }

    private suspend fun downloadInstaller(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        // Reject artifacts hosted anywhere but GitHub before fetching a byte
        // (audit F3). Signature verification is the decisive control, but this
        // removes the cheapest backstop being bypassed by a substituted URL.
        requireTrustedAssetHost(info.downloadUrl)
        // Audit P0-7 (TOCTOU): use a fresh, RANDOM per-run directory instead of
        // the predictable %TEMP%\PureTV-update. The old fixed path let a local
        // process pre-plant or swap the installer/scripts between verify and
        // execute. A random name (plus owner-default ACL) makes the path
        // unguessable so it can't be staged ahead of time.
        val dir = java.nio.file.Files.createTempDirectory("PureTV-update-").toFile()
        runCatching { hardenDirOwnerOnly(dir) }
        val ext = if (info.downloadUrl.endsWith(".exe", ignoreCase = true)) "exe" else "msi"
        val target = File(dir, "PureTV-${info.version}.$ext")

        // Retry the whole download: a stale connection, reset, or truncation
        // throws a transient error and we re-attempt from scratch (the file is
        // re-opened/truncated each time) instead of erroring out to the user.
        withUpdateRetry {
            val request = HttpRequest.newBuilder(URI.create(info.downloadUrl))
                .header("User-Agent", "PureTV-Updater")
                // Bounds connect + time-to-first-byte so a hung start fails into
                // a retry rather than hanging the download forever.
                .timeout(Duration.ofMinutes(5))
                .GET()
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            if (response.statusCode() !in 200..299) {
                throw TransientUpdateException("Download failed (HTTP ${response.statusCode()})")
            }

            response.body().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        if (info.sizeBytes > 0) {
                            _state.value = UpdateState.Downloading((total.toFloat() / info.sizeBytes).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (info.sizeBytes > 0 && target.length() != info.sizeBytes) {
                throw TransientUpdateException("Download incomplete (${target.length()}/${info.sizeBytes} bytes)")
            }
            target
        }
    }

    /**
     * Downloads the installer and verifies it against the embedded publisher key
     * before it is allowed to execute. Fail-closed: returns only a verified file.
     *
     * Crucially, it distinguishes a signature MISMATCH (the crypto ran and the
     * bytes didn't validate — almost always a corrupted/truncated download) from
     * an Errored verify (the runtime can't do Ed25519 / malformed inputs). A
     * mismatch is RETRIED with a fresh download once (self-healing the most common
     * real cause); an Errored is NOT retried (re-downloading can't fix a runtime
     * problem) and surfaces a distinct, reportable message. Every step is written
     * to %APPDATA%/PureTwitch/update.log so a failure is diagnosable, not a mystery.
     */
    private suspend fun downloadAndVerify(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        // Preconditions a re-download can't fix — fail fast with a clear message.
        if (!UpdateSigning.isConfigured) {
            updateLog("no signing key embedded in this build")
            error("This build can't verify updates (no signing key configured).")
        }
        val signatureUrl = info.signatureUrl ?: run {
            updateLog("release ${info.version} has no .sig asset")
            error("This release isn't signed, so it can't be verified.")
        }

        var lastReason = "signature did not match"
        repeat(2) { attempt ->
            val installer = downloadInstaller(info)
            val signatureBase64 = downloadText(signatureUrl)
            // Stream the installer into the digest (for the log) and the verifier; never
            // materialize the whole ~170MB file as one heap ByteArray. Doing so, on top of
            // Ed25519's own internal buffering, OOM'd the player's 1GB heap mid-update.
            updateLog("attempt ${attempt + 1}: installer=${installer.length()}B expected=${info.sizeBytes}B sha256=${sha256HexOfFile(installer)} sigChars=${signatureBase64.trim().length}")
            when (val result = UpdateSignatureVerifier.verify(installer, signatureBase64, UpdateSigning.PUBLIC_KEY_BASE64)) {
                UpdateSignatureVerifier.VerifyResult.Valid -> {
                    updateLog("attempt ${attempt + 1}: signature VALID")
                    return@withContext installer
                }
                UpdateSignatureVerifier.VerifyResult.Invalid -> {
                    lastReason = "signature did not match (the download looks corrupted or incomplete)"
                    updateLog("attempt ${attempt + 1}: signature INVALID — ${if (attempt == 0) "re-downloading" else "giving up"}")
                    installer.delete()
                    // loop: one fresh download + re-verify
                }
                is UpdateSignatureVerifier.VerifyResult.Errored -> {
                    updateLog("attempt ${attempt + 1}: verification ERRORED — ${result.reason}")
                    installer.delete()
                    error("Update verification couldn't run on this PC (${result.reason}). This is an app/runtime problem, not a bad download. Please report it with %APPDATA%\\PureTwitch\\update.log.")
                }
            }
        }
        error("Update signature check FAILED even after re-downloading: $lastReason. Details in %APPDATA%\\PureTwitch\\update.log.")
    }

    private fun sha256HexOfFile(file: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Append a timestamped line to %APPDATA%/PureTwitch/update.log. Never throws —
     *  diagnostics must not break the updater. This is the cure for "it just fails":
     *  the next failure records exactly which step + why. */
    private fun updateLog(message: String) {
        runCatching {
            dataDir.mkdirs()
            File(dataDir, "update.log").appendText("${java.time.Instant.now()} [v${AppBuildConfig.VERSION}] $message\n")
        }
    }

    private val dataDir: File
        get() = AppDirs.data

    /** Written by the update script when Setup failed; holds the version it tried. */
    private val failedInstallMarker: File get() = File(dataDir, "update-failed.txt")

    /** Reads and clears the failed-install marker. Never throws. */
    private fun consumeFailedInstallVersion(): String? = runCatching {
        val marker = failedInstallMarker
        if (!marker.exists()) return@runCatching null
        marker.readText().trim().also { marker.delete() }.ifBlank { null }
    }.getOrNull()

    private suspend fun downloadText(url: String): String = withUpdateRetry {
        requireTrustedAssetHost(url)
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("User-Agent", "PureTV-Updater")
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        // Transient so a stale-connection blip on the signature fetch (right
        // after the big download) retries instead of failing the whole update.
        if (response.statusCode() !in 200..299) {
            throw TransientUpdateException("Signature download failed (HTTP ${response.statusCode()})")
        }
        response.body()
    }

    private fun launchInstaller(installer: File, targetVersion: String) {
        val exe = resolveAppExecutable()
        val batFile = File(installer.parentFile, "apply-update.bat")
        val vbsFile = File(installer.parentFile, "apply-update.vbs")
        val scripts = buildUpdateScripts(
            installerPath = installer.absolutePath,
            isMsi = installer.extension.equals("msi", ignoreCase = true),
            appExePath = exe,
            batPath = batFile.absolutePath,
            // The launcher .exe hosts the JVM in-process, so our own PID is the
            // process holding the app's files. The script waits for it to exit
            // (and force-closes it if it lingers) before installing.
            appPid = ProcessHandle.current().pid(),
            targetVersion = targetVersion,
            updateLogPath = File(dataDir, "update.log").absolutePath,
            failureMarkerPath = failedInstallMarker.absolutePath,
        )
        batFile.writeText(scripts.bat)
        vbsFile.writeText(scripts.vbs)
        // wscript.exe is the WINDOWLESS script host; the .vbs runs the .bat with a
        // hidden window, so applying an update never flashes — or leaves open — a
        // console window. ProcessBuilder uses a fixed arg array (no shell).
        ProcessBuilder("wscript.exe", vbsFile.absolutePath).start()
    }

    /**
     * Resolves the running app's launcher .exe so the post-update batch can
     * relaunch it. The previous build relied solely on
     * `ProcessHandle.current().command()` — a JDK `Optional` that comes back
     * *empty* on some JVMs/launchers. When empty, no relaunch line was written,
     * so the app silently shut down after every update and never reopened.
     *
     * Resolution order, most-reliable first:
     *   1. `jpackage.app-path` — set by jpackage launchers (JDK 18+) to the exe's
     *      absolute path. Stable across the in-place upgrade.
     *   2. Derived from the packaged layout: `compose.application.resources.dir`
     *      points at `<install>\app\resources`, so the launcher sits two levels
     *      up as `<install>\$LAUNCHER_EXE_NAME`. JDK-version independent.
     *   3. `ProcessHandle.current().command()` — last-ditch fallback for dev.
     */
    private fun resolveAppExecutable(): String? {
        System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { return it }
        System.getProperty("compose.application.resources.dir")?.let { res ->
            val install = File(res).parentFile?.parentFile
            val launcher = install?.let { File(it, LAUNCHER_EXE_NAME) }
            if (launcher != null && launcher.exists()) return launcher.absolutePath
        }
        return ProcessHandle.current().info().command().orElse(null)
    }

    private fun requireTrustedAssetHost(url: String) {
        require(isTrustedGithubAssetHost(url)) {
            "Refusing to fetch update artifact from an untrusted host: $url"
        }
    }

    /**
     * Best-effort owner-only restriction on the update staging dir. On Windows
     * uses the NIO ACL view to grant only the file owner; failures are swallowed
     * (the random unguessable name remains the primary defence). Never throws.
     */
    private fun hardenDirOwnerOnly(dir: File) {
        val path = dir.toPath()
        val aclView = java.nio.file.Files.getFileAttributeView(path, java.nio.file.attribute.AclFileAttributeView::class.java)
        if (aclView != null) {
            val owner = java.nio.file.Files.getOwner(path)
            val entry = java.nio.file.attribute.AclEntry.newBuilder()
                .setType(java.nio.file.attribute.AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission::class.java))
                .build()
            aclView.acl = listOf(entry)
        } else {
            dir.setReadable(false, false); dir.setReadable(true, true)
            dir.setWritable(false, false); dir.setWritable(true, true)
        }
    }

    private companion object {
        /** jpackage launcher name — derives from build.gradle.kts `packageName`. */
        const val LAUNCHER_EXE_NAME = "PureTV for Twitch.exe"

        const val INSTALL_DID_NOT_FINISH =
            "the install didn't finish. Retry, and let PureTV reopen by itself when it's done."
    }
}

/**
 * The URL the "Open download page" recovery button opens when an update fails.
 * Prefers the release's own page ([UpdateInfo.htmlUrl]); if that is blank, falls
 * back to the repo's latest-release page so the button always has a valid target.
 */
internal fun resolveReleaseUrl(htmlUrl: String): String =
    htmlUrl.ifBlank { "https://github.com/${AppBuildConfig.GITHUB_OWNER}/${AppBuildConfig.GITHUB_REPO}/releases/latest" }

/**
 * True only if [url] is an HTTPS URL whose host is a GitHub-controlled domain
 * that serves release assets (audit F3). Release `browser_download_url`s
 * 302-redirect from `github.com` to `*.githubusercontent.com`, so both are
 * allowed. The scheme MUST be https — otherwise `http://github.com/...` would
 * pass the host check and the installer/signature would be fetched in cleartext
 * (the host-only check relied on GitHub's JSON always returning https).
 */
internal fun isTrustedGithubAssetHost(url: String): Boolean {
    val uri = runCatching { URI.create(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase().orEmpty()
    if (host.isBlank()) return false
    return host == "github.com" || host.endsWith(".github.com") ||
        host == "githubusercontent.com" || host.endsWith(".githubusercontent.com")
}

/** Installer runs before the update script gives up and reopens the old version. */
private const val INSTALL_ATTEMPTS = 2

/** The two scripts the updater drops next to the installer. */
internal data class UpdateScripts(val bat: String, val vbs: String)

/**
 * Builds the detached self-update scripts.
 *
 * The .bat first WAITS FOR EVERY APP PROCESS TO FULLY EXIT, then runs the
 * installer with its progress window, validates its exit code and launcher
 * config, relaunches the app only after those gates pass, then exits. A failed
 * install is retried once; if it still fails, the script logs it, leaves
 * [failureMarkerPath] for the app to report, and reopens the old version. The .vbs runs that .bat through a
 * HIDDEN window (style 0) via WScript.Shell, so the update never shows — or
 * leaves open — a console window. (The old `cmd /c start "" /min <bat>` left a
 * prompt window sitting open.)
 *
 * Why the explicit process wait ([appPid]): `exitApplication()` stops the Compose
 * UI but does NOT guarantee the JVM process has terminated — the local stream
 * proxy and VLC keep non-daemon threads alive, so the launcher process (which
 * hosts the JVM in-process and holds a lock on every jar + runtime DLL) can
 * outlive the window by several seconds. The Inno installer's `[InstallDelete]`
 * wipes and re-copies `{app}\app`; if that runs while those files are still
 * locked, the copy is skipped and the app is left WITHOUT its launcher `.cfg`,
 * so it won't start until a manual reinstall. A fixed sleep raced this and lost.
 * We poll the PID for a short grace period, then force-close it as a last resort
 * (no `/T`: the tree would include this very script), guaranteeing the files are
 * unlocked before the in-place upgrade touches them.
 *
 * Built with string concatenation (not templates) and launched via
 * [ProcessBuilder] with a fixed arg array — no shell, no interpolated command.
 */
internal fun buildUpdateScripts(
    installerPath: String,
    isMsi: Boolean,
    appExePath: String?,
    batPath: String,
    appPid: Long,
    targetVersion: String = "",
    updateLogPath: String? = null,
    failureMarkerPath: String? = null,
): UpdateScripts {
    val lines = mutableListOf<String>()
    lines += "@echo off"
    lines += "set \"APPPID=" + appPid + "\""
    // Wait up to ~10s for the app process to close on its own so its files unlock.
    lines += "for /l %%i in (1,1,10) do ("
    lines += "  tasklist /fi \"PID eq %APPPID%\" 2>nul | find \"%APPPID%\" >nul || goto puretv_app_closed"
    lines += "  ping 127.0.0.1 -n 2 >nul"
    lines += ")"
    // Still alive (lingering non-daemon threads) — force it so files unlock.
    lines += "taskkill /f /pid %APPPID% >nul 2>&1"
    lines += "ping 127.0.0.1 -n 3 >nul"
    lines += ":puretv_app_closed"
    // jpackage uses a launcher plus a JVM-host process with the same image name.
    // ProcessHandle.current() identifies only one of them. Kill every remaining
    // sibling and poll until all handles are gone before touching the install.
    lines += "taskkill /f /im \"PureTV for Twitch.exe\" >nul 2>&1"
    lines += "for /l %%i in (1,1,10) do ("
    lines += "  tasklist /fi \"IMAGENAME eq PureTV for Twitch.exe\" 2>nul | find /i \"PureTV for Twitch.exe\" >nul || goto puretv_all_closed"
    lines += "  ping 127.0.0.1 -n 2 >nul"
    lines += "  taskkill /f /im \"PureTV for Twitch.exe\" >nul 2>&1"
    lines += ")"
    lines += ":puretv_all_closed"
    // ~2s settle so the OS fully releases file handles after the processes die.
    lines += "ping 127.0.0.1 -n 3 >nul"
    // One log per attempt, so a retry never overwrites the log that explains why
    // the first attempt failed.
    val installerLog = "$installerPath.install-%ATTEMPT%.log"
    lines += "set \"ATTEMPT=0\""
    lines += ":puretv_install"
    lines += "set /a ATTEMPT+=1"
    // /SILENT, not /VERYSILENT: Setup shows its progress window. Fully silent, the
    // app just vanished for ~20s, so people reopened it mid-install, which locked
    // the jars Setup was replacing and rolled the update back.
    lines += if (isMsi) {
        "msiexec /i \"" + installerPath + "\" /passive /norestart /l*v \"" + installerLog + "\""
    } else {
        "\"" + installerPath + "\" /SILENT /SUPPRESSMSGBOXES /NORESTART /LOG=\"" + installerLog + "\""
    }
    lines += "set \"INSTALL_EXIT=%ERRORLEVEL%\""
    lines += "if \"%INSTALL_EXIT%\"==\"0\" goto puretv_installed"
    // A failed Setup rolls back, leaving the old version intact. Close PureTV
    // again and retry once, since the usual cause is the app reopened mid-copy.
    lines += "if %ATTEMPT% GEQ $INSTALL_ATTEMPTS goto puretv_install_failed"
    lines += "taskkill /f /im \"PureTV for Twitch.exe\" >nul 2>&1"
    lines += "ping 127.0.0.1 -n 4 >nul"
    lines += "goto puretv_install"
    lines += ":puretv_install_failed"
    if (updateLogPath != null) {
        lines += ">>\"" + updateLogPath + "\" echo %DATE% %TIME% [updater] install of " + targetVersion +
            " failed with exit %INSTALL_EXIT% after %ATTEMPT% attempts, see " + installerLog
    }
    // Tells the reopened app the update did not land, so it says so instead of
    // silently offering the same update again.
    if (failureMarkerPath != null) {
        lines += ">\"" + failureMarkerPath + "\" echo " + targetVersion
    }
    // Never leave the user with no app: reopen the old version unless they
    // already have.
    if (appExePath != null) {
        lines += "tasklist /fi \"IMAGENAME eq PureTV for Twitch.exe\" 2>nul | find /i \"PureTV for Twitch.exe\" >nul || start \"\" \"" + appExePath + "\""
    }
    lines += "exit /b %INSTALL_EXIT%"
    lines += ":puretv_installed"
    if (appExePath != null) {
        val separator = maxOf(appExePath.lastIndexOf('\\'), appExePath.lastIndexOf('/'))
        val installDir = if (separator >= 0) appExePath.substring(0, separator) else "."
        val launcherConfig = "$installDir\\app\\PureTV for Twitch.cfg"
        lines += "if not exist \"" + launcherConfig + "\" exit /b 2"
        lines += "start \"\" \"" + appExePath + "\""
    }
    lines += "exit /b 0"
    val bat = lines.joinToString("\r\n") + "\r\n"

    // VBScript escapes a literal double-quote as a doubled double-quote.
    val escapedBat = batPath.replace("\"", "\"\"")
    val vbs = "CreateObject(\"WScript.Shell\").Run \"cmd /c \"\"" + escapedBat + "\"\"\", 0, False"
    return UpdateScripts(bat = bat, vbs = vbs)
}
