package com.notificationreader.app.language

import java.util.Locale

enum class SupportedLanguage(
    val bcp47Tag: String,
    val locale: Locale,
    val shortLabel: String,
    val displayNameUk: String,
    val sampleText: String
) {
    UKRAINIAN(
        bcp47Tag = "uk",
        locale = Locale.forLanguageTag("uk-UA"),
        shortLabel = "УКР",
        displayNameUk = "Українська",
        sampleText = "Олександр: Привіт, як справи?"
    ),
    ENGLISH(
        bcp47Tag = "en",
        locale = Locale.US,
        shortLabel = "ENG",
        displayNameUk = "English",
        sampleText = "Alex: Hey, how are you doing?"
    ),
    FINNISH(
        bcp47Tag = "fi",
        locale = Locale.forLanguageTag("fi-FI"),
        shortLabel = "FIN",
        displayNameUk = "Фінська",
        sampleText = "Mikko: Moi, mitä kuuluu?"
    )
}
