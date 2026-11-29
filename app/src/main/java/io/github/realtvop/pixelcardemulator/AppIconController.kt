package io.github.realtvop.pixelcardemulator

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

private const val AppIconPreferences = "app_icon"
private const val PreviousShowHiddenIconKey = "previous_show_hidden_icon_apps_enabled"
private const val ShowHiddenIconAppsEnabled = "show_hidden_icon_apps_enabled"

/** Controls whether the launcher activity alias is visible in the app drawer. */
class AppIconController(private val context: Context) {
    private val launcher = ComponentName(context, "${context.packageName}.LauncherAlias")
    private val packageManager = context.packageManager
    private val preferences = context.getSharedPreferences(AppIconPreferences, Context.MODE_PRIVATE)

    val isHidden: Boolean
        get() = packageManager.getComponentEnabledSetting(launcher) in setOf(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        )

    fun setHidden(hidden: Boolean): Boolean {
        if (hidden) {
            if (!disableSyntheticHiddenAppIcon()) return false
            setLauncherEnabled(false)
            return isHidden
        }
        setLauncherEnabled(true)
        restoreSyntheticHiddenAppIcon()
        return !isHidden
    }

    private fun setLauncherEnabled(enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        packageManager.setComponentEnabledSetting(
            launcher,
            state,
            PackageManager.DONT_KILL_APP,
        )
    }

    private fun disableSyntheticHiddenAppIcon(): Boolean {
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val resolver = context.contentResolver
        val current = Settings.Global.getInt(resolver, ShowHiddenIconAppsEnabled, 1)
        val updated = runCatching {
            Settings.Global.putInt(resolver, ShowHiddenIconAppsEnabled, 0)
        }.getOrDefault(false)
        if (updated && current != 0 && !preferences.contains(PreviousShowHiddenIconKey)) {
            preferences.edit().putInt(PreviousShowHiddenIconKey, current).apply()
        }
        return updated
    }

    private fun restoreSyntheticHiddenAppIcon() {
        if (!preferences.contains(PreviousShowHiddenIconKey)) return
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val previous = preferences.getInt(PreviousShowHiddenIconKey, 1)
        val restored = runCatching {
            Settings.Global.putInt(context.contentResolver, ShowHiddenIconAppsEnabled, previous)
        }.getOrDefault(false)
        if (restored) {
            preferences.edit().remove(PreviousShowHiddenIconKey).apply()
        }
    }
}
