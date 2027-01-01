package com.pocketflow.dictation

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class PocketFlowKeyboard : InputMethodService() {
    private val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val delivery = EditorDelivery()
    private var inputViewActive = false
    private var primary: Button? = null
    private var cancel: Button? = null
    private var status: TextView? = null
    private var typingPad: TypingPad? = null
    private var selectionStart = -1
    private var selectionEnd = -1

    override fun onCreate() {
        super.onCreate()
        captureScope.launch {
            FloatingRecording.state.combine(FloatingRecording.feedback) { _, _ -> Unit }.collect {
                showControls(FloatingRecording.state.value)
            }
        }
    }

    override fun onCreateInputView(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val margin = (12 * resources.displayMetrics.density).toInt()
        setPadding(margin, margin, margin, margin)

        status = TextView(context).also { addView(it) }
        addView(LinearLayout(context).apply {
            primary = Button(context).also { button ->
                addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                button.setOnClickListener {
                    val current = FloatingRecording.state.value
                    if (current?.active == true && current.delivery == TranscriptDelivery.EDITOR) {
                        FloatingRecording.stop(current.id)
                    } else {
                        startDictation(RecorderSource.KEYBOARD)
                    }
                }
            }
            cancel = Button(context).also { button ->
                button.text = "Cancel"
                addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                button.setOnClickListener {
                    FloatingRecording.state.value?.takeIf { it.active && it.delivery == TranscriptDelivery.EDITOR }
                        ?.let { FloatingRecording.cancel(it.id) }
                }
            }
            Button(context).also { button ->
                addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
                button.text = "Switch"
                button.contentDescription = "Switch keyboard"
                button.setOnClickListener {
                    invalidateEditor()
                    if (Build.VERSION.SDK_INT < 28 || !switchToPreviousInputMethod()) {
                        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                    }
                }
            }
        })
        typingPad = TypingPad(context, ::type, ::backspace).also { addView(it) }
        showControls(FloatingRecording.state.value)
    }

    private fun showControls(state: RecordingState?) {
        val recording = state?.takeIf { it.active && it.delivery == TranscriptDelivery.EDITOR }
        status?.text = when (recording?.stage) {
            RecordingStage.OPENING -> if (recording.preparingOffline) "Preparing offline dictation…" else "Opening microphone…"
            RecordingStage.LISTENING -> "Listening · Phone microphone"
            RecordingStage.FINISHING -> "Finishing…"
            RecordingStage.DISCARDING -> "Closing microphone…"
            else -> if (FloatingRecording.feedback.value?.delivery == TranscriptDelivery.EDITOR) {
                "Inserted at cursor"
            } else "Kantha Mic · offline"
        }
        primary?.text = if (recording == null) "Start dictation" else "Stop"
        primary?.isEnabled = if (recording == null) state?.active != true else recording.stage == RecordingStage.LISTENING
        cancel?.visibility = if (recording == null) View.GONE else View.VISIBLE
        cancel?.isEnabled = recording?.stage != RecordingStage.DISCARDING
    }

    private fun startDictation(source: RecorderSource) {
        val editor = currentInputEditorInfo
        val connection = currentInputConnection
        if (!canUseEditor() || editor == null || connection == null) {
            notice("Open a text field with Kantha Mic visible.")
            return
        }
        if (!isEligibleEditor(editor)) {
            notice(if (isPasswordEditor(editor.inputType)) "Dictation is unavailable in password fields."
                else "This field does not support dictation.")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            notice("Allow microphone access in Kantha's App info, then tap the mic again.")
            return
        }
        val id = FloatingRecording.begin(source, TranscriptDelivery.EDITOR) ?: return
        val control = requireNotNull(FloatingRecording.control(id))
        if (!delivery.bind(id, connection, editor)) {
            FloatingRecording.finish(id)
            return
        }

        captureScope.launch {
            var inserted = false
            try {
                val result = captureDictation(applicationContext, id, control)
                if (!control.discarding && !result.isNullOrBlank() && canUseEditor()) {
                    val privateField = editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
                    val draft = withContext(Dispatchers.IO) { Personalization.draft(applicationContext, result) }
                    if (!control.discarding && canUseEditor() && draft.processed.isNotBlank()) {
                        inserted = delivery.insert(id, draft.processed, currentInputConnection, currentInputEditorInfo)
                        if (!inserted) {
                            notice("The text field did not accept the transcript.")
                        } else if (!privateField) {
                            Personalization.show(draft)
                            if (Personalization.historyEnabled(applicationContext)) captureScope.launch(Dispatchers.IO) {
                                runCatching { Personalization.archive(applicationContext, draft) }
                            }
                        }
                    }
                }
            } catch (error: IOException) {
                if (!control.discarding) notice(error.message ?: "Dictation stopped.")
            } catch (_: SecurityException) {
                if (!control.discarding) notice("Android blocked keyboard microphone access.")
            } finally {
                delivery.abandon(id)
                FloatingRecording.finish(id, delivered = if (inserted) TranscriptDelivery.EDITOR else null)
            }
        }
    }

    private fun type(text: String): Boolean =
        canUseEditor() && currentInputConnection?.commitText(text, 1) == true

    private fun backspace() {
        if (!canUseEditor()) return
        val connection = currentInputConnection ?: return
        if (selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd) {
            connection.commitText("", 1)
        } else {
            connection.deleteSurroundingTextInCodePoints(1, 0)
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selectionStart = newSelStart
        selectionEnd = newSelEnd
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private fun canUseEditor(): Boolean = inputViewActive && isInputViewShown && currentInputStarted

    private fun notice(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun invalidateEditor() {
        delivery.invalidate()?.let { FloatingRecording.cancel(it, interrupted = true) }
    }

    private fun stopInputView() {
        inputViewActive = false
        if (visibleKeyboard === this) visibleKeyboard = null
        invalidateEditor()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        invalidateEditor()
        selectionStart = attribute?.initialSelStart ?: -1
        selectionEnd = attribute?.initialSelEnd ?: -1
        typingPad?.resetKeys()
        super.onStartInput(attribute, restarting)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        inputViewActive = true
        visibleKeyboard = this
        showControls(FloatingRecording.state.value)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopInputView()
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        stopInputView()
        super.onWindowHidden()
    }

    override fun onFinishInput() {
        stopInputView()
        super.onFinishInput()
    }

    override fun onUnbindInput() {
        stopInputView()
        super.onUnbindInput()
    }

    override fun onDestroy() {
        stopInputView()
        captureScope.cancel()
        super.onDestroy()
    }

    companion object {
        private var visibleKeyboard: PocketFlowKeyboard? = null

        internal fun startFromFloatingMic(context: Context): Boolean {
            val keyboard = visibleKeyboard?.takeIf { it.canUseEditor() }
            if (keyboard != null) {
                keyboard.startDictation(RecorderSource.FLOATING)
                return true
            }
            val selected = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.let { ComponentName.unflattenFromString(it) }
            if (selected != ComponentName(context, PocketFlowKeyboard::class.java)) return false
            Toast.makeText(context, "Open a text field with Kantha Mic visible.", Toast.LENGTH_SHORT).show()
            return true
        }
    }
}

internal fun isPasswordEditor(inputType: Int): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}
