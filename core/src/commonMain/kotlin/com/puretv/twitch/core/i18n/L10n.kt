package com.puretv.twitch.core.i18n

/**
 * The current UI language and the lookups behind [tr] and [trn].
 *
 * Each app installs a [source] backed by its own observable state (a Compose
 * `mutableStateOf` on all three). That is what makes a language change apply at
 * once: reading snapshot state during composition is tracked even from plain
 * helper functions, so a formatter that calls [tr] deep inside a composable
 * recomposes with everything else, and no screen needs a CompositionLocal threaded
 * through to it. Code off the UI thread (notifications, failure messages built in
 * a view model) just reads the latest value.
 *
 * Until an app installs a source the language is English, which keeps unit tests
 * independent of the machine's locale.
 */
object L10n {
    @Volatile
    private var source: () -> AppLanguage = { AppLanguage.ENGLISH }

    fun install(source: () -> AppLanguage) {
        this.source = source
    }

    val language: AppLanguage get() = source()

    /** The text for [key] in [language], falling back to English for a missing entry. */
    fun raw(key: Str, language: AppLanguage = this.language): String =
        if (language == AppLanguage.ENGLISH) key.en else Catalogues.of(language)[key.name] ?: key.en
}

/** [key] in the current language with each `{name}` replaced from [args]. */
fun tr(key: Str, vararg args: Pair<String, Any?>): String = trIn(L10n.language, key, *args)

/**
 * The plural form of [key] for [count] in the current language. `{count}` is filled
 * with the locale-formatted number unless [args] supplies its own (for a compact
 * "12.3K" for example).
 */
fun trn(key: Str, count: Long, vararg args: Pair<String, Any?>): String = trnIn(L10n.language, key, count, *args)

fun trn(key: Str, count: Int, vararg args: Pair<String, Any?>): String = trn(key, count.toLong(), *args)

fun trIn(language: AppLanguage, key: Str, vararg args: Pair<String, Any?>): String {
    val text = L10n.raw(key, language)
    // A plural key looked up without a count reads as its "other" form rather than
    // showing both halves joined by the separator.
    val form = if (key.plural) text.substringAfter(PLURAL_SEPARATOR).trim() else text
    return interpolate(form, language, args)
}

fun trnIn(language: AppLanguage, key: Str, count: Long, vararg args: Pair<String, Any?>): String {
    val forms = L10n.raw(key, language).split(PLURAL_SEPARATOR)
    val form = (if (language.isOne(count)) forms.first() else forms.last()).trim()
    val all = if (args.any { it.first == "count" }) args else arrayOf("count" to count, *args)
    return interpolate(form, language, all)
}

internal const val PLURAL_SEPARATOR = '|'

private val PLACEHOLDER = Regex("""\{([A-Za-z][A-Za-z0-9_]*)\}""")

/** The `{name}` placeholders in [text], used by the catalogue tests. */
fun placeholdersOf(text: String): Set<String> = PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toSet()

private fun interpolate(text: String, language: AppLanguage, args: Array<out Pair<String, Any?>>): String {
    if (args.isEmpty() || '{' !in text) return text
    return PLACEHOLDER.replace(text) { m ->
        val name = m.groupValues[1]
        val arg = args.firstOrNull { it.first == name } ?: return@replace m.value
        when (val v = arg.second) {
            // Whole numbers get the locale's grouping ("12,345" / "12.345").
            is Int -> LocaleFormat.integer(v.toLong(), language)
            is Long -> LocaleFormat.integer(v, language)
            null -> ""
            else -> v.toString()
        }
    }
}

/**
 * Parses a language catalogue: one `Key = text` per line, blank lines and lines
 * starting with `#` ignored. `\n` in a value is a line break. Plural values hold
 * their one and other forms separated by `|`.
 */
internal fun parseCatalogue(vararg sections: String): Map<String, String> {
    val out = HashMap<String, String>(2048)
    for (section in sections) {
        for (line in section.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            out[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim().replace("\\n", "\n")
        }
    }
    return out
}

internal object Catalogues {
    private val spanish by lazy { parseCatalogue(*Spanish.sections) }
    private val portuguese by lazy { parseCatalogue(*PortugueseBr.sections) }
    private val german by lazy { parseCatalogue(*German.sections) }
    private val french by lazy { parseCatalogue(*French.sections) }
    private val italian by lazy { parseCatalogue(*Italian.sections) }

    fun of(language: AppLanguage): Map<String, String> = when (language) {
        AppLanguage.ENGLISH -> emptyMap()
        AppLanguage.SPANISH -> spanish
        AppLanguage.PORTUGUESE_BR -> portuguese
        AppLanguage.GERMAN -> german
        AppLanguage.FRENCH -> french
        AppLanguage.ITALIAN -> italian
    }
}
