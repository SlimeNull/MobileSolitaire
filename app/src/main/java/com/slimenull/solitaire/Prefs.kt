package com.slimenull.solitaire

import android.content.Context

class Stats(
    var played: Int = 0,
    var won: Int = 0,
    var bestTimeMs: Long = 0,
    var bestScore: Int = 0,
    var streak: Int = 0,
    var longestStreak: Int = 0,
    var totalWinTimeMs: Long = 0,
) {
    val winRate get() = if (played == 0) 0 else (won * 100 + played / 2) / played
    val averageWinMs get() = if (won == 0) 0L else totalWinTimeMs / won
}

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("spider", Context.MODE_PRIVATE)

    var sound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) = sp.edit().putBoolean("sound", v).apply()
    var vibration: Boolean
        get() = sp.getBoolean("vibration", true)
        set(v) = sp.edit().putBoolean("vibration", v).apply()
    var tapToMove: Boolean
        get() = sp.getBoolean("tapToMove", true)
        set(v) = sp.edit().putBoolean("tapToMove", v).apply()
    var showHud: Boolean
        get() = sp.getBoolean("showHud", true)
        set(v) = sp.edit().putBoolean("showHud", v).apply()
    var theme: Int
        get() = sp.getInt("theme", 0).coerceIn(0, THEMES.size - 1)
        set(v) = sp.edit().putInt("theme", v).apply()
    var back: Int
        get() = sp.getInt("back", 0).coerceIn(0, BACKS.size - 1)
        set(v) = sp.edit().putInt("back", v).apply()
    var savedGame: String?
        get() = sp.getString("game", null)
        set(v) = sp.edit().putString("game", v).apply()

    fun stats(suits: Int) = Stats(
        sp.getInt("s$suits.played", 0),
        sp.getInt("s$suits.won", 0),
        sp.getLong("s$suits.bestTime", 0),
        sp.getInt("s$suits.bestScore", 0),
        sp.getInt("s$suits.streak", 0),
        sp.getInt("s$suits.longest", 0),
        sp.getLong("s$suits.totalWin", 0),
    )

    fun saveStats(suits: Int, s: Stats) {
        sp.edit()
            .putInt("s$suits.played", s.played)
            .putInt("s$suits.won", s.won)
            .putLong("s$suits.bestTime", s.bestTimeMs)
            .putInt("s$suits.bestScore", s.bestScore)
            .putInt("s$suits.streak", s.streak)
            .putInt("s$suits.longest", s.longestStreak)
            .putLong("s$suits.totalWin", s.totalWinTimeMs)
            .apply()
    }

    fun resetStats() = listOf(1, 2, 4).forEach { saveStats(it, Stats()) }
}
