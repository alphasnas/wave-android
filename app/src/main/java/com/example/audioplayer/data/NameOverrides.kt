package com.example.audioplayer.data

import android.content.Context
import android.content.SharedPreferences

internal object NameOverrides {
    const val PREFIX = "name_override:"
    private const val MIGRATED = "name_overrides_migrated"

    @Synchronized
    fun preferences(context: Context): SharedPreferences {
        val prefs = context.getSharedPreferences(PrefKeys.NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(MIGRATED, false)) {
            val editor = prefs.edit()
            context.getSharedPreferences("wave_translation_overrides", Context.MODE_PRIVATE).all.forEach { (key, value) ->
                if (key.startsWith("v2:") && value is String && !prefs.contains(PREFIX + key)) {
                    editor.putString(PREFIX + key, value)
                }
            }
            editor.putBoolean(MIGRATED, true).apply()
        }
        return prefs
    }
}
