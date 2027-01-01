package com.pocketflow.dictation

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicTest {
    @Test
    fun docksToBothEdgesAndClampsToTheScreen() {
        val area = DockArea(420, 860, 60, 60)
        assertFalse(area.snapRight(40))
        assertTrue(area.snapRight(301))
        assertEquals(0, area.horizontal(false))
        assertEquals(360, area.horizontal(true))
        assertEquals(200, area.vertical(area.fraction(200)))
        assertEquals(800, area.vertical(area.fraction(900)))
        val expanded = DockArea(420, 860, 250, 120)
        assertEquals(170, expanded.horizontal(true))
        assertEquals(185, expanded.vertical(area.fraction(200)))
    }

    @Test
    fun restoresAppearanceAndPositionFromPreferences() {
        val app = RuntimeEnvironment.getApplication()
        val expected = OverlayConfig(dockRight = false, vertical = .25f,
            size = 72, opacity = 60, haptics = false, theme = OverlayTheme.DARK)
        OverlayPreferences(app).save(expected)
        assertEquals(expected, OverlayPreferences(app).read())
    }

    @Test
    fun deniedOverlayDisablesFloatingControlAndKeyboardFallbackIsProtected() {
        val app = RuntimeEnvironment.getApplication()
        ShadowSettings.setCanDrawOverlays(false)
        OverlayPreferences(app).save(OverlayConfig(enabled = true))
        val controller = Robolectric.buildService(FloatingMicService::class.java).create()
        try {
            val service = controller.get()
            service.onStartCommand(Intent(app, FloatingMicService::class.java), 0, 1)
            assertFalse(OverlayPreferences(app).read().enabled)
            assertNull(FloatingRecording.state.value)
            assertTrue(app.packageManager.getServiceInfo(ComponentName(app, PocketFlowKeyboard::class.java), 0).exported)
            assertEquals("android.permission.BIND_INPUT_METHOD",
                app.packageManager.getServiceInfo(ComponentName(app, PocketFlowKeyboard::class.java), 0).permission)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun overlayInterruptionDiscardsTextWhileKeyboardCaptureCanStartIndependently() {
        val overlay = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING))
        FloatingRecording.update(overlay) { it.copy(stage = RecordingStage.LISTENING, text = "partial fixture") }
        FloatingRecording.cancelOverlay()
        assertEquals(CaptureCommand.INTERRUPT, FloatingRecording.control(overlay)?.command)
        assertEquals("", FloatingRecording.state.value?.text)
        assertNull(FloatingRecording.begin(RecorderSource.KEYBOARD))
        FloatingRecording.finish(overlay)

        val keyboard = requireNotNull(FloatingRecording.begin(RecorderSource.KEYBOARD))
        FloatingRecording.cancelOverlay()
        assertNotNull(FloatingRecording.control(keyboard))
        assertEquals(CaptureCommand.CAPTURE, FloatingRecording.control(keyboard)?.command)
        FloatingRecording.finish(keyboard)
        assertNull(FloatingRecording.state.value)
    }

    @Test
    fun openingTheFocusedRecorderStartsOnceWithoutPressingRecord() {
        val app = RuntimeEnvironment.getApplication()
        ShadowSettings.setCanDrawOverlays(true)
        OverlayPreferences(app).save(OverlayConfig(enabled = true))
        val shadow = shadowOf(app)
        shadow.grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadow.clearStartedServices()
        Robolectric.buildActivity(FloatingRecorderActivity::class.java).setup().use { controller ->
            controller.windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            controller.windowFocusChanged(false)
            controller.windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            val starts = shadow.allStartedServices.filter {
                it.component == ComponentName(app, FloatingRecordingService::class.java)
            }
            assertEquals(1, starts.size)
            val id = requireNotNull(FloatingRecording.state.value).id
            FloatingRecording.finish(id)
        }
    }

    @Test
    fun completedSpeechCopiesOnceAndClearsTheOverlay() {
        val app = RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        val id = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING))
        FloatingRecording.update(id) { it.copy(stage = RecordingStage.LISTENING) }
        FloatingRecording.stop(id)
        var writes = 0
        val copy: (String) -> Boolean = {
            writes++
            DictationClipboard.copy(app, it)
        }

        FloatingRecording.complete(id, "Synthetic result", null, copy)
        FloatingRecording.complete(id, "Synthetic result", null, copy)

        assertEquals(1, writes)
        assertNull(FloatingRecording.state.value)
        assertEquals(TranscriptDelivery.CLIPBOARD, FloatingRecording.feedback.value?.delivery)
        assertEquals("Synthetic result", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        assertTrue(clipboard.primaryClipDescription?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }

    @Test
    fun cancelledAndBlankResultsLeaveTheClipboardAlone() {
        var writes = 0
        val copy: (String) -> Boolean = { writes++; true }
        val cancelled = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING))
        FloatingRecording.cancel(cancelled)
        FloatingRecording.complete(cancelled, "Discard this fixture", null, copy)
        val silent = requireNotNull(FloatingRecording.begin(RecorderSource.KEYBOARD))
        FloatingRecording.complete(silent, " ", null, copy)

        assertEquals(0, writes)
        assertNull(FloatingRecording.state.value)
    }

    @Test
    fun successfulInsertionReportsInsertedWhileCancellationReportsNothing() {
        val id = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING, TranscriptDelivery.EDITOR))
        FloatingRecording.finish(id, delivered = TranscriptDelivery.EDITOR)
        assertEquals(TranscriptDelivery.EDITOR, FloatingRecording.feedback.value?.delivery)

        val next = requireNotNull(FloatingRecording.begin(RecorderSource.KEYBOARD, TranscriptDelivery.EDITOR))
        assertNull(FloatingRecording.feedback.value)
        FloatingRecording.cancel(next)
        FloatingRecording.finish(next)
        assertNull(FloatingRecording.feedback.value)
    }

    @Test
    fun clipboardFailureRetainsTextForManualCopy() {
        val id = requireNotNull(FloatingRecording.begin(RecorderSource.FLOATING))
        FloatingRecording.complete(id, "Synthetic fallback", null) { false }
        assertEquals(RecordingStage.DONE, FloatingRecording.state.value?.stage)
        assertEquals("Synthetic fallback", FloatingRecording.state.value?.text)
        FloatingRecording.dismiss(id)
    }

    @Test
    fun idleAndRecordingServicesUseDifferentTypesAndPasswordEditorsAreExcluded() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.packageManager
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            manager.getServiceInfo(ComponentName(app, FloatingMicService::class.java), 0).foregroundServiceType)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            manager.getServiceInfo(ComponentName(app, FloatingRecordingService::class.java), 0).foregroundServiceType)
        assertTrue(isPasswordEditor(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(isPasswordEditor(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(isPasswordEditor(InputType.TYPE_CLASS_TEXT))
    }
}
