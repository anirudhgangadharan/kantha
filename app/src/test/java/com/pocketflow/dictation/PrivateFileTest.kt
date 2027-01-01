package com.pocketflow.dictation

import java.io.File
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrivateFileTest {
    @Test
    fun authenticatedStorageRestoresAndDeletesWithoutPlaintext() {
        val app = RuntimeEnvironment.getApplication()
        val key = SecretKeySpec(ByteArray(32) { 12 }, "AES")
        val store = PrivateFile(app, "fixture.enc", "fixture", key)
        val raw = "Synthetic correction and transcript".toByteArray()
        store.write(raw)
        val disk = File(app.noBackupFilesDir, "fixture.enc")
        val before = disk.readBytes()
        assertFalse(String(before).contains(String(raw)))
        assertArrayEquals(raw, PrivateFile(app, "fixture.enc", "fixture", key).read())
        store.write(raw)
        assertFalse(before.contentEquals(disk.readBytes()))
        assertThrows(AEADBadTagException::class.java) {
            PrivateFile(app, "fixture.enc", "fixture", SecretKeySpec(ByteArray(32) { 13 }, "AES")).read()
        }
        store.delete()
        assertNull(store.read())
    }
}
