package com.pocketflow.dictation

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun OverlaySettings(onEnable: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { OverlayPreferences(context) }
    var config by remember(preferences) { mutableStateOf(preferences.read()) }
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val overlayAccess = rememberLauncherForActivityResult(StartActivityForResult()) {
        allowed = Settings.canDrawOverlays(context)
        config = preferences.read()
    }
    val notifications = rememberLauncherForActivityResult(RequestPermission()) { onEnable() }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            config = preferences.read()
            allowed = Settings.canDrawOverlays(context)
        }
        preferences.storage.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.storage.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    Image(
        painterResource(R.drawable.flower_idle), "Floating flower preview",
        Modifier.size(config.size.dp).alpha(config.opacity / 100f),
    )
    Text("Tap the flower to record. Stop types into the current field with Kantha Mic or copies text with another keyboard.")
    if (!allowed) {
        Button(onClick = {
            overlayAccess.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
        }) { Text("Allow display over other apps") }
    } else if (config.enabled) {
        OutlinedButton(onClick = {
            preferences.save(config.copy(enabled = false))
            FloatingMicService.hide(context)
        }) { Text("Hide floating mic") }
    } else {
        Button(onClick = {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else onEnable()
        }) { Text("Show floating mic") }
    }

    Text("Size")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((size, label) in listOf(48 to "Small", 56 to "Medium", 72 to "Large")) {
            FilterChip(selected = config.size == size, onClick = { preferences.save(config.copy(size = size)) },
                label = { Text(label) })
        }
    }
    Text("Opacity")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (value in listOf(60, 90, 100)) {
            FilterChip(selected = config.opacity == value, onClick = { preferences.save(config.copy(opacity = value)) },
                label = { Text("$value%") })
        }
    }
    Text("Appearance")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((theme, label) in listOf(OverlayTheme.SYSTEM to "System", OverlayTheme.LIGHT to "Light", OverlayTheme.DARK to "Dark")) {
            FilterChip(selected = config.theme == theme, onClick = { preferences.save(config.copy(theme = theme)) },
                label = { Text(label) })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Haptic feedback")
        Switch(checked = config.haptics, onCheckedChange = { preferences.save(config.copy(haptics = it)) })
    }

    Text("Keyboard mic", style = MaterialTheme.typography.titleLarge)
    Text("Select Kantha Mic once to type and dictate at the cursor without switching keyboards.")
    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) {
        Text("Manage keyboards")
    }
    OutlinedButton(onClick = { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }) {
        Text("Choose keyboard")
    }
}
