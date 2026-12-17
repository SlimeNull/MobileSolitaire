package com.slimenull.solitaire

import android.content.Context
import com.slimenull.solitaire.game.GameType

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
    var showHud: Boolean
        get() = sp.getBoolean("showHud", true)
        set(v) = sp.edit().putBoolean("showHud", v).apply()
    var theme: Int
        get() = sp.getInt("theme", 0).coerceIn(0, THEMES.size - 1)
        set(v) = sp.edit().putInt("theme", v).apply()
    var back: Int
        get() = sp.getInt("back", 0).coerceIn(0, BACKS.size - 1)
        set(v) = sp.edit().putInt("back", v).apply()
    var winnableOnly: Boolean
        get() = sp.getBoolean("winnableOnly", true)
        set(v) = sp.edit().putBoolean("winnableOnly", v).apply()
    fun recentDeals(key: String): List<Long> =
        sp.getString("recent.$key", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
    fun setRecentDeals(key: String, seeds: List<Long>) = sp.edit().putString("recent.$key", seeds.joinToString(",")).apply()
    var lastType: String?
        get() = sp.getString("lastType", null)
        set(v) = sp.edit().putString("lastType", v).apply()
    fun savedGame(type: GameType): String? = sp.getString("game.${type.key}", null)
    fun setSavedGame(type: GameType, v: String?) = sp.edit().putString("game.${type.key}", v).apply()

    fun stats(key: String) = Stats(
        sp.getInt("$key.played", 0),
        sp.getInt("$key.won", 0),
        sp.getLong("$key.bestTime", 0),
        sp.getInt("$key.bestScore", 0),
        sp.getInt("$key.streak", 0),
        sp.getInt("$key.longest", 0),
        sp.getLong("$key.totalWin", 0),
    )

    fun saveStats(key: String, s: Stats) {
        sp.edit()
            .putInt("$key.played", s.played)
            .putInt("$key.won", s.won)
            .putLong("$key.bestTime", s.bestTimeMs)
            .putInt("$key.bestScore", s.bestScore)
            .putInt("$key.streak", s.streak)
            .putInt("$key.longest", s.longestStreak)
            .putLong("$key.totalWin", s.totalWinTimeMs)
            .apply()
    }

    fun resetStats(type: GameType) = type.variants.forEach { saveStats(type.statsKey(it), Stats()) }
}
