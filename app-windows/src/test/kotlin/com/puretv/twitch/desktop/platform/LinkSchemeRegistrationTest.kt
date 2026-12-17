package com.puretv.twitch.desktop.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The packaging registers puretv:// with each OS, and only that scheme: twitch.tv web
 * links must stay the browser's. The scripts cannot run here (Inno Setup, dpkg, a Mac),
 * so this reads them.
 */
class LinkSchemeRegistrationTest {
    private fun read(path: String) = File(path).readText()

    @Test
    fun theWindowsInstallerRegistersTheSchemeForTheInstalledExeAndRemovesIt() {
        val iss = read("installer/puretv.iss")
        val exe = Regex("#define MyAppExe \"([^\"]+)\"").find(iss)!!.groupValues[1]
        assertEquals("PureTV for Twitch.exe", exe)
        val lines = iss.lines().filter { it.startsWith("Root: HKCU; Subkey: \"Software\\Classes\\puretv") }
        assertTrue(lines.any { "ValueName: \"URL Protocol\"" in it })
        assertTrue(lines.any { "uninsdeletekey" in it && it.contains("Subkey: \"Software\\Classes\\puretv\";") })
        val command = lines.single { "shell\\open\\command" in it }
        assertTrue("ValueData: \"\"\"{app}\\{#MyAppExe}\"\" \"\"%1\"\"\"" in command, command)
        assertFalse(Regex("""Classes\\(https?|twitch)\b""").containsMatchIn(iss))
    }

    @Test
    fun theLinuxEntryHandlesOnlyTheSchemeAndTakesTheLink() {
        val script = read("packaging/linux/finish-deb.sh")
        assertTrue("echo \"MimeType=x-scheme-handler/puretv;\"" in script)
        assertTrue("s/\$/ %u/" in script, "Exec must take the link as %u")
        assertFalse("x-scheme-handler/http" in script)
    }

    @Test
    fun theMacBundleDeclaresOnlyTheScheme() {
        val gradle = read("build.gradle.kts")
        val schemes = Regex("<key>CFBundleURLSchemes</key>\\s*<array>(.*?)</array>", RegexOption.DOT_MATCHES_ALL)
            .find(gradle)!!.groupValues[1]
        assertEquals(listOf("puretv"), Regex("<string>([^<]+)</string>").findAll(schemes).map { it.groupValues[1] }.toList())
    }

    @Test
    fun aLinkFromMacOsTakesTheSecondLaunchPath() {
        val request = LaunchArgs.request(arrayOf("puretv://channel/forsen"))
        assertEquals("link:puretv://channel/forsen", request)
        assertTrue(LaunchArgs.linkFromRequest(request) != null)
    }
}
