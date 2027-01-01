package com.pocketflow.dictation

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal data class ModelFile(
    val archiveName: String,
    val archiveBytes: Long,
    val expandedBytes: Long,
    val sha256: String,
    val expandedSha256: String,
) {
    val name get() = archiveName.removeSuffix(".gz")
}

internal object StockPack {
    const val revision = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    val english = ModelFile(
        "en-ru-uk.tzf.gz", 33_400_935, 38_257_705,
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
        "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69",
    )
    val vad = ModelFile(
        "silero_vad.onnx.gz", 1_936_861, 2_204_103,
        "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    )
    val files = listOf(english, vad)
}

internal class ModelStore(
    private val root: File,
    revision: String = StockPack.revision,
    private val files: List<ModelFile> = StockPack.files,
) {
    private val installed = File(root, revision)
    val requiredSpace: Long get() = files.sumOf { it.expandedBytes } + files.maxOf { it.archiveBytes }

    fun readyDirectory(): File? = installed.takeIf { directory ->
        files.all { spec ->
            File(directory, spec.name).let { it.isFile && it.length() == spec.expandedBytes }
        }
    }

    fun verifiedDirectory(checkpoint: () -> Unit): File {
        if (!validInstallation(checkpoint)) {
            throw IOException("The installed model files are missing or damaged. Re-import the official files.")
        }
        return installed
    }

    fun ensureDirectory(open: (ModelFile) -> InputStream, checkpoint: () -> Unit): File =
        synchronized(installLock) {
            if (!validInstallation(checkpoint)) {
                install(open, checkpoint)
                return@synchronized verifiedDirectory(checkpoint)
            }
            installed
        }

    private fun validInstallation(checkpoint: () -> Unit): Boolean =
        readyDirectory() != null && files.all { spec ->
            val digest = MessageDigest.getInstance("SHA-256")
            File(installed, spec.name).inputStream().buffered().use { input ->
                copyExactly(input, spec.expandedBytes, checkpoint, { buffer, size -> digest.update(buffer, 0, size) })
            }
            digest.toHex() == spec.expandedSha256
        }

    private fun MessageDigest.toHex(): String = digest().joinToString("") { "%02x".format(it) }

    private companion object {
        val installLock = Any()
    }

    fun install(open: (ModelFile) -> InputStream, checkpoint: () -> Unit = {}): Unit = synchronized(installLock) {
        checkpoint()
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Model storage is unavailable.")
        val staging = File(root, ".staging")
        if (!staging.deleteRecursively() || !staging.mkdir()) throw IOException("Cannot prepare model storage.")
        try {
            if (root.usableSpace < requiredSpace) throw IOException("Not enough space for model setup.")
            val archive = File(staging, "incoming.gz")
            for (spec in files) {
                checkpoint()
                val digest = MessageDigest.getInstance("SHA-256")
                open(spec).use { input ->
                    archive.outputStream().buffered().use { output ->
                        copyExactly(input, spec.archiveBytes, checkpoint) { buffer, size ->
                            digest.update(buffer, 0, size)
                            output.write(buffer, 0, size)
                        }
                    }
                }
                val hash = digest.toHex()
                if (hash != spec.sha256) throw IOException("SHA-256 mismatch for ${spec.archiveName}.")
                File(staging, spec.name).outputStream().use { output ->
                    GZIPInputStream(archive.inputStream().buffered()).use { input ->
                        copyExactly(input, spec.expandedBytes, checkpoint) { buffer, size ->
                            output.write(buffer, 0, size)
                        }
                    }
                    output.fd.sync()
                }
                if (!archive.delete()) throw IOException("Cannot remove temporary model archive.")
            }
            checkpoint()
            // A validated reinstall of the same pinned revision contains identical bytes.
            if (!validInstallation(checkpoint)) {
                if (!installed.deleteRecursively()) throw IOException("Cannot replace damaged models.")
                // Publish both verified files with a single directory rename.
                Files.move(staging.toPath(), installed.toPath(), ATOMIC_MOVE)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun copyExactly(
        input: InputStream,
        expected: Long,
        checkpoint: () -> Unit,
        write: (ByteArray, Int) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var remaining = expected
        while (remaining > 0) {
            checkpoint()
            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (count <= 0) throw IOException("Model file is truncated.")
            write(buffer, count)
            remaining -= count
        }
        checkpoint()
        if (input.read() != -1) throw IOException("Model file is oversized.")
    }
}

internal val hasBundledModels = BuildConfig.FLAVOR == "offline" && BuildConfig.BUILD_TYPE != "developer"

internal fun ModelStore.prepareForDictation(
    context: Context, checkpoint: () -> Unit, onPreparing: () -> Unit = {},
): File = if (hasBundledModels) {
    ensureDirectory(open = { model ->
        onPreparing()
        context.assets.open("models/${model.archiveName}.pack")
    }, checkpoint = checkpoint)
} else verifiedDirectory(checkpoint)
