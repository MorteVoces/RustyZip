package com.rpr.rustyphonerar.core

import android.content.Context
import java.io.File

object RprPrefs {
    private const val PREFS_NAME = "rpr_prefs"
    private const val KEY_LAST_DEST_DIR = "last_dest_dir"

    fun defaultOutputDir(): File {
        val dir = File(StorageModule.storageRoot, "Download/RustyPhoneRar")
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
}
