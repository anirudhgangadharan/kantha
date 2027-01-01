package com.pocketflow.dictation

import android.content.ComponentName
import android.content.Intent
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherTest {
    @Test
    fun offlineBuildIdentityAndDecoderDefaults() {
        val app = RuntimeEnvironment.getApplication()
        val offlineId = "com.pocketflow.dictation"
        if (BuildConfig.FLAVOR == "offline") {
            assertEquals(if (developerTools) "$offlineId.developer" else offlineId, app.packageName)
            assertFalse(app.checkSelfPermission(android.Manifest.permission.INTERNET) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED)
        }
        assertEquals(1, DecoderSettings().threads)
        assertEquals(4, DecoderSettings().beam)
    }

    @Test
    fun launcherResolvesToMainActivityAndResumes() {
        val app = RuntimeEnvironment.getApplication()
        val launchIntent = requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
        assertEquals(Intent.ACTION_MAIN, launchIntent.action)
        assertEquals(ComponentName(app, MainActivity::class.java), launchIntent.component)

        Robolectric.buildActivity(MainActivity::class.java, launchIntent).setup().use { controller ->
            assertEquals(Lifecycle.State.RESUMED, controller.get().lifecycle.currentState)
        }
    }
}
