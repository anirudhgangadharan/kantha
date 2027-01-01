package com.pocketflow.dictation

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONException

internal object TinyAsr {
    private val liveOpened = AtomicBoolean(false)
    val firstLiveOpenPending: Boolean get() = !liveOpened.get()

    fun transcribe(directory: File, samples: FloatArray, model: File = stockModel(directory)): String {
        loadRuntime()
        val batches = readEvents(transcribeNative(model.absolutePath, vadPath(directory), samples))
        return parseTranscript {
            buildString {
                for (index in 0 until batches.length()) appendWords(batches.getJSONArray(index))
            }.trim()
        }
    }

    fun openLive(directory: File): LiveSession = openLive(directory, DecoderSettings())

    fun openLive(
        directory: File, settings: DecoderSettings, model: File = stockModel(directory), measured: Boolean = true,
    ): LiveSession {
        loadRuntime()
        val handle = openLiveNative(model.absolutePath, vadPath(directory), settings.threads, settings.beam)
        if (measured) liveOpened.set(true)
        return LiveSession(handle)
    }

    // Calls are serialized by the recording coroutine.
    class LiveSession(private var handle: Long) : AutoCloseable {
        private var text = LiveText()

        fun push(pcm: ShortArray): String {
            check(handle != 0L)
            text.accept(readEvents(pushLiveNative(handle, pcm)))
            return text.preview()
        }

        fun finish(): String {
            check(handle != 0L)
            text.accept(readEvents(finishLiveNative(handle)))
            return text.finalTranscript()
        }

        fun reset() {
            check(handle != 0L)
            resetLiveNative(handle)
            text = LiveText()
        }

        override fun close() {
            if (handle != 0L) closeLiveNative(handle)
            handle = 0L
        }
    }

    private fun loadRuntime() {
        try {
            System.loadLibrary("pocketflow_tinyasr")
        } catch (error: UnsatisfiedLinkError) {
            throw IOException("The TinyASR runtime could not start on this device.", error)
        }
    }

    private fun stockModel(directory: File) = File(directory, StockPack.english.name)
    private fun vadPath(directory: File) = File(directory, StockPack.vad.name).absolutePath
    private fun readEvents(bytes: ByteArray) = parseTranscript { JSONArray(bytes.toString(Charsets.UTF_8)) }

    private external fun transcribeNative(modelPath: String, vadPath: String, samples: FloatArray): ByteArray
    private external fun openLiveNative(modelPath: String, vadPath: String, threads: Int, beam: Int): Long
    private external fun resetLiveNative(handle: Long)
    private external fun pushLiveNative(handle: Long, pcm: ShortArray): ByteArray
    private external fun finishLiveNative(handle: Long): ByteArray
    private external fun closeLiveNative(handle: Long)
}

internal class LiveText {
    private val committed = StringBuilder()
    private var open: JSONArray? = null
    private var tail: JSONArray? = null

    fun accept(events: JSONArray) = parseTranscript {
        for (index in 0 until events.length()) {
            val event = events.getJSONObject(index)
            when (event.getString("type")) {
                "commit", "replace" -> {
                    if (event.getString("type") == "replace") committed.clear()
                    committed.appendWords(event.getJSONArray("words"))
                    open = null
                    tail = null
                }
                "partial" -> {
                    open = event.getJSONArray("open")
                    tail = event.getJSONArray("tail")
                }
            }
        }
    }

    fun preview(): String = parseTranscript {
        buildString {
            append(committed)
            open?.let { appendWords(it) }
            tail?.let { appendWords(it) }
        }.trim()
    }

    fun finalTranscript(): String = committed.toString().trim()
}

private fun StringBuilder.appendWords(words: JSONArray) {
    for (index in 0 until words.length()) {
        val word = words.getJSONObject(index)
        val text = word.getString("text")
        if (text.isEmpty()) continue
        if (isNotEmpty() && !word.optBoolean("join")) append(' ')
        append(text)
    }
}

private inline fun <T> parseTranscript(block: () -> T): T {
    try {
        return block()
    } catch (error: JSONException) {
        throw IOException("TinyASR returned an unreadable transcript.", error)
    }
}
