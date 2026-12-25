package com.notificationreader.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteTtsClientTest {

    @Test
    fun resolvesSpeechEndpointsAcrossCommonInputFormats() {
        assertEquals(
            "http://192.168.1.50:3900/v1/audio/speech",
            RemoteTtsClient.resolveSpeechEndpoint("http://192.168.1.50:3900")
        )
        assertEquals(
            "http://192.168.1.50:3900/v1/audio/speech",
            RemoteTtsClient.resolveSpeechEndpoint("192.168.1.50:3900/")
        )
        assertEquals(
            "https://pc.tailnet.ts.net/v1/audio/speech",
            RemoteTtsClient.resolveSpeechEndpoint("https://pc.tailnet.ts.net/v1/")
        )
        assertEquals(
            "http://192.168.1.50:3900/v1/audio/speech",
            RemoteTtsClient.resolveSpeechEndpoint("http://192.168.1.50:3900/v1/audio/speech")
        )
        assertEquals(
            "http://192.168.1.50:8000/tts",
            RemoteTtsClient.resolveSpeechEndpoint("http://192.168.1.50:8000/tts")
        )
        assertNull(RemoteTtsClient.resolveSpeechEndpoint("   "))
        assertNull(RemoteTtsClient.resolveSpeechEndpoint("http://"))
    }

    @Test
    fun buildsValidEscapedJsonPayloadWithUsDecimalFormat() {
        val body = RemoteTtsClient.buildRequestBody(
            model = "omnivoice",
            voice = "my\"voice\\1",
            text = "Привіт!\nMoi, mitä kuuluu?",
            speed = 1.25f
        )

        assertEquals(
            """{"model":"omnivoice","voice":"my\"voice\\1","input":"Привіт!\nMoi, mitä kuuluu?","response_format":"wav","speed":1.25}""",
            body
        )
    }

    @Test
    fun computesStableAndSensitiveCacheKeys() {
        val base = RemoteTtsClient.computeCacheKey(
            endpoint = "http://192.168.1.50:3900/v1/audio/speech",
            model = "omnivoice",
            voice = "default",
            speed = 1.0f,
            text = "Привіт"
        )
        val sameTrimmed = RemoteTtsClient.computeCacheKey(
            endpoint = "http://192.168.1.50:3900/v1/audio/speech",
            model = "omnivoice",
            voice = "default",
            speed = 1.0f,
            text = "  Привіт  "
        )
        val differentVoice = RemoteTtsClient.computeCacheKey(
            endpoint = "http://192.168.1.50:3900/v1/audio/speech",
            model = "omnivoice",
            voice = "custom",
            speed = 1.0f,
            text = "Привіт"
        )
        val differentSpeed = RemoteTtsClient.computeCacheKey(
            endpoint = "http://192.168.1.50:3900/v1/audio/speech",
            model = "omnivoice",
            voice = "default",
            speed = 1.2f,
            text = "Привіт"
        )

        assertEquals(64, base.length)
        assertEquals(base, sameTrimmed)
        assertNotEquals(base, differentVoice)
        assertNotEquals(base, differentSpeed)
    }

    @Test
    fun detectsAudioFormatFromMagicBytesAndContentType() {
        assertEquals("wav", RemoteTtsClient.detectAudioExtension(null, "RIFF1234".toByteArray()))
        assertEquals("ogg", RemoteTtsClient.detectAudioExtension(null, "OggS1234".toByteArray()))
        assertEquals("mp3", RemoteTtsClient.detectAudioExtension(null, "ID3\u0003\u0000".toByteArray()))
        assertEquals(
            "mp3",
            RemoteTtsClient.detectAudioExtension(null, byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00))
        )
        assertEquals("mp3", RemoteTtsClient.detectAudioExtension("audio/mpeg", byteArrayOf(1, 2, 3, 4)))
        assertEquals("ogg", RemoteTtsClient.detectAudioExtension("audio/ogg; codecs=opus", byteArrayOf(1, 2, 3, 4)))
        assertEquals("wav", RemoteTtsClient.detectAudioExtension("audio/wav", byteArrayOf(1, 2, 3, 4)))
    }

    @Test
    fun managesCircuitBreakerCooldownWithClock() {
        var now = 1_000L
        val tempDir = File(System.getProperty("java.io.tmpdir"), "nr_tts_test_$now")
        val client = RemoteTtsClient(baseCacheDir = tempDir, clock = { now })

        assertFalse(client.isInCooldown())

        client.recordNetworkFailure()
        assertTrue(client.isInCooldown())

        now += RemoteTtsClient.COOLDOWN_MS - 1_000L
        assertTrue(client.isInCooldown())

        now += 1_000L
        assertFalse(client.isInCooldown())

        client.recordNetworkFailure()
        assertTrue(client.isInCooldown())
        client.resetCooldown()
        assertFalse(client.isInCooldown())
    }
}
