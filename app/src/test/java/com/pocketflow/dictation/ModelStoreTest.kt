package com.pocketflow.dictation

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val english = "English model fixture".toByteArray()
    private val vad = "Voice detector fixture".toByteArray()
    private val englishArchive = zip(english)
    private val vadArchive = zip(vad)
    private val englishFile = spec("english.tzf.gz", english, englishArchive)
    private val vadFile = spec("detector.onnx.gz", vad, vadArchive)

    @Test
    fun importsPairAndReopensAfterRestart() {
        val root = temporaryFolder.newFolder()
        val store = store(root)
        assertNull(store.readyDirectory())
        // Simulate temporary files left by process death during a previous install.
        File(root, ".staging").mkdir()
        File(root, ".staging/incoming.gz").writeText("partial bytes")
        store.install(::validInput)
        assertInstalled(root)
    }

    @Test
    fun rejectedArchiveDoesNotReplacePair() {
        val root = temporaryFolder.newFolder()
        store(root).install(::validInput)
        val corrupt = vadArchive.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val failures = listOf(
            "SHA-256 mismatch" to corrupt,
            "truncated" to vadArchive.copyOf(vadArchive.size - 1),
            "oversized" to (vadArchive + 1.toByte()),
        )
        for ((expectedError, archive) in failures) {
            val error = assertThrows(IOException::class.java) {
                store(root).install(open = { file ->
                    if (file == vadFile) archive.inputStream() else validInput(file)
                })
            }
            org.junit.Assert.assertTrue(error.message.orEmpty().contains(expectedError))
            assertInstalled(root)
        }
    }

    @Test
    fun interruptedTransferAndCancellationPreservePair() {
        val root = temporaryFolder.newFolder()
        store(root).install(::validInput)
        assertThrows(IOException::class.java) {
            store(root).install(open = { file ->
                if (file == vadFile) object : InputStream() {
                    override fun read(): Int = throw IOException("Transfer interrupted.")
                } else validInput(file)
            })
        }
        assertInstalled(root)

        var openedSecondFile = false
        assertThrows(CancellationException::class.java) {
            store(root).install(
                open = { file ->
                    openedSecondFile = file == vadFile
                    validInput(file)
                },
                checkpoint = { if (openedSecondFile) throw CancellationException() },
            )
        }
        assertInstalled(root)
    }

    @Test
    fun initialFailureDoesNotPublishPartialPack() {
        val root = temporaryFolder.newFolder()
        assertThrows(IOException::class.java) {
            store(root).install(open = { file ->
                if (file == vadFile) byteArrayOf().inputStream() else validInput(file)
            })
        }
        assertNull(store(root).readyDirectory())
        assertFalse(File(root, ".staging").exists())
    }

    @Test
    fun invalidSameLengthInstalledPackCanBeRepaired() {
        val root = temporaryFolder.newFolder()
        val store = store(root)
        store.install(::validInput)
        File(store.verifiedDirectory {}, vadFile.name).writeBytes(ByteArray(vad.size))
        assertThrows(IOException::class.java) { store.verifiedDirectory {} }
        store.install(::validInput)
        assertInstalled(root)
        store.verifiedDirectory {}
    }

    private fun store(root: File) = ModelStore(root, "fixture", listOf(englishFile, vadFile))

    private fun validInput(file: ModelFile): InputStream =
        (if (file == englishFile) englishArchive else vadArchive).inputStream()

    private fun assertInstalled(root: File) {
        val installed = requireNotNull(store(root).readyDirectory())
        assertEquals("fixture", installed.name)
        assertArrayEquals(english, File(installed, englishFile.name).readBytes())
        assertArrayEquals(vad, File(installed, vadFile.name).readBytes())
        assertFalse(File(root, ".staging").exists())
    }

    private fun zip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { buffer ->
        GZIPOutputStream(buffer).use { it.write(bytes) }
    }.toByteArray()

    private fun spec(name: String, raw: ByteArray, zipped: ByteArray): ModelFile {
        fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return ModelFile(name, zipped.size.toLong(), raw.size.toLong(), hash(zipped), hash(raw))
    }
}
