package com.notificationreader.app.notification

class MessageDeduplicator(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxHistoryEntries: Int = 1000,
    private val historyTtlMs: Long = 24L * 60L * 60L * 1000L,
    private val contentCooldownMs: Long = 30_000L
) {
    private val lock = Any()

    // Layer 1: exact MessagingStyle history cache (package|sender|text|timestamp -> seenAt)
    private val historyCache = LinkedHashMap<String, Long>(16, 0.75f, true)

    // Layer 2: active notification key -> last normalized "sender|text" for non-MessagingStyle
    private val activeNotificationLastContent = HashMap<String, String>()

    // Layer 3: rolling cooldown cache (package|sender|text -> seenAt)
    private val recentContentTimestamps = LinkedHashMap<String, Long>(16, 0.75f, true)

    fun shouldSpeak(message: ParsedMessage): Boolean = synchronized(lock) {
        val now = clock()
        pruneExpired(now)

        val normSender = normalizeForKey(message.sender)
        val normText = normalizeForKey(message.text)
        val contentSignature = "$normSender|$normText"
        val cooldownKey = "${message.packageName}|$contentSignature"

        // Layer 1: exact MessagingStyle history deduplication
        val historyKey = message.messageTimestamp?.let { ts ->
            "${message.packageName}|$contentSignature|$ts"
        }
        if (historyKey != null) {
            val seenAt = historyCache[historyKey]
            if (seenAt != null && (now - seenAt) < historyTtlMs) {
                return false
            }
        }

        // Layer 2: unchanged active notification key deduplication (non-MessagingStyle)
        if (historyKey == null) {
            val lastContent = activeNotificationLastContent[message.notificationKey]
            if (lastContent == contentSignature) {
                return false
            }
        }

        // Layer 3: rolling content cooldown window across keys/timestamps
        val lastContentAt = recentContentTimestamps[cooldownKey]
        if (lastContentAt != null && (now - lastContentAt) < contentCooldownMs) {
            return false
        }

        // Accepted: record in all applicable layers
        recordLocked(
            now = now,
            historyKey = historyKey,
            notificationKey = message.notificationKey,
            contentSignature = contentSignature,
            cooldownKey = cooldownKey
        )
        return true
    }

    fun markAlreadySeen(messages: List<ParsedMessage>) = synchronized(lock) {
        val now = clock()
        pruneExpired(now)
        for (message in messages) {
            val normSender = normalizeForKey(message.sender)
            val normText = normalizeForKey(message.text)
            val contentSignature = "$normSender|$normText"
            val cooldownKey = "${message.packageName}|$contentSignature"
            val historyKey = message.messageTimestamp?.let { ts ->
                "${message.packageName}|$contentSignature|$ts"
            }
            recordLocked(
                now = now,
                historyKey = historyKey,
                notificationKey = message.notificationKey,
                contentSignature = contentSignature,
                cooldownKey = cooldownKey
            )
        }
    }

    fun onNotificationRemoved(notificationKey: String) = synchronized(lock) {
        activeNotificationLastContent.remove(notificationKey)
    }

    private fun recordLocked(
        now: Long,
        historyKey: String?,
        notificationKey: String,
        contentSignature: String,
        cooldownKey: String
    ) {
        if (historyKey != null) {
            historyCache[historyKey] = now
            trimMap(historyCache, maxHistoryEntries)
        } else {
            activeNotificationLastContent[notificationKey] = contentSignature
        }

        recentContentTimestamps[cooldownKey] = now
        trimMap(recentContentTimestamps, maxHistoryEntries)
    }

    private fun pruneExpired(now: Long) {
        val historyIterator = historyCache.entries.iterator()
        while (historyIterator.hasNext()) {
            val entry = historyIterator.next()
            if ((now - entry.value) >= historyTtlMs) {
                historyIterator.remove()
            }
        }

        val cooldownIterator = recentContentTimestamps.entries.iterator()
        while (cooldownIterator.hasNext()) {
            val entry = cooldownIterator.next()
            if ((now - entry.value) >= contentCooldownMs) {
                cooldownIterator.remove()
            }
        }
    }

    private fun trimMap(map: LinkedHashMap<String, Long>, maxSize: Int) {
        val iterator = map.entries.iterator()
        while (map.size > maxSize && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun normalizeForKey(value: String): String {
        return NotificationParser.normalizeText(value).lowercase()
    }
}
