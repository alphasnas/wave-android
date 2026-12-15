package com.example.audioplayer.data

import android.content.Context

/** Last listening positions, keyed by the same document URI used for playback. */
internal class ResumePositions(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("wave_resume_positions", Context.MODE_PRIVATE)

    fun find(id: String, durationMs: Long): Long? = usablePosition(prefs.getLong(id, 0L), durationMs)

    fun record(id: String, positionMs: Long, durationMs: Long) {
        if (positionMs < MIN_POSITION_MS) return
        val position = usablePosition(positionMs, durationMs)
        if (position == null) clear(id)
        else if (prefs.getLong(id, 0L) != position) prefs.edit().putLong(id, position).apply()
    }

    fun clear(id: String) {
        if (prefs.contains(id)) prefs.edit().remove(id).apply()
    }

    fun backup(): Map<String, Long> = buildMap {
        for ((id, value) in prefs.all) {
            if (value is Long && value >= MIN_POSITION_MS) put(id, value)
        }
    }

    fun restore(positions: Map<String, Long>) {
        if (positions.isEmpty()) return
        val editor = prefs.edit()
        for ((id, position) in positions) editor.putLong(id, position)
        editor.apply()
    }

    companion object {
        const val MIN_POSITION_MS = 3_000L
        private const val END_GAP_MS = 2_000L

        fun usablePosition(positionMs: Long, durationMs: Long): Long? = positionMs.takeIf {
            it >= MIN_POSITION_MS && (durationMs <= 0 || it < durationMs - END_GAP_MS)
        }
    }
}
