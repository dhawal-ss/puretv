package com.puretv.twitch.core.support

import io.ktor.http.encodeURLParameter

/**
 * "Report a problem": what a bug report needs, as text the viewer copies and a link that
 * opens a new GitHub issue with the short fields already filled in. Nothing is sent by
 * PureTV: the link only opens the page in the viewer's browser, and the details go to the
 * clipboard for the viewer to paste (a long report does not fit in a link).
 *
 * The details are scrubbed of anything that looks like a token, a code or a signed
 * playback URL, as a backstop for lines that quote one.
 */
class ProblemReport(
    /** "Desktop", "Android" or "TV". */
    val app: String,
    val version: String,
    /** The OS line: "Windows 11 10.0.26300 (amd64)", "Android 15, Pixel 8". */
    val platform: String,
    /** The player engine or backend, when there is a choice. */
    val engine: String? = null,
    /** App-specific sections: name to value. */
    val sections: List<Pair<String, String>> = emptyList(),
) {
    /** The report to paste into the issue. */
    fun text(): String {
        val full = Redaction.scrub(
            buildString {
                appendLine("PureTV problem report")
                appendLine("App: $app $version")
                appendLine("Platform: $platform")
                engine?.let { appendLine("Player: $it") }
                for ((name, value) in sections) {
                    appendLine()
                    appendLine("== $name")
                    appendLine(value.trimEnd())
                }
            },
        )
        return capped(full)
    }

    /** New-issue page with the form's short fields filled in; the long report is pasted from the clipboard. */
    fun issueUrl(): String = buildString {
        append(ISSUES_NEW)
        append("?template=").append(TEMPLATE)
        field("app", app)
        field("version", version)
        field("platform", platform)
        engine?.let { field("engine", it) }
    }

    private fun StringBuilder.field(name: String, value: String) {
        // Short fields only: a link longer than a few thousand characters is refused by some browsers.
        append('&').append(name).append('=').append(Redaction.scrub(value).take(MAX_FIELD).encodeURLParameter())
    }

    companion object {
        const val ISSUES_NEW = "https://github.com/dhawal-ss/puretv/issues/new"
        const val TEMPLATE = "bug_report.yml"
        private const val MAX_FIELD = 120

        /** GitHub refuses an issue body over 65,536 characters; stay well inside it, keeping both ends. */
        const val MAX_TEXT = 30_000

        internal fun capped(text: String): String {
            if (text.length <= MAX_TEXT) return text
            val half = MAX_TEXT / 2
            return text.take(half) + "\n\n[...${text.length - MAX_TEXT} characters left out...]\n\n" + text.takeLast(half)
        }
    }
}

/** Blanks what must never leave the machine in a pasted report. */
object Redaction {
    private val SECRET_PARAMS = Regex(
        """(?i)\b(token|sig|signature|access_token|refresh_token|client_secret|oauth|device_code|user_code|code)=([^&\s"']+)""",
    )
    private val BEARER = Regex("""(?i)(bearer|oauth)\s+[a-z0-9]{10,}""")

    // The same names as JSON (`"access_token":"..."`) or a quoted attribute (`TOKEN="..."`), which
    // the pattern above does not reach because the value starts with a quote.
    private val QUOTED_SECRET = Regex(
        """(?i)("?[a-z0-9_-]*(?:token|signature|secret|device_code|user_code|session)[a-z0-9_-]*"?\s*[:=]\s*)"[^"]*"""",
    )

    // Twitch playback URLs carry signed tokens in the query; drop the whole query.
    private val SIGNED_URL = Regex("""(https?://[^\s"'?]*ttvnw\.net[^\s"'?]*)\?[^\s"']*""")

    fun scrub(text: String): String =
        text.replace(SIGNED_URL) { it.groupValues[1] + "?<removed>" }
            .replace(QUOTED_SECRET) { it.groupValues[1] + "\"<removed>\"" }
            .replace(SECRET_PARAMS) { "${it.groupValues[1]}=<removed>" }
            .replace(BEARER) { "${it.groupValues[1]} <removed>" }
}
