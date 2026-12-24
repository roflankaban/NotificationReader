package com.notificationreader.app.language

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageDetectorTest {

    @Test
    fun detectsUkrainianFromCyrillicEvenIfMlKitReturnsOtherLanguage() = runBlocking {
        val detector = LanguageDetector(
            mlKitScorer = MlKitLanguageScorer { listOf("ru" to 0.99f) }
        )

        val result = detector.detect("Привіт, зустрінемось завтра біля метро!")
        assertEquals(SupportedLanguage.UKRAINIAN, result)
    }

    @Test
    fun detectsFinnishFromDiacritics() = runBlocking {
        val detector = LanguageDetector(
            mlKitScorer = MlKitLanguageScorer { emptyList() }
        )

        assertEquals(SupportedLanguage.FINNISH, detector.detect("Nähdään pian, hyvää yötä!"))
        assertEquals(SupportedLanguage.FINNISH, detector.detect("Tänään on hyvä päivä"))
    }

    @Test
    fun detectsFinnishAndEnglishWithoutDiacriticsViaHeuristicFallback() = runBlocking {
        val detector = LanguageDetector(
            mlKitScorer = MlKitLanguageScorer { emptyList() }
        )

        assertEquals(SupportedLanguage.FINNISH, detector.detect("Moi, kiitos paljon!"))
        assertEquals(SupportedLanguage.FINNISH, detector.detect("Huomenta, miten menee"))
        assertEquals(SupportedLanguage.FINNISH, detector.detect("Joo, tuun kohta"))
        assertEquals(SupportedLanguage.ENGLISH, detector.detect("Hey, I will call you back soon"))
    }

    @Test
    fun filtersMlKitCandidatesToSupportedLanguagesOnly() = runBlocking {
        val detector = LanguageDetector(
            mlKitScorer = MlKitLanguageScorer {
                listOf("et" to 0.60f, "fi" to 0.30f, "en" to 0.05f)
            }
        )

        assertEquals(SupportedLanguage.FINNISH, detector.detect("Tere tulemast"))
    }

    @Test
    fun returnsFallbackForEmojiOrNumbersOnly() = runBlocking {
        val detector = LanguageDetector(
            mlKitScorer = MlKitLanguageScorer { emptyList() }
        )

        assertEquals(
            SupportedLanguage.FINNISH,
            detector.detect("12345 👍🔥", fallback = SupportedLanguage.FINNISH)
        )
        assertEquals(
            SupportedLanguage.UKRAINIAN,
            detector.detect("😊😊")
        )
    }
}
