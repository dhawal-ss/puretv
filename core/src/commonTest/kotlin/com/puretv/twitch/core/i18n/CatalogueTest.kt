package com.puretv.twitch.core.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the translations: a key missing from a language, a key a language has
 * that no longer exists, or a placeholder a translator dropped or misspelled all
 * fail here rather than showing "{count}" or English on someone's screen.
 */
class CatalogueTest {
    private val translated = AppLanguage.entries - AppLanguage.ENGLISH

    @Test
    fun everyLanguageHasEveryKeyAndNoStrayOnes() {
        val keys = Str.entries.map { it.name }.toSet()
        for (language in translated) {
            val catalogue = Catalogues.of(language)
            val missing = keys - catalogue.keys
            val stray = catalogue.keys - keys
            assertTrue(missing.isEmpty(), "${language.tag} is missing ${missing.sorted()}")
            assertTrue(stray.isEmpty(), "${language.tag} has keys no longer in Str: ${stray.sorted()}")
        }
    }

    @Test
    fun placeholdersMatchEnglish() {
        val problems = mutableListOf<String>()
        for (language in translated) {
            val catalogue = Catalogues.of(language)
            for (key in Str.entries) {
                val text = catalogue[key.name] ?: continue
                if (text.isBlank()) problems += "${language.tag} ${key.name} is empty"
                if (placeholdersOf(text) != placeholdersOf(key.en)) {
                    problems += "${language.tag} ${key.name}: ${placeholdersOf(text)} vs ${placeholdersOf(key.en)}"
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun pluralsHaveTwoFormsEachWithTheCount() {
        val problems = mutableListOf<String>()
        for (language in AppLanguage.entries) {
            for (key in Str.entries) {
                val text = L10n.raw(key, language)
                val forms = text.split(PLURAL_SEPARATOR)
                if (key.plural) {
                    if (forms.size != 2) problems += "${language.tag} ${key.name} needs exactly one and other forms"
                    // French and Portuguese use the "one" form for 0, so it can't hard-code "1".
                    forms.filterNot { "{count}" in it }.forEach { problems += "${language.tag} ${key.name} form without {count}: $it" }
                } else if (forms.size != 1) {
                    problems += "${language.tag} ${key.name} has a '|' but is not a plural key"
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun unsupportedSystemLanguagesFallBackToEnglish() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(listOf("ja-JP")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(emptyList()))
        assertEquals(AppLanguage.ENGLISH, LanguageSetting.resolve(LanguageSetting.SYSTEM, listOf("zh-Hans-CN", "ko")))
        assertEquals(AppLanguage.ENGLISH, LanguageSetting.resolve("klingon", listOf("ru-RU")))
    }

    @Test
    fun systemLanguageMatchesOnPrimarySubtagInPreferenceOrder() {
        assertEquals(AppLanguage.SPANISH, AppLanguage.resolve(listOf("ca-ES", "es-MX", "en-US")))
        assertEquals(AppLanguage.PORTUGUESE_BR, AppLanguage.resolve(listOf("pt-PT")))
        assertEquals(AppLanguage.GERMAN, AppLanguage.resolve(listOf("de_AT")))
        assertEquals(AppLanguage.FRENCH, LanguageSetting.resolve(null, listOf("fr-CA")))
        // An explicit choice beats the system.
        assertEquals(AppLanguage.ITALIAN, LanguageSetting.resolve("it", listOf("fr-FR")))
        assertEquals(AppLanguage.PORTUGUESE_BR, LanguageSetting.resolve("pt-BR", listOf("en")))
    }

    @Test
    fun pluralRules() {
        assertTrue(AppLanguage.ENGLISH.isOne(1))
        assertTrue(!AppLanguage.ENGLISH.isOne(0))
        assertTrue(!AppLanguage.GERMAN.isOne(0))
        assertTrue(AppLanguage.FRENCH.isOne(0))
        assertTrue(AppLanguage.FRENCH.isOne(1))
        assertTrue(!AppLanguage.FRENCH.isOne(2))
        assertTrue(AppLanguage.PORTUGUESE_BR.isOne(0))
        assertEquals("1 viewer", trnIn(AppLanguage.ENGLISH, Str.ViewerCount, 1))
        assertEquals("0 viewers", trnIn(AppLanguage.ENGLISH, Str.ViewerCount, 0))
        assertEquals("2,500 viewers", trnIn(AppLanguage.ENGLISH, Str.ViewerCount, 2_500))
        assertEquals("0 spectateur", trnIn(AppLanguage.FRENCH, Str.ViewerCount, 0))
        assertEquals("2 spectateurs", trnIn(AppLanguage.FRENCH, Str.ViewerCount, 2))
        assertEquals("2.500 Zuschauer", trnIn(AppLanguage.GERMAN, Str.ViewerCount, 2_500))
    }

    @Test
    fun namedPlaceholdersCanBeReordered() {
        assertEquals("Video, 1:00 of 2:00", trIn(AppLanguage.ENGLISH, Str.HistoryVideoOf, "total" to "2:00", "time" to "1:00"))
        // A missing argument leaves the placeholder visible rather than crashing.
        assertEquals("Blocked {user}.", trIn(AppLanguage.ENGLISH, Str.ChatCmdBlocked))
    }

    @Test
    fun compactCountsFollowTheLanguage() {
        assertEquals("947", LocaleFormat.compact(947, AppLanguage.ENGLISH))
        assertEquals("12.3K", LocaleFormat.compact(12_345, AppLanguage.ENGLISH))
        assertEquals("1K", LocaleFormat.compact(1_000, AppLanguage.ENGLISH))
        assertEquals("1.2M", LocaleFormat.compact(1_200_000, AppLanguage.ENGLISH))
        assertEquals("150K", LocaleFormat.compact(150_400, AppLanguage.ENGLISH))
        assertEquals("12,3 mil", LocaleFormat.compact(12_345, AppLanguage.SPANISH))
        assertEquals("1,2 Mio.", LocaleFormat.compact(1_200_000, AppLanguage.GERMAN))
    }

    @Test
    fun englishIsTheDefaultUntilAnAppInstallsALanguage() {
        assertEquals(AppLanguage.ENGLISH, L10n.language)
        assertEquals("Today", tr(Str.AgeToday))
    }
}
