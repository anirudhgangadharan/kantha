package com.pocketflow.dictation

import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BundledModelsTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun packagedModelsAreConsumerOnlyAndFirstUseNeedsNoExternalFiles() {
        val app = RuntimeEnvironment.getApplication()
        val expected = BuildConfig.FLAVOR == "offline" && BuildConfig.BUILD_TYPE != "developer"
        assertEquals(expected, hasBundledModels)
        val assets = app.assets.list("models").orEmpty().toSet()
        assertEquals(if (expected) StockPack.files.map { it.archiveName + ".pack" }.toSet() else emptySet<String>(), assets)
        if (!expected) return

        val root = temporaryFolder.newFolder()
        val store = ModelStore(root)
        assertNull(store.readyDirectory())
        var preparing = false
        assertThrows(CancellationException::class.java) {
            store.prepareForDictation(app, checkpoint = {
                if (preparing) throw CancellationException()
            }) { preparing = true }
        }
        assertNull(store.readyDirectory())
        assertFalse(File(root, ".staging").exists())
        // A process exit can leave a staging file. A new setup replaces it.
        File(root, ".staging").mkdir()
        File(root, ".staging/incoming.gz").writeText("interrupted copy")
        val installed = store.prepareForDictation(app, checkpoint = {})
        assertEquals(StockPack.files.map { it.expandedBytes },
            StockPack.files.map { File(installed, it.name).length() })
        assertEquals(installed, ModelStore(root).prepareForDictation(app, checkpoint = {}) {
            error("A valid previously installed pack must be reused.")
        })
    }
}
