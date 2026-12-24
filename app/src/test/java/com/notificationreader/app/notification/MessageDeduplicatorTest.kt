package com.notificationreader.app.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDeduplicatorTest {

    @Test
    fun rejectsIdenticalMessageWithinCooldownWindow() {
        var now = 1_000L
        val deduplicator = MessageDeduplicator(clock = { now }, contentCooldownMs = 30_000L)
        val msg = ParsedMessage("org.telegram.messenger", "key1", "Олег", "Привіт!", null)

        assertTrue(deduplicator.shouldSpeak(msg))
        now += 10_000L
        // Even with a different notification key, cooldown suppresses duplicates
        val repost = msg.copy(notificationKey = "key2")
        assertFalse(deduplicator.shouldSpeak(repost))

        now += 25_000L // total elapsed 35s > 30s
        assertTrue(deduplicator.shouldSpeak(repost))
    }

    @Test
    fun allowsSameTextFromDifferentSenders() {
        val deduplicator = MessageDeduplicator(clock = { 5_000L })
        val first = ParsedMessage("com.whatsapp", "k1", "Anna", "Ok", 100L)
        val second = ParsedMessage("com.whatsapp", "k2", "Lukas", "Ok", 101L)

        assertTrue(deduplicator.shouldSpeak(first))
        assertTrue(deduplicator.shouldSpeak(second))
    }

    @Test
    fun deduplicatesGrowingMessagingStyleHistory() {
        var now = 10_000L
        val deduplicator = MessageDeduplicator(clock = { now })

        val m1 = ParsedMessage("org.telegram.messenger", "chat1", "Марія", "Перше", 1_001L)
        val m2 = ParsedMessage("org.telegram.messenger", "chat1", "Марія", "Друге", 1_002L)
        val m3 = ParsedMessage("org.telegram.messenger", "chat1", "Марія", "Третє", 1_003L)

        assertTrue(deduplicator.shouldSpeak(m1))

        now += 2_000L
        assertFalse(deduplicator.shouldSpeak(m1))
        assertTrue(deduplicator.shouldSpeak(m2))

        now += 60_000L // well beyond cooldown window
        assertFalse(deduplicator.shouldSpeak(m1))
        assertFalse(deduplicator.shouldSpeak(m2))
        assertTrue(deduplicator.shouldSpeak(m3))
    }

    @Test
    fun suppressesUnchangedActiveNotificationUntilRemovedAndCooldownElapsed() {
        var now = 1_000L
        val deduplicator = MessageDeduplicator(clock = { now }, contentCooldownMs = 30_000L)
        val msg = ParsedMessage("com.viber.voip", "active_key", "Іван", "Зустрінемось о 6", null)

        assertTrue(deduplicator.shouldSpeak(msg))

        // Unchanged active notification refreshed even after cooldown still stays suppressed
        now += 60_000L
        assertFalse(deduplicator.shouldSpeak(msg))

        // Once dismissed, a brand new notification with the same text is allowed after cooldown
        deduplicator.onNotificationRemoved("active_key")
        assertTrue(deduplicator.shouldSpeak(msg))
    }

    @Test
    fun markAlreadySeenSuppressesPreExistingNotifications() {
        var now = 1_000L
        val deduplicator = MessageDeduplicator(clock = { now })
        val existing = ParsedMessage("com.whatsapp", "old_key", "Максим", "Старе повідомлення", 500L)

        deduplicator.markAlreadySeen(listOf(existing))
        now += 5_000L
        assertFalse(deduplicator.shouldSpeak(existing))
    }

    @Test
    fun normalizesWhitespaceCaseAndInvisibleCharacters() {
        val deduplicator = MessageDeduplicator(clock = { 1_000L })
        val first = ParsedMessage("com.whatsapp", "k1", "Олег", "Привіт\u200B  світ", 200L)
        val duplicate = ParsedMessage("com.whatsapp", "k2", "олег ", "привіт світ", 201L)

        assertTrue(deduplicator.shouldSpeak(first))
        assertFalse(deduplicator.shouldSpeak(duplicate))
    }
}
