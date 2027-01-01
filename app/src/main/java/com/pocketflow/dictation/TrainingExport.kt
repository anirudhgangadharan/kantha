package com.pocketflow.dictation

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

internal data class TrainingRow(
    val id: String, val split: String, val session: String, val prompt: String, val filename: String, val text: String,
)

internal data class TrainingClip(val row: TrainingRow, val uri: Uri, val samples: Int, val hash: String)

internal data class TrainingExport(val clips: List<TrainingClip>) {
    val summary: String get() = splits.joinToString(" · ") { split ->
        val entries = clips.filter { it.row.split == split }
        String.format(Locale.ROOT, "%s %d clips / %.1f min", split, entries.size, entries.sumOf { it.samples } / 960000.0)
    }

    val pilotReady: Boolean get() = clips.filter { it.row.split == "train" }.sumOf { it.samples.toLong() } >= 28_800_000 &&
        clips.filter { it.row.split == "dev" }.sumOf { it.samples.toLong() } >= 4_800_000
}

private val splits = listOf("train", "dev", "test")

internal fun trainingRows(manifest: String): List<TrainingRow> {
    val lines = manifest.lineSequence().filter { it.isNotBlank() }.toList()
    if (lines.firstOrNull() != "id\tsplit\tsession\tprompt\tfile\ttext") throw IOException("Invalid dataset.tsv header.")
    val ids = mutableSetOf<String>()
    val splitsByToken = mutableMapOf<Pair<String, String>, String>()
    return lines.drop(1).mapIndexed { index, line ->
        val cols = line.split('\t', limit = 6).map(String::trim)
        if (cols.size != 6 || cols.any(String::isBlank)) throw IOException("Missing data in row ${index + 2}.")
        val (id, split, session, prompt, file) = cols
        val text = cols[5]
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,64}")) || !ids.add(id) || split !in splits ||
            '/' in file || '\\' in file || VoiceBaseline.words(text).isEmpty()
        ) throw IOException("Invalid ID, split, filename or transcript in row ${index + 2}.")
        val tokens = listOf("session" to session.lowercase(Locale.ROOT), "prompt" to prompt.lowercase(Locale.ROOT),
            "text" to VoiceBaseline.words(text).joinToString(" "))
        for (token in tokens) {
            val existing = splitsByToken.putIfAbsent(token, split)
            if (existing != null && existing != split) throw IOException("A session, prompt or transcript spans two splits.")
        }
        TrainingRow(id, split, session, prompt, file, text)
    }.also { if (it.isEmpty()) throw IOException("dataset.tsv has no selected pairs.") }
}

internal fun checkTrainingExport(
    context: Context, tree: Uri, checkpoint: () -> Unit, progress: (Int) -> Unit,
): TrainingExport {
    val resolver = context.contentResolver
    val files = mutableMapOf<String, Uri>()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)
        ?.use { cursor ->
            while (cursor.moveToNext()) {
                checkpoint()
                val name = cursor.getString(1) ?: continue
                if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val previous = files.put(name, DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)))
                if (previous != null) throw IOException("The folder contains duplicate file names.")
            }
        } ?: throw IOException("Could not read the training folder.")
    val manifest = files["dataset.tsv"] ?: throw IOException("Choose a folder containing dataset.tsv.")
    val bytes = resolver.openInputStream(manifest)?.use { stream ->
        val buffer = ByteArray(256 * 1024 + 1)
        var size = 0
        while (size < buffer.size) {
            val n = stream.read(buffer, size, buffer.size - size)
            if (n <= 0) break
            size += n
        }
        if (size == buffer.size) throw IOException("dataset.tsv is too large.")
        buffer.copyOf(size)
    } ?: throw IOException("Could not open dataset.tsv.")
    val uniqueAudio = mutableSetOf<String>()
    return TrainingExport(trainingRows(bytes.toString(Charsets.UTF_8)).mapIndexed { index, row ->
        checkpoint()
        progress(index + 1)
        val uri = files[row.filename] ?: throw IOException("An audio file listed in dataset.tsv is missing.")
        val pcm = trainingPcm(context, uri, checkpoint)
        val hash = pcm.sha256()
        if (!uniqueAudio.add(hash)) throw IOException("Two pairs contain the same audio.")
        TrainingClip(row, uri, pcm.size / 2, hash)
    })
}

internal fun writeTrainingExport(context: Context, output: Uri, batch: TrainingExport, checkpoint: () -> Unit) {
    val resolver = context.contentResolver
    val stream = resolver.openOutputStream(output) ?: throw IOException("Could not create the export.")
    try {
        ZipOutputStream(stream).use { zip ->
            val manifests = splits.associateWith { StringBuilder() }
            val dataset = StringBuilder("id\tsplit\tsession\tprompt\tfile\ttext\n")
            for (clip in batch.clips) {
                checkpoint()
                val pcm = trainingPcm(context, clip.uri, checkpoint)
                if (pcm.sha256() != clip.hash) throw IOException("Audio changed since validation. Check the folder again.")
                val name = "audio/${clip.row.id}.wav"
                zip.putNextEntry(ZipEntry(name))
                zip.write(waveHeader(pcm.size))
                zip.write(pcm)
                zip.closeEntry()
                dataset.appendLine(listOf(
                    clip.row.id, clip.row.split, clip.row.session, clip.row.prompt, name, clip.row.text,
                ).joinToString("\t") { value ->
                    if (value.any { it == '\t' || it == '"' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
                })
                manifests.getValue(clip.row.split).appendLine(JSONObject().put("id", clip.row.id)
                    .put("audio", name).put("text", clip.row.text).put("pcm_sha256", clip.hash).toString())
            }
            for ((split, json) in manifests) {
                zip.putNextEntry(ZipEntry("$split.jsonl"))
                zip.write(json.toString().toByteArray())
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("dataset.tsv"))
            zip.write(dataset.toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("summary.json"))
            zip.write(JSONObject().put("pilot_ready", batch.pilotReady)
                .put("pairs", JSONObject(splits.associateWith { split -> batch.clips.count { it.row.split == split } }))
                .toString().toByteArray())
            zip.closeEntry()
        }
    } catch (error: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, output) }
        throw error
    }
}

private fun trainingPcm(context: Context, uri: Uri, checkpoint: () -> Unit): ByteArray {
    val samples = SavedAudio.read(context, uri, checkpoint)
    if (samples.size !in 8000..480000) throw IOException("Training clips must be 0.5 to 30 seconds long.")
    val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    for (sample in samples) buffer.putShort((sample * 32768f).toInt().coerceIn(-32768, 32767).toShort())
    return buffer.array()
}

private fun waveHeader(bytes: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    .put("RIFF".toByteArray()).putInt(bytes + 36).put("WAVEfmt ".toByteArray())
    .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
    .put("data".toByteArray()).putInt(bytes).array()

private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
