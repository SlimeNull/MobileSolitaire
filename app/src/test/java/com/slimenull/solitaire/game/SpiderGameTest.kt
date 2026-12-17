package com.slimenull.solitaire.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiderGameTest {
    private fun state(g: SpiderGame) = g.serialize().split('~')[5]

    @Test
    fun initialDealLayout() {
        val g = SpiderGame.newGame(4, 42)
        assertEquals(listOf(6, 6, 6, 6, 5, 5, 5, 5, 5, 5), g.piles.map { it.size })
        assertEquals(50, g.stock.size)
        assertEquals(5, g.dealsLeft)
        assertEquals(10, g.faceUp.count { it })
        assertEquals(104, (g.piles.flatMap { it } + g.stock).toSet().size)
    }

    @Test
    fun suitCounts() {
        assertEquals(setOf(SPADES), SpiderGame.newGame(1, 1).cards.map { it.suit }.toSet())
        assertEquals(setOf(SPADES, HEARTS), SpiderGame.newGame(2, 1).cards.map { it.suit }.toSet())
        assertEquals(4, SpiderGame.newGame(4, 1).cards.map { it.suit }.toSet().size)
    }

    @Test
    fun sameSeedSameDeal() {
        assertEquals(state(SpiderGame.newGame(2, 7)), state(SpiderGame.newGame(2, 7)))
    }

    @Test
    fun dealAndUndoRestoresExactly() {
        val g = SpiderGame.newGame(1, 3)
        val before = state(g)
        assertNotNull(g.deal())
        assertEquals(40, g.stock.size)
        assertTrue(g.undo())
        val after = state(g).split(';').drop(2)
        assertEquals(before.split(';').drop(2), after)
    }

    @Test
    fun serializationRoundTrip() {
        val g = SpiderGame.newGame(2, 99)
        g.deal(); g.deal()
        g.hints().filterIsInstance<Hint.Move>().firstOrNull()?.let { g.move(it.fromPile, it.index, it.toPile) }
        g.elapsedMs = 12345
        val copy = SpiderGame.deserialize(g.serialize())!!
        assertEquals(g.serialize(), copy.serialize())
        assertEquals(g.canUndo, copy.canUndo)
    }

    @Test
    fun hintsAreLegal() {
        for (seed in 1L..50L) {
            val g = SpiderGame.newGame(4, seed)
            repeat(200) {
                val h = g.hints().firstOrNull() ?: return@repeat
                when (h) {
                    is Hint.Move -> assertNotNull(g.move(h.fromPile, h.index, h.toPile))
                    Hint.Deal -> if (g.canDeal()) g.deal() else return@repeat
                }
            }
        }
    }

    @Test
    fun oneSuitGreedyPlayCompletesRuns() {
        var completed = 0
        for (seed in 1L..20L) {
            val g = SpiderGame.newGame(1, seed)
            repeat(500) {
                val h = g.hints().firstOrNull() ?: return@repeat
                when (h) {
                    is Hint.Move -> g.move(h.fromPile, h.index, h.toPile)
                    Hint.Deal -> if (g.canDeal()) g.deal() else return@repeat
                }
            }
            completed += g.foundations.size
            g.foundations.forEach { run -> assertEquals((1..13).toList(), run.map { g.card(it).rank }) }
        }
        assertTrue("greedy hints should complete some runs", completed > 0)
    }

    @Test
    fun cannotDealWithEmptyPile() {
        val g = SpiderGame.newGame(1, 5)
        g.piles[0].clear()
        assertFalse(g.canDeal())
    }

    @Test
    fun nearWinCompletesWithOneMove() {
        val g = SpiderGame.nearWin()
        assertEquals(7, g.foundations.size)
        val r = g.move(1, 0, 0)!!
        assertEquals(1, r.completedRuns.size)
        assertTrue(g.isWon)
        assertEquals(500 - 1 + 100, g.score)
    }
}
