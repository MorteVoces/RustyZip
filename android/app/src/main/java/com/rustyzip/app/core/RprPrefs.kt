package com.rustyzip.app.core

import android.content.Context
import com.rustyzip.app.ui.theme.AppThemeOption
import com.rustyzip.app.ui.theme.SurfaceMode
import java.io.File

object RprPrefs {
    private const val PREFS_NAME = "rpr_prefs"
    private const val KEY_LAST_DEST_DIR = "last_dest_dir"
    private const val KEY_THEME = "app_theme"
    private const val KEY_SURFACE_MODE = "app_surface_mode"
    private const val KEY_DEFAULT_RECOVERY_PERCENT = "default_recovery_percent"
    private const val KEY_DEFAULT_AUTO_VERIFY = "default_auto_verify"
    private const val KEY_AUTO_PHONE_MODE_LIVE = "auto_phone_mode_live_screen"

    fun defaultOutputDir(): File {
        val dir = File(StorageModule.storageRoot, "Download/RustyZip")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLastDestDir(context: Context): File {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LAST_DEST_DIR, null)
        if (!saved.isNullOrBlank()) {
            val f = File(saved)
            if (f.exists() && f.isDirectory) return f
        }
        return defaultOutputDir()
    }

    fun setLastDestDir(context: Context, dir: File) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_DEST_DIR, dir.absolutePath).apply()
    }

    fun getTheme(context: Context): AppThemeOption {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppThemeOption.fromId(prefs.getString(KEY_THEME, null))
    }

    fun setTheme(context: Context, theme: AppThemeOption) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_THEME, theme.id).apply()
    }

    fun getSurfaceMode(context: Context): SurfaceMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SurfaceMode.fromId(prefs.getString(KEY_SURFACE_MODE, null))
    }

    fun setSurfaceMode(context: Context, mode: SurfaceMode) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SURFACE_MODE, mode.id).apply()
    }

    /** -1 = Auto (3–5%), 0 = Off, 5 = 5%, 10 = 10% */
    fun getDefaultRecoveryPercent(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_DEFAULT_RECOVERY_PERCENT, -1)
    }

    fun setDefaultRecoveryPercent(context: Context, percent: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_DEFAULT_RECOVERY_PERCENT, percent).apply()
    }

    /** Turn the PC's Phone Mode on when Live Screen opens and back off on return. */
    fun getAutoPhoneModeOnLiveScreen(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_PHONE_MODE_LIVE, true)
    }

    fun setAutoPhoneModeOnLiveScreen(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_PHONE_MODE_LIVE, enabled).apply()
    }

    fun getDefaultAutoVerify(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DEFAULT_AUTO_VERIFY, true)
    }

    fun setDefaultAutoVerify(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_DEFAULT_AUTO_VERIFY, enabled).apply()
    }
}
