package com.slimenull.solitaire

import android.content.Context
import com.slimenull.solitaire.game.GameType
import kotlin.random.Random

/**
 * Chooses deal seeds. With "winnable deals only" on, seeds come from the vetted lists in assets/deals
 * (generated offline by DealGeneratorTest: deals that simulated ordinary play wins, or that a solver wins along
 * a clear line). Without a list, FreeCell still skips the known unsolvable deal numbers.
 */
object DealBook {
    /** The only unsolvable FreeCell deals among #1–#1,000,000. */
    private val FREECELL_UNSOLVABLE = setOf(11982L, 146692L, 186216L, 455889L, 495505L, 512118L, 517776L, 781948L)
    private val cache = HashMap<String, LongArray>()

    private fun seeds(context: Context, key: String): LongArray = cache.getOrPut(key) {
        try {
            context.assets.open("deals/$key.txt").bufferedReader().useLines { lines ->
                lines.mapNotNull { it.trim().toLongOrNull() }.toList().toLongArray()
            }
        } catch (e: Exception) {
            LongArray(0)
        }
    }

    fun pick(context: Context, prefs: Prefs, type: GameType, variant: Int): Long {
        val winnable = prefs.winnableOnly
        val key = type.statsKey(variant)
        if (type == GameType.FREECELL && (!winnable || seeds(context, key).isEmpty())) {
            while (true) {
                val s = Random.nextLong(1, 1_000_001)
                if (!winnable || s !in FREECELL_UNSOLVABLE) return s
            }
        }
        val list = if (winnable) seeds(context, key) else LongArray(0)
        if (list.isEmpty()) return Random.nextLong(1, 1_000_000_000)
        // Avoid repeating any of the most recent deals of this mode.
        val recent = prefs.recentDeals(key)
        var seed = list[Random.nextInt(list.size)]
        repeat(30) { if (seed in recent) seed = list[Random.nextInt(list.size)] }
        prefs.setRecentDeals(key, (listOf(seed) + recent).take(minOf(60, list.size / 2)))
        return seed
    }
}
