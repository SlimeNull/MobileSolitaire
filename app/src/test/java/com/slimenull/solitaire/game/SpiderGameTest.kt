package com.slimenull.solitaire.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiderGameTest {
    private fun spider(suits: Int, seed: Long) = CardGame.create(GameType.SPIDER, suits, seed) as SpiderGame

    @Test
    fun initialDealLayout() {
        val g = spider(4, 42)
        assertEquals(listOf(6, 6, 6, 6, 5, 5, 5, 5, 5, 5), g.tableau.map { it.size })
        assertEquals(50, g.stockPile.size)
        assertEquals(10, g.faceUp.count { it })
        assertEquals(104, (g.tableau.flatMap { it.cards } + g.stockPile.cards).toSet().size)
    }

    @Test
    fun suitCounts() {
        assertEquals(setOf(SPADES), spider(1, 1).cards.map { it.suit }.toSet())
        assertEquals(setOf(SPADES, HEARTS), spider(2, 1).cards.map { it.suit }.toSet())
        assertEquals(4, spider(4, 1).cards.map { it.suit }.toSet().size)
    }

    @Test
    fun dealAndUndoRestoresExactly() {
        val g = spider(1, 3)
        val before = g.tableau.map { it.cards.toList() }
        assertNotNull(g.stock())
        assertEquals(40, g.stockPile.size)
        assertTrue(g.undo())
        assertEquals(before, g.tableau.map { it.cards.toList() })
        assertEquals(50, g.stockPile.size)
    }

    @Test
    fun greedyHintsCompleteRuns() {
        var completed = 0
        for (seed in 1L..20L) {
            val g = spider(1, seed)
            repeat(500) {
                when (val h = g.hints().firstOrNull() ?: return@repeat) {
                    is Hint.Move -> assertNotNull(g.move(h.from, h.index, h.to))
                    Hint.Stock -> if (g.canStock()) g.stock() else return@repeat
                    is Hint.Tap -> error("no taps in spider")
                }
            }
            completed += g.completedRuns
            g.foundations.filter { it.isNotEmpty() }.forEach { f -> assertEquals((1..13).toList(), f.cards.map { g.card(it).rank }) }
        }
        assertTrue(completed > 0)
    }

    @Test
    fun cannotDealWithEmptyPile() {
        val g = spider(1, 5)
        g.tableau[0].cards.clear()
        assertFalse(g.canStock())
        assertTrue(g.stockBlocked())
    }

    @Test
    fun nearWinCompletesWithOneMove() {
        val g = SpiderGame.nearWin()
        assertEquals(7, g.completedRuns)
        val r = g.move(g.tableau[1].id, 0, g.tableau[0].id)!!
        assertEquals(2, r.phases.size)
        assertTrue(g.isWon)
        assertEquals(SPIDER_START_SCORE - 1 + RUN_BONUS, g.score)
    }
}
