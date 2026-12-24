package com.notificationreader.app.language

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import kotlinx.coroutines.tasks.await
import java.io.Closeable

fun interface MlKitLanguageScorer : Closeable {
    suspend fun identifyPossibleLanguages(text: String): List<Pair<String, Float>>

    override fun close() {
        // Default no-op for lambdas / fakes
    }
}

class DefaultMlKitLanguageScorer : MlKitLanguageScorer {
    private val client: LanguageIdentifier by lazy {
        val options = LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.01f)
            .build()
        LanguageIdentification.getClient(options)
    }

    override suspend fun identifyPossibleLanguages(text: String): List<Pair<String, Float>> {
        return client.identifyPossibleLanguages(text)
            .await()
            .map { it.languageTag.lowercase() to it.confidence }
    }

    override fun close() {
        runCatching { client.close() }
    }
}

class LanguageDetector(
    private val mlKitScorer: MlKitLanguageScorer = DefaultMlKitLanguageScorer()
) : Closeable {

    suspend fun detect(
        rawText: String,
        fallback: SupportedLanguage = SupportedLanguage.UKRAINIAN
    ): SupportedLanguage {
        val cleaned = cleanText(rawText)
        if (cleaned.isBlank()) return fallback

        var cyrillicCount = 0
        var latinCount = 0

        for (ch in cleaned) {
            when {
                isCyrillicLetter(ch) -> cyrillicCount++
                isLatinLetter(ch) -> latinCount++
            }
        }

        val totalLetters = cyrillicCount + latinCount
        if (totalLetters == 0) return fallback

        val cyrillicRatio = cyrillicCount.toFloat() / totalLetters.toFloat()
        if (cyrillicRatio >= CYRILLIC_RATIO_THRESHOLD) {
            return SupportedLanguage.UKRAINIAN
        }

        val hasFinnishChars = cleaned.any { it in FINNISH_SPECIFIC_CHARS }

        val scores = runCatching {
            mlKitScorer.identifyPossibleLanguages(cleaned)
        }.getOrDefault(emptyList())

        val fiScore = scores
            .filter { it.first == "fi" || it.first.startsWith("fi-") }
            .maxOfOrNull { it.second } ?: 0f
        val enScore = scores
            .filter { it.first == "en" || it.first.startsWith("en-") }
            .maxOfOrNull { it.second } ?: 0f

        val topSupportedScore = maxOf(fiScore, enScore)
        if (topSupportedScore >= MLKIT_MIN_CONFIDENCE) {
            if (hasFinnishChars && enScore < 0.85f) {
                return SupportedLanguage.FINNISH
            }
            return if (fiScore >= enScore) {
                SupportedLanguage.FINNISH
            } else {
                SupportedLanguage.ENGLISH
            }
        }

        return detectLatinHeuristic(cleaned, hasFinnishChars)
    }

    internal fun detectLatinHeuristic(
        cleaned: String,
        hasFinnishChars: Boolean = cleaned.any { it in FINNISH_SPECIFIC_CHARS }
    ): SupportedLanguage {
        if (hasFinnishChars) return SupportedLanguage.FINNISH

        val tokens = WORD_REGEX.findAll(cleaned.lowercase())
            .map { it.value }
            .toList()

        if (tokens.isEmpty()) return SupportedLanguage.ENGLISH

        var fiHits = 0
        var enHits = 0

        for (token in tokens) {
            if (token in FINNISH_WORDS) fiHits++
            if (token in ENGLISH_WORDS) enHits++
        }

        return when {
            fiHits > enHits -> SupportedLanguage.FINNISH
            enHits > fiHits -> SupportedLanguage.ENGLISH
            else -> SupportedLanguage.ENGLISH
        }
    }

    private fun cleanText(rawText: String): String {
        return rawText
            .replace(URL_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun isCyrillicLetter(ch: Char): Boolean = ch in '\u0400'..'\u04FF'

    private fun isLatinLetter(ch: Char): Boolean {
        return ch in 'a'..'z' || ch in 'A'..'Z' || ch in FINNISH_SPECIFIC_CHARS
    }

    override fun close() {
        mlKitScorer.close()
    }

    companion object {
        private const val CYRILLIC_RATIO_THRESHOLD = 0.30f
        private const val MLKIT_MIN_CONFIDENCE = 0.15f

        private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val WORD_REGEX = Regex("""[a-zäöå]+""")
        private val FINNISH_SPECIFIC_CHARS = setOf('ä', 'ö', 'å', 'Ä', 'Ö', 'Å')

        private val FINNISH_WORDS = setOf(
            "moi", "moikka", "hei", "heippa", "terve", "moro", "huomenta", "päivää", "iltaa",
            "kiitos", "kiitti", "anteeksi", "sori", "joo", "juu", "kyllä", "ei", "en", "et",
            "emme", "ette", "eivät", "selvä", "hyvä", "hyvin", "okei", "nähdään", "pian",
            "kohta", "myöhemmin", "huomenna", "tänään", "nyt", "heti", "täällä", "siellä",
            "kotiin", "kotona", "töissä", "matkalla", "valmis", "minä", "mä", "mie", "sinä",
            "sä", "sie", "hän", "te", "se", "ne", "tämä", "tää", "tuo", "toi", "ja", "tai",
            "mutta", "mut", "että", "kun", "jos", "koska", "kuin", "niin", "siis", "myös",
            "vielä", "jo", "kanssa", "kaa", "ilman", "vain", "vaan", "oli", "olen", "oon",
            "olet", "oot", "olemme", "ollaan", "ovat", "olla", "mitä", "mikä", "kuka",
            "missä", "mistä", "mihin", "milloin", "miksi", "kuinka", "miten", "paljon",
            "vähän", "kuuluu", "menee", "tulen", "tuun", "menen", "meen", "voin", "pitää",
            "täytyy", "haluan", "haluun", "soita", "laita", "viesti", "viestiä", "kahvi",
            "ruoka", "aika", "kaikki"
        )

        private val ENGLISH_WORDS = setOf(
            "yes", "no", "thanks", "thank", "please", "hello", "hey", "hi", "bye", "good",
            "morning", "evening", "night", "see", "you", "soon", "now", "today", "tomorrow",
            "here", "there", "very", "all", "sure", "the", "and", "or", "but", "not", "with",
            "for", "from", "this", "that", "have", "has", "are", "was", "were", "will",
            "would", "can", "could", "should", "what", "where", "when", "why", "how", "call",
            "me", "back", "coming", "ready", "done", "sorry", "great", "love", "doing",
            "tonight", "your", "my", "we", "they", "it", "is", "am", "he", "she", "on", "in",
            "at", "to", "of", "way"
        )
    }
}
