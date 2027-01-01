package com.pocketflow.dictation

import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EditorDeliveryTest {
    @Test
    fun insertsOnceAtTheCurrentCursorWithoutSubmitting() {
        val current = FixtureConnection()
        val editor = editor()
        val delivery = EditorDelivery()
        requireNotNull(current.editable).append("before  after")
        current.setSelection(7, 7)
        assertTrue(delivery.bind(1, current, editor))
        assertTrue(delivery.insert(1, "Synthetic\nresult", current, editor))
        assertFalse(delivery.insert(1, "Duplicate", current, editor))
        assertEquals(1, current.commits)
        assertEquals("before Synthetic result after", current.editable.toString())
        assertEquals(0, current.submissions)
    }

    @Test
    fun rejectsPasswordAndNonTextFieldsBeforeBinding() {
        val delivery = EditorDelivery()
        val connection = FixtureConnection()
        for (type in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_NULL,
        )) assertFalse(delivery.bind(1, connection, editor(type = type)))
        assertEquals(0, connection.commits)
    }

    @Test
    fun rejectsAChangedConnectionOrEditorEvenWithSimilarMetadata() {
        val delivery = EditorDelivery()
        val original = FixtureConnection()
        val replacement = FixtureConnection()
        assertTrue(delivery.bind(1, original, editor()))
        assertFalse(delivery.insert(1, "Discard", replacement, editor()))
        assertTrue(delivery.bind(2, original, editor()))
        assertFalse(delivery.insert(2, "Discard", original, editor(field = 22)))
        assertTrue(delivery.bind(3, original, editor()))
        assertFalse(delivery.insert(3, "Discard", original,
            editor(type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)))
        assertEquals(0, original.commits)
        assertEquals(0, replacement.commits)
    }

    @Test
    fun invalidatedEditorAndOldCaptureCannotInsertIntoTheNextSession() {
        val delivery = EditorDelivery()
        val connection = FixtureConnection()
        val info = editor()
        assertTrue(delivery.bind(1, connection, info))
        assertEquals(1L, delivery.invalidate())
        assertFalse(delivery.insert(1, "No", connection, info))
        assertTrue(delivery.bind(2, connection, info))
        assertFalse(delivery.insert(1, "Stale", connection, info))
        assertTrue(delivery.insert(2, "Current", connection, info))
        assertEquals("Current", connection.editable.toString())
    }

    @Test
    fun rejectedEditorCommitIsNeverRetried() {
        val delivery = EditorDelivery()
        val connection = FixtureConnection(accept = false)
        val info = editor()
        assertTrue(delivery.bind(1, connection, info))
        assertFalse(delivery.insert(1, "Rejected", connection, info))
        assertFalse(delivery.insert(1, "Retry", connection, info))
        assertEquals(1, connection.commits)
    }

    @Test
    fun clipboardCompletionIgnoresEditorDestinationAndCancellationInvalidatesCapture() {
        val id = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING, TranscriptDelivery.EDITOR))
        var copies = 0
        FloatingRecording.complete(id, "Editor fixture", null) { copies++; true }
        assertEquals(0, copies)
        FloatingRecording.cancel(id)
        assertTrue(requireNotNull(FloatingRecording.control(id)).discarding)
        FloatingRecording.finish(id)
        assertNull(FloatingRecording.state.value)
    }

    @Test
    fun oneHundredSyntheticSessionsAcrossFourEditorsDoNotDuplicateOrLeaveCapture() {
        val apps = listOf("com.whatsapp", "org.telegram.messenger", "com.google.android.gm", "com.android.chrome")
        var completed = 0
        var cancelled = 0
        for (app in apps) {
            val editor = editor().apply { packageName = app }
            repeat(25) { index ->
                val id = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING, TranscriptDelivery.EDITOR))
                val delivery = EditorDelivery()
                val connection = FixtureConnection()
                assertTrue(delivery.bind(id, connection, editor))
                FloatingRecording.update(id) { it.copy(stage = RecordingStage.LISTENING) }
                if (index % 5 == 0) {
                    cancelled++
                    FloatingRecording.cancel(id)
                    delivery.invalidate()
                    assertFalse(delivery.insert(id, "Cancelled", connection, editor))
                    assertEquals(0, connection.commits)
                } else {
                    completed++
                    FloatingRecording.stop(id)
                    assertTrue(delivery.insert(id, "Synthetic result", connection, editor))
                    assertFalse(delivery.insert(id, "Duplicate", connection, editor))
                    assertEquals(1, connection.commits)
                }
                FloatingRecording.finish(id)
                assertNull(FloatingRecording.control(id))
                assertNull(FloatingRecording.state.value)
                assertEquals(0, connection.submissions)
            }
        }
        assertEquals(80, completed)
        assertEquals(20, cancelled)
    }

    private fun editor(field: Int = 10, type: Int = InputType.TYPE_CLASS_TEXT) = EditorInfo().apply {
        packageName = "com.example.synthetic"
        fieldId = field
        inputType = type
    }

    private class FixtureConnection(private val accept: Boolean = true) :
        BaseInputConnection(View(RuntimeEnvironment.getApplication()), true) {
        var commits = 0
        var submissions = 0

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            commits++
            return accept && super.commitText(text, newCursorPosition)
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            submissions++
            return false
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            submissions++
            return false
        }
    }
}
