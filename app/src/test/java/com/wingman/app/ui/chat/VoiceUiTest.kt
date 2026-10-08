package com.wingman.app.ui.chat

import com.wingman.app.ai.AiUnavailableException
import com.wingman.app.ai.AudioUnsupportedException
import com.wingman.app.ai.ModelTimeoutException
import com.wingman.app.voice.MicPermissionException
import com.wingman.app.voice.NoSpeechException
import com.wingman.app.voice.VoiceRecordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceUiTest {

    @Test
    fun `no permission asks for it`() {
        val f = voiceFailure(MicPermissionException())
        assertTrue(f.needsPermission)
        assertEquals(MIC_PERMISSION_TEXT, f.message)
    }

    @Test
    fun `nothing heard and timeouts can be retried`() {
        assertTrue(voiceFailure(NoSpeechException()).retry)
        assertEquals(NO_SPEECH_TEXT, voiceFailure(NoSpeechException()).message)
        val timeout = voiceFailure(ModelTimeoutException("the model took too long to answer (over 45 s)"))
        assertTrue(timeout.retry)
        assertEquals(VOICE_TIMEOUT_TEXT, timeout.message)
    }

    @Test
    fun `a model without audio says so and isn't retried`() {
        val f = voiceFailure(AudioUnsupportedException())
        assertFalse(f.retry)
        assertFalse(f.needsPermission)
        assertTrue(f.message.isNotBlank())
    }

    @Test
    fun `other failures read plainly`() {
        assertEquals(
            "Voice isn't working right now: the AI model isn't imported yet. Type it instead?",
            voiceFailure(AiUnavailableException("The AI model isn't imported yet.")).message,
        )
        assertEquals("The mic is busy.", voiceFailure(VoiceRecordException("The mic is busy.")).message)
        assertTrue(voiceFailure(IllegalStateException("boom")).retry)
    }

    @Test
    fun `clip time`() {
        assertEquals("0:00", clipTime(0))
        assertEquals("0:04", clipTime(4_900))
        assertEquals("0:30", clipTime(30_000))
        assertEquals("1:05", clipTime(65_000))
        assertEquals("0:00", clipTime(-5))
    }
}
