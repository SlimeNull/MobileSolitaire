package com.slimenull.solitaire.game

import java.util.Random

/**
 * A simulated player that sees only what a real player sees: it follows the game's own hints (which never
 * look at face-down cards), sometimes picking one of the next-best suggestions, and falls back to any legal
 * move when there is no hint. Used offline to keep only deals that reasonable play actually wins.
 */
object Playout {
    fun play(type: GameType, variant: Int, seed: Long, rnd: Random, maxSteps: Int = 1500): Boolean {
        val g = CardGame.create(type, variant, seed)
        val seen = HashMap<String, Int>()
        repeat(maxSteps) {
            if (g.isWon) return true
            if (g is SpiderGame) {
                val h = SpiderPlanner(g, rnd = rnd).choose() ?: return false
                val ok = when (h) {
                    is Hint.Move -> g.move(h.from, h.index, h.to) != null
                    else -> g.stock() != null
                }
                if (!ok) return false
                val key = g.serialize().split('~')[6]
                val visits = (seen[key] ?: 0) + 1
                seen[key] = visits
                if (visits > 2) return false
                return@repeat
            }
            var options: List<Hint> = g.hints().filter { it !is Hint.Stock || g.canStock() }
            if (options.isEmpty()) options = g.legalMoves()
            if (options.isEmpty()) return false
            // Avoid wandering forever between the same positions.
            val key = g.serialize().split('~')[6]
            val visits = (seen[key] ?: 0) + 1
            seen[key] = visits
            if (visits > 3) return false
            val pick = when {
                options.size == 1 -> options[0]
                rnd.nextInt(100) < 70 -> options[0]
                else -> options[rnd.nextInt(minOf(options.size, 3))]
            }
            val ok = when (pick) {
                is Hint.Move -> g.move(pick.from, pick.index, pick.to) != null
                is Hint.Tap -> g.tap(pick.pile, g.piles[pick.pile].lastIndex) != null
                Hint.Stock -> g.stock() != null
            }
            if (!ok) return false
        }
        return g.isWon
    }

    /** Fraction of [tries] playouts that win, stopping early once the answer to [needed] is known. */
    fun winRate(type: GameType, variant: Int, seed: Long, tries: Int, rnd: Random): Double {
        var wins = 0
        for (i in 0 until tries) if (play(type, variant, seed, rnd)) wins++
        return wins.toDouble() / tries
    }
}
