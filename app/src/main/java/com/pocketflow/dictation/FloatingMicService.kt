package com.pocketflow.dictation

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class FloatingMicService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferences: OverlayPreferences
    private var overlay: FloatingMicWindow? = null
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (preferences.read().enabled) redraw() else stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        preferences = OverlayPreferences(this)
        preferences.storage.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == HIDE || !Settings.canDrawOverlays(this) || !preferences.read().enabled) {
            disable()
            return START_NOT_STICKY
        }
        if (overlay != null) return START_NOT_STICKY

        val close = Intent(this, FloatingMicService::class.java).setAction(HIDE)
        val notification = FloatingNotifications.builder(this, "Kantha floating mic", "Tap the flower to start offline dictation")
            .setContentIntent(FloatingNotifications.activity(this, 70, Intent(this, MainActivity::class.java)))
            .addAction(Notification.Action.Builder(null, "Hide", FloatingNotifications.service(this, 70, close)).build())
            .build()

        try {
            ServiceCompat.startForeground(
                this, 700, notification,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
            overlay = FloatingMicWindow(this, preferences, ::disable)
            redraw()
        } catch (_: RuntimeException) {
            disable()
            return START_NOT_STICKY
        }

        scope.launch {
            FloatingRecording.state.combine(FloatingRecording.feedback) { _, _ -> Unit }.collect { redraw() }
        }
        scope.launch {
            while (Settings.canDrawOverlays(this@FloatingMicService)) delay(750)
            disable()
        }
        return START_NOT_STICKY
    }

    private fun redraw() {
        val window = overlay ?: return
        if (!Settings.canDrawOverlays(this)) {
            disable()
            return
        }
        try {
            window.render(FloatingRecording.state.value)
        } catch (_: RuntimeException) {
            disable()
        }
    }

    private fun disable() {
        val config = preferences.read()
        if (config.enabled) preferences.save(config.copy(enabled = false))
        FloatingRecording.cancelOverlay()
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        redraw()
    }

    override fun onDestroy() {
        scope.cancel()
        preferences.storage.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        FloatingRecording.cancelOverlay()
        overlay?.close()
        overlay = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val HIDE = "hide"

        fun show(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, FloatingMicService::class.java))
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }

        fun hide(context: Context) {
            FloatingRecording.cancelOverlay()
            context.stopService(Intent(context, FloatingMicService::class.java))
        }
    }
}
