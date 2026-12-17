package com.slimenull.solitaire.game

import org.junit.Assert.assertTrue
import org.junit.Test

/** Every solution a solver reports must actually win when replayed through the real engine. */
class SolverTest {
    private fun check(type: GameType, variant: Int, seeds: LongRange, limit: Int): Int {
        var solved = 0
        for (seed in seeds) {
            val r = Solvers.solve(CardGame.create(type, variant, seed), limit) ?: continue
            assertTrue("$type/$variant seed $seed: replay failed", Solvers.replay(CardGame.create(type, variant, seed), r.actions))
            solved++
        }
        println("$type/$variant solved $solved of ${seeds.count()}")
        return solved
    }

    @Test fun spiderOneSuit() { assertTrue(check(GameType.SPIDER, 1, 1L..8L, 100_000) > 0) }
    @Test fun spiderTwoSuits() { check(GameType.SPIDER, 2, 1L..4L, 100_000) }
    @Test fun spiderFourSuitsBeam() {
        val t = System.currentTimeMillis()
        check(GameType.SPIDER, 4, 1L..20L, 300)
        println("spider4 beam: ${(System.currentTimeMillis() - t) / 20} ms per deal")
    }
    @Test fun klondike() { assertTrue(check(GameType.KLONDIKE, 1, 1L..12L, 100_000) > 0); check(GameType.KLONDIKE, 3, 1L..8L, 100_000) }
    @Test fun pyramid() { assertTrue(check(GameType.PYRAMID, 0, 1L..30L, 200_000) > 0) }
    @Test fun triPeaks() { assertTrue(check(GameType.TRIPEAKS, 0, 1L..30L, 200_000) > 0) }

    /** Play a few hint moves first, then solve from that position and replay on the same game. */
    @Test
    fun solvesFromMidGame() {
        val modes = listOf(GameType.SPIDER to 1, GameType.KLONDIKE to 1, GameType.KLONDIKE to 3, GameType.PYRAMID to 0, GameType.TRIPEAKS to 0)
        for ((type, variant) in modes) {
            var solved = 0
            for (seed in 1L..10L) {
                val g = CardGame.create(type, variant, seed)
                repeat(12) {
                    when (val h = g.hints().firstOrNull { it !is Hint.Stock || g.canStock() } ?: return@repeat) {
                        is Hint.Move -> g.move(h.from, if (g.piles[h.from].kind == PileKind.TABLEAU) h.index else g.piles[h.from].lastIndex, h.to)
                        is Hint.Tap -> g.tap(h.pile, g.piles[h.pile].lastIndex)
                        Hint.Stock -> g.stock()
                    }
                }
                val r = Solvers.solve(g, 200_000) ?: continue
                assertTrue("$type/$variant seed $seed mid-game replay failed", Solvers.replay(g, r.actions))
                solved++
            }
            println("$type/$variant mid-game solved $solved of 10")
        }
    }
}
