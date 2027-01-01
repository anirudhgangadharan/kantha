package com.pocketflow.dictation

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveDictationTest {
    @Test
    fun partialsAreReplacedAndOnlyCommittedWordsBecomeFinal() {
        val text = LiveText()
        text.accept(JSONArray("""[{"type":"partial","open":[{"text":"Start"}],"tail":[{"text":"guess"}]}]"""))
        assertEquals("Start guess", text.preview())
        assertEquals("", text.finalTranscript())
        text.accept(JSONArray("""[{"type":"commit","words":[{"text":"Start"},{"text":".","join":true}]},
            {"type":"partial","open":[],"tail":[{"text":"End"}]}]"""))
        assertEquals("Start. End", text.preview())
        assertEquals("Start.", text.finalTranscript())
        text.accept(JSONArray("""[{"type":"commit","words":[{"text":"End."}]}]"""))
        assertEquals("Start. End.", text.finalTranscript())
    }

    @Test
    fun cancellingDuringFinalizationSuppressesTheResult() {
        val control = CaptureControl()
        assertTrue(control.stop())
        control.discard(CaptureCommand.CANCEL)
        assertTrue(control.discarding)
        assertFalse(control.stop())
        control.discard(CaptureCommand.INTERRUPT)
        assertEquals(CaptureCommand.CANCEL, control.command)
    }

    @Test
    fun interruptionDiscardsCaptureAndCannotBeStoppedIntoAResult() {
        val control = CaptureControl()
        control.discard(CaptureCommand.INTERRUPT)
        assertFalse(control.stop())
        assertTrue(control.discarding)
        assertEquals(CaptureCommand.INTERRUPT, control.command)
    }
}
