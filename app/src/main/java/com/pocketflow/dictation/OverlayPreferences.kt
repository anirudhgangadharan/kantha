package com.pocketflow.dictation

import android.content.Context
import android.content.res.Configuration
import kotlin.math.roundToInt

internal enum class OverlayTheme { SYSTEM, LIGHT, DARK }

internal data class OverlayConfig(
    val enabled: Boolean = false,
    val dockRight: Boolean = true,
    val vertical: Float = .52f,
    val size: Int = 56,
    val opacity: Int = 90,
    val haptics: Boolean = true,
    val theme: OverlayTheme = OverlayTheme.SYSTEM,
) {
    fun isDark(context: Context) = when (theme) {
        OverlayTheme.SYSTEM -> context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        OverlayTheme.LIGHT -> false
        OverlayTheme.DARK -> true
    }
}

internal class OverlayPreferences(context: Context) {
    val storage = context.getSharedPreferences("floating_mic", Context.MODE_PRIVATE)

    fun read() = OverlayConfig(
        enabled = storage.getBoolean("enabled", false),
        dockRight = storage.getBoolean("dock_right", true),
        vertical = storage.getFloat("vertical", .52f).coerceIn(0f, 1f),
        size = storage.getInt("size", 56).coerceIn(48, 72),
        opacity = storage.getInt("opacity", 90).coerceIn(55, 100),
        haptics = storage.getBoolean("haptics", true),
        theme = OverlayTheme.entries.firstOrNull { it.name == storage.getString("theme", null) }
            ?: OverlayTheme.SYSTEM,
    )

    fun save(config: OverlayConfig) {
        storage.edit().putBoolean("enabled", config.enabled).putBoolean("dock_right", config.dockRight)
            .putFloat("vertical", config.vertical).putInt("size", config.size).putInt("opacity", config.opacity)
            .putBoolean("haptics", config.haptics).putString("theme", config.theme.name).apply()
    }
}

internal class DockArea(val width: Int, val height: Int, val windowWidth: Int, val windowHeight: Int) {
    val maxX = (width - windowWidth).coerceAtLeast(0)
    val maxY = (height - windowHeight).coerceAtLeast(0)
    fun horizontal(right: Boolean) = if (right) maxX else 0
    fun vertical(fraction: Float) = (maxY * fraction.coerceIn(0f, 1f)).roundToInt()
    fun snapRight(x: Int) = x.coerceIn(0, maxX) * 2 >= maxX
    fun fraction(y: Int) = if (maxY == 0) 0f else y.coerceIn(0, maxY).toFloat() / maxY
}
