package com.pocketflow.dictation

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

internal fun isEligibleEditor(editor: EditorInfo): Boolean =
    editor.packageName?.isNotEmpty() == true &&
        (editor.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
        !isPasswordEditor(editor.inputType)

internal class EditorDelivery {
    private var target: Target? = null

    private data class EditorKey(val packageName: String?, val fieldId: Int, val inputType: Int)
    private data class Target(val id: Long, val connection: InputConnection, val key: EditorKey)

    fun bind(id: Long, connection: InputConnection, editor: EditorInfo): Boolean {
        if (target != null || !isEligibleEditor(editor)) return false
        target = Target(id, connection, editor.key())
        return true
    }

    // Drop the old editor even when Android restarts input for a field with identical metadata.
    fun invalidate(): Long? {
        val id = target?.id
        target = null
        return id
    }

    fun abandon(id: Long) {
        if (target?.id == id) target = null
    }

    fun insert(id: Long, text: String, connection: InputConnection?, editor: EditorInfo?): Boolean {
        val original = target?.takeIf { it.id == id } ?: return false
        target = null // Consume before the editor call. A failed commit is never retried.
        if (text.isBlank() || connection !== original.connection ||
            editor == null || !isEligibleEditor(editor) || editor.key() != original.key
        ) return false
        val payload = text.replace(lineBreak, " ").trim()
        if (payload.isEmpty()) return false
        return try {
            original.connection.commitText(payload, 1)
        } catch (_: RuntimeException) {
            false
        }
    }

    private companion object {
        val lineBreak = Regex("[\r\n\u2028\u2029]+")
    }

    private fun EditorInfo.key() = EditorKey(packageName, fieldId, inputType)
}
