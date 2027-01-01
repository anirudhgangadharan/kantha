package com.pocketflow.dictation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val setup by viewModels<ModelSetup>()
    private var pendingBluetooth: Boolean? = null
    private val requestMic = registerForActivityResult(RequestPermission()) { granted ->
        val bluetooth = pendingBluetooth
        pendingBluetooth = null
        if (granted && bluetooth != null) {
            lifecycleScope.launch { lifecycle.withResumed { setup.startLive(bluetooth) } }
        } else if (!granted) {
            setup.microphonePermissionDenied()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingBluetooth = savedInstanceState?.takeIf { it.containsKey("pendingBluetooth") }
            ?.getBoolean("pendingBluetooth")
        enableEdgeToEdge()

        setContent {
            val state by setup.state.collectAsState()
            DisposableEffect(state.benchmarking) {
                if (state.benchmarking) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            KanthaTheme {
                Scaffold { insets ->
                    KanthaScreen(setup, ::startRecording, ::enableFloatingMic, Modifier.padding(insets))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setup.refreshInstalledModels()
        lifecycleScope.launch {
            lifecycle.withResumed {
                val preferences = OverlayPreferences(this@MainActivity)
                if (preferences.read().enabled && Settings.canDrawOverlays(this@MainActivity)) {
                    FloatingMicService.show(this@MainActivity)
                }
            }
        }
    }

    private fun enableFloatingMic() {
        lifecycleScope.launch {
            lifecycle.withResumed {
                if (!Settings.canDrawOverlays(this@MainActivity)) return@withResumed
                val preferences = OverlayPreferences(this@MainActivity)
                preferences.save(preferences.read().copy(enabled = true))
                if (!FloatingMicService.show(this@MainActivity)) {
                    preferences.save(preferences.read().copy(enabled = false))
                    Toast.makeText(this@MainActivity, "Android could not show the floating mic.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingBluetooth?.let { outState.putBoolean("pendingBluetooth", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        setup.discardLive(interrupted = true)
        setup.cancelBenchmark()
        super.onPause()
    }

    private fun startRecording(bluetooth: Boolean) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            setup.startLive(bluetooth)
        } else {
            pendingBluetooth = bluetooth
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
