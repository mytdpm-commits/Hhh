package com.jarvis.assistant

import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioConstants
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.live.GeminiLiveConfig
import com.jarvis.assistant.tools.JarvisToolDeclarations
import com.jarvis.assistant.tools.SafetyGuard
import com.jarvis.assistant.wake.VoskWakeDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisCoreTest {

    @Test
    fun `default voice is Kore and exactly eight voices exist`() {
        assertEquals(JarvisVoice.KORE, JarvisVoice.DEFAULT)
        assertEquals(8, JarvisVoice.entries.size)
        val names = JarvisVoice.entries.map { it.voiceName }.toSet()
        assertEquals(
            setOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr"),
            names
        )
    }

    @Test
    fun `all 16 tool declarations are registered`() {
        val decls = JarvisToolDeclarations.all()
        assertEquals(16, decls.size())
        val names = (0 until decls.size()).map {
            decls.get(it).asJsonObject.get("name").asString
        }.toSet()
        assertEquals(JarvisToolDeclarations.ALL_TOOL_NAMES.toSet(), names)
    }

    @Test
    fun `setup payload contains model, Kore voice, and all 16 tools`() {
        val json = GeminiLiveConfig.buildSetupMessage(
            modelName = GeminiLiveConfig.DEFAULT_MODEL,
            voice = JarvisVoice.KORE
        )
        val root = JsonParser.parseString(json).asJsonObject
        val setup = root.getAsJsonObject("setup")
        assertEquals("models/gemini-live-1", setup.get("model").asString)
        val voiceName = setup
            .getAsJsonObject("generationConfig")
            .getAsJsonObject("speechConfig")
            .getAsJsonObject("voiceConfig")
            .getAsJsonObject("prebuiltVoiceConfig")
            .get("voiceName").asString
        assertEquals("Kore", voiceName)
        val declCount = setup
            .getAsJsonArray("tools")
            .get(0).asJsonObject
            .getAsJsonArray("functionDeclarations")
            .size()
        assertEquals(16, declCount)
    }

    @Test
    fun `safety guard blocks banking, payment, wallet, authenticator, and password apps`() {
        assertTrue(SafetyGuard.isPackageBlocked("com.chase.sig.android"))
        assertTrue(SafetyGuard.isPackageBlocked("com.google.android.apps.walletnfcrel"))
        assertTrue(SafetyGuard.isPackageBlocked("com.google.android.apps.authenticator2"))
        assertTrue(SafetyGuard.isPackageBlocked("com.x8bit.bitwarden"))
        assertTrue(SafetyGuard.isPackageBlocked("com.agilebits.onepassword"))
        assertTrue(SafetyGuard.isPackageBlocked("com.paypal.android.p2pmobile"))
        assertFalse(SafetyGuard.isPackageBlocked("com.android.settings"))
        assertFalse(SafetyGuard.isPackageBlocked("com.google.android.youtube"))
    }

    @Test
    fun `safety guard detects sensitive tap targets`() {
        assertTrue(SafetyGuard.isSensitiveTapTarget("Pay now"))
        assertTrue(SafetyGuard.isSensitiveTapTarget("Delete account"))
        assertTrue(SafetyGuard.isSensitiveTapTarget("Send"))
        assertFalse(SafetyGuard.isSensitiveTapTarget("Open Settings"))
        assertFalse(SafetyGuard.isSensitiveTapTarget("Play"))
    }

    @Test
    fun `safety guard restricts URLs strictly to http and https`() {
        assertNull(SafetyGuard.validateSafeWebUrl("javascript:alert(1)"))
        assertNull(SafetyGuard.validateSafeWebUrl("file:///etc/passwd"))
        assertNull(SafetyGuard.validateSafeWebUrl("content://contacts"))
        assertNotNull(SafetyGuard.validateSafeWebUrl("https://example.com"))
        assertNotNull(SafetyGuard.validateSafeWebUrl("http://example.com/path"))
    }

    @Test
    fun `vosk wake matcher accepts only exact finalized phrases`() {
        assertEquals("hey jarvis", VoskWakeDetector.matchFinalizedWakePhrase("""{"text":"hey jarvis"}"""))
        assertEquals("ok jarvis", VoskWakeDetector.matchFinalizedWakePhrase("""{"text":"ok jarvis"}"""))
        assertEquals("jarvis", VoskWakeDetector.matchFinalizedWakePhrase("""{"text":"Jarvis"}"""))
        assertNull(VoskWakeDetector.matchFinalizedWakePhrase("""{"text":"hey jarvis open camera"}"""))
        assertNull(VoskWakeDetector.matchFinalizedWakePhrase("""{"partial":"hey jarvis"}"""))
        assertNull(VoskWakeDetector.matchFinalizedWakePhrase("""{"text":""}"""))
    }

    @Test
    fun `pcm16 rms returns zero for silence and positive for tone`() {
        val silence = ByteArray(640)
        assertEquals(0f, AudioConstants.computePcm16Rms(silence), 0.0001f)

        val tone = ByteArray(640)
        var i = 0
        while (i + 1 < tone.size) {
            val sample: Short = 8000
            tone[i] = (sample.toInt() and 0xFF).toByte()
            tone[i + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
            i += 2
        }
        assertTrue(AudioConstants.computePcm16Rms(tone) > 0.2f)
    }
}
