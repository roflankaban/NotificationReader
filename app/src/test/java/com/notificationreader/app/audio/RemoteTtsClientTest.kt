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

    @Test
    fun resolvesVoicesEndpointAcrossCommonInputFormats() {
        assertEquals(
            "http://192.168.1.71:3900/v1/audio/voices",
            RemoteTtsClient.resolveVoicesEndpoint("192.168.1.71:3900")
        )
        assertEquals(
            "http://192.168.1.71:3900/v1/audio/voices",
            RemoteTtsClient.resolveVoicesEndpoint("http://192.168.1.71:3900/v1/")
        )
        assertEquals(
            "http://192.168.1.71:3900/v1/audio/voices",
            RemoteTtsClient.resolveVoicesEndpoint("http://192.168.1.71:3900/v1/audio/speech")
        )
        assertEquals(
            "https://pc.tailnet.ts.net/v1/audio/voices",
            RemoteTtsClient.resolveVoicesEndpoint("https://pc.tailnet.ts.net")
        )
        assertNull(RemoteTtsClient.resolveVoicesEndpoint(""))
    }

    @Test
    fun parsesVoiceProfilesAndDecodesUnicodeEscapes() {
        val sampleJson = """
            {
              "voices": [
                {
                  "voice_id": "alloy",
                  "name": "Alloy",
                  "type": "openai_alias",
                  "description": "Alias",
                  "id": "alloy"
                },
                {
                  "voice_id": "5c9d2601",
                  "name": "\u041a\u043e\u0445\u0430\u043d\u0430",
                  "type": "profile",
                  "language": "Ukrainian",
                  "addressable_by_name": true,
                  "id": "5c9d2601"
                },
                {
                  "voice_id": "b9b70ada",
                  "name": "\u041c\u0430\u043a\u0441",
                  "type": "profile",
                  "language": "Auto",
                  "id": "b9b70ada"
                },
                {
                  "id": "6b0dffba",
                  "name": "\u0420\u043e\u043c\u0430\u043d",
                  "type": "profile",
                  "language": "Ukrainian"
                }
              ],
              "engines": [{"id": "omnivoice", "nested": {"k": "v"}}]
            }
        """.trimIndent()

        val profiles = RemoteTtsClient.parseVoiceProfilesJson(sampleJson)
        assertEquals(3, profiles.size)
        assertEquals(RemoteVoiceProfile("5c9d2601", "Кохана", "Ukrainian"), profiles[0])
        assertEquals(RemoteVoiceProfile("b9b70ada", "Макс", "Auto"), profiles[1])
        assertEquals(RemoteVoiceProfile("6b0dffba", "Роман", "Ukrainian"), profiles[2])
    }
}
