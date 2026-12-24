package com.notificationreader.app.notification

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationParserTest {

    @Test
    fun ignoresOwnPackageGroupSummaryOngoingAndProgressNotifications() {
        val ownPkg = "com.notificationreader.app"

        assertTrue(
            NotificationParser.isIgnorableNotification(ownPkg, ownPkg, 0, null, false)
        )
        assertTrue(
            NotificationParser.isIgnorableNotification(
                "org.telegram.messenger", ownPkg, Notification.FLAG_GROUP_SUMMARY, null, false
            )
        )
        assertTrue(
            NotificationParser.isIgnorableNotification(
                "org.telegram.messenger", ownPkg, Notification.FLAG_ONGOING_EVENT, null, false
            )
        )
        assertTrue(
            NotificationParser.isIgnorableNotification(
                "com.android.providers.downloads", ownPkg, 0, Notification.CATEGORY_PROGRESS, false
            )
        )
        assertTrue(
            NotificationParser.isIgnorableNotification(
                "com.whatsapp", ownPkg, 0, null, true
            )
        )
        assertFalse(
            NotificationParser.isIgnorableNotification(
                "org.telegram.messenger", ownPkg, 0, Notification.CATEGORY_MESSAGE, false
            )
        )
    }

    @Test
    fun stripsDuplicateSenderPrefixAndInvisibleChars() {
        val parsed = NotificationParser.cleanAndBuildMessage(
            packageName = "org.telegram.messenger",
            notificationKey = "k1",
            rawSender = "Олег",
            rawText = "Олег:\u200B  Привіт,\nяк справи?",
            messageTimestamp = 1234L
        )

        assertNotNull(parsed)
        assertEquals("Олег", parsed?.sender)
        assertEquals("Привіт, як справи?", parsed?.text)
        assertEquals(1234L, parsed?.messageTimestamp)
    }

    @Test
    fun removesUrlWhenMixedWithTextAndKeepsDomainForUrlOnly() {
        val mixed = NotificationParser.cleanAndBuildMessage(
            packageName = "com.whatsapp",
            notificationKey = "k1",
            rawSender = "Alex",
            rawText = "Check this out https://www.example.com/some/long/path?x=1",
            messageTimestamp = null
        )
        assertEquals("Check this out", mixed?.text)

        val urlOnly = NotificationParser.cleanAndBuildMessage(
            packageName = "com.whatsapp",
            notificationKey = "k2",
            rawSender = "Alex",
            rawText = "https://www.youtube.com/watch?v=12345",
            messageTimestamp = null
        )
        assertEquals("youtube.com", urlOnly?.text)
    }

    @Test
    fun truncatesVeryLongMessageAtWordBoundaryAndDropsEmpty() {
        val longText = List(80) { "слово" }.joinToString(" ")
        val parsed = NotificationParser.cleanAndBuildMessage(
            packageName = "com.whatsapp",
            notificationKey = "k1",
            rawSender = "Іван",
            rawText = longText,
            messageTimestamp = null
        )

        assertNotNull(parsed)
        assertTrue(parsed!!.text.length <= NotificationParser.MAX_MESSAGE_LENGTH + 1)
        assertTrue(parsed.text.endsWith("…"))

        val empty = NotificationParser.cleanAndBuildMessage(
            packageName = "com.whatsapp",
            notificationKey = "k2",
            rawSender = "Іван",
            rawText = "   \u200B  ",
            messageTimestamp = null
        )
        assertNull(empty)
    }
}
