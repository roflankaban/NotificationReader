package com.notificationreader.app.notification

import android.app.Notification
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import java.net.URI

object NotificationParser {
    const val MAX_MESSAGE_LENGTH = 350

    private val IGNORED_CATEGORIES = setOf(
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_SYSTEM
    )

    private val INVISIBLE_CHARS_REGEX = Regex("""[\u200B\u200C\u200D\u200E\u200F\u2060\uFEFF]""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    fun isIgnorableNotification(
        packageName: String,
        ownPackageName: String,
        flags: Int,
        category: String?,
        hasProgress: Boolean
    ): Boolean {
        if (packageName == ownPackageName) return true
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return true
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return true
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return true
        if (category != null && category in IGNORED_CATEGORIES) return true
        if (hasProgress) return true
        return false
    }

    fun cleanAndBuildMessage(
        packageName: String,
        notificationKey: String,
        rawSender: String?,
        rawText: String?,
        messageTimestamp: Long?
    ): ParsedMessage? {
        val cleanedSender = normalizeText(rawSender)
        val normalizedRawText = normalizeText(rawText)
        if (normalizedRawText.isBlank()) return null

        val withoutPrefix = stripDuplicateSenderPrefix(normalizedRawText, cleanedSender)
        val withoutUrls = cleanUrls(withoutPrefix)
        val truncated = truncateAtWordBoundary(withoutUrls, MAX_MESSAGE_LENGTH)
        if (truncated.isBlank()) return null

        return ParsedMessage(
            packageName = packageName,
            notificationKey = notificationKey,
            sender = cleanedSender,
            text = truncated,
            messageTimestamp = messageTimestamp?.takeIf { it > 0L }
        )
    }

    fun extractMessages(
        sbn: StatusBarNotification,
        ownPackageName: String
    ): List<ParsedMessage> {
        val notification = sbn.notification ?: return emptyList()
        val extras = notification.extras

        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val progressIndeterminate = extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) ?: false

        if (isIgnorableNotification(
                packageName = sbn.packageName,
                ownPackageName = ownPackageName,
                flags = notification.flags,
                category = notification.category,
                hasProgress = progressMax > 0 || progressIndeterminate
            )
        ) {
            return emptyList()
        }

        val extrasTitle = (extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE))?.toString()

        val messagingStyle = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull()

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            val conversationTitle = messagingStyle.conversationTitle?.toString()
            val user = messagingStyle.user

            val extracted = messagingStyle.messages
                .sortedBy { it.timestamp }
                .mapNotNull { msg ->
                    @Suppress("DEPRECATION")
                    val legacySender = msg.sender?.toString()
                    val person = msg.person

                    if (person == null && legacySender.isNullOrBlank()) {
                        return@mapNotNull null
                    }
                    if (isSamePerson(person, user)) {
                        return@mapNotNull null
                    }

                    val sender = person?.name?.toString()
                        ?.takeIf { it.isNotBlank() }
                        ?: legacySender?.takeIf { it.isNotBlank() }
                        ?: conversationTitle?.takeIf { it.isNotBlank() }
                        ?: extrasTitle

                    cleanAndBuildMessage(
                        packageName = sbn.packageName,
                        notificationKey = sbn.key,
                        rawSender = sender,
                        rawText = msg.text?.toString(),
                        messageTimestamp = msg.timestamp.takeIf { it > 0L }
                    )
                }

            if (extracted.isNotEmpty()) {
                return extracted
            }
        }

        val fallbackText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                ?.takeIf { it.isNotBlank() }
            ?: extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.lastOrNull { !it.isNullOrBlank() }
                ?.toString()

        val single = cleanAndBuildMessage(
            packageName = sbn.packageName,
            notificationKey = sbn.key,
            rawSender = extrasTitle,
            rawText = fallbackText,
            messageTimestamp = null
        )
        return listOfNotNull(single)
    }

    internal fun normalizeText(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        return value
            .replace(INVISIBLE_CHARS_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun stripDuplicateSenderPrefix(text: String, sender: String): String {
        if (sender.isBlank()) return text
        val lowerText = text.lowercase()
        val lowerSender = sender.lowercase()

        val separators = listOf(":", " -", " —", " –")
        for (sep in separators) {
            val prefix = "$lowerSender$sep"
            if (lowerText.startsWith(prefix)) {
                val remainder = text.substring(prefix.length).trim()
                if (remainder.isNotEmpty()) {
                    return remainder
                }
            }
        }
        return text
    }

    private fun cleanUrls(text: String): String {
        val matches = URL_REGEX.findAll(text).toList()
        if (matches.isEmpty()) return text

        val withoutUrls = text
            .replace(URL_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

        if (withoutUrls.isNotEmpty()) {
            return withoutUrls
        }

        val firstUrl = matches.first().value
        val host = extractHost(firstUrl)
        return host ?: "посилання"
    }

    private fun extractHost(url: String): String? {
        return runCatching {
            val cleaned = url.trimEnd('.', ',', ';', ')', ']', '>', '!')
            val rawHost = URI(cleaned).host?.lowercase()?.removePrefix("www.")
            rawHost?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun truncateAtWordBoundary(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        val candidate = text.substring(0, maxLength)
        val lastSpace = candidate.lastIndexOf(' ')
        val cut = if (lastSpace >= maxLength / 2) {
            candidate.substring(0, lastSpace)
        } else {
            candidate
        }
        return cut.trimEnd(' ', ',', ';', ':') + "…"
    }

    private fun isSamePerson(first: Person?, second: Person?): Boolean {
        if (first == null || second == null) return false
        val firstKey = first.key
        val secondKey = second.key
        if (!firstKey.isNullOrBlank() && !secondKey.isNullOrBlank()) {
            return firstKey == secondKey
        }
        val firstName = normalizeText(first.name?.toString()).lowercase()
        val secondName = normalizeText(second.name?.toString()).lowercase()
        return firstName.isNotEmpty() && firstName == secondName
    }
}
