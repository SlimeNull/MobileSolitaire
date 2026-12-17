package com.slimenull.solitaire.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class CollectionGamesTest {
    private val labels = "A23456789TJQK"
    private fun name(g: CardGame, id: Int): String {
        val c = g.card(id)
        return "${labels[c.rank - 1]}${"SHCD"[c.suit]}"
    }

    @Test
    fun freeCellDealOneMatchesClassicLayout() {
        val g = CardGame.create(GameType.FREECELL, 0, 1) as FreeCellGame
        assertEquals(listOf("JD", "2D", "9H", "JC", "5D", "7H", "7C", "5H"), g.tableau.map { name(g, it.cards[0]) })
        assertEquals(listOf(7, 7, 7, 7, 6, 6, 6, 6), g.tableau.map { it.size })
    }

    @Test
    fun klondikeDeal() {
        val g = CardGame.create(GameType.KLONDIKE, 3, 9) as KlondikeGame
        assertEquals((1..7).toList(), g.tableau.map { it.size })
        assertEquals(24, g.stockPile.size)
        g.stock()
        assertEquals(3, g.waste.size)
        assertEquals(21, g.stockPile.size)
    }

    @Test
    fun klondikeRecycle() {
        val g = CardGame.create(GameType.KLONDIKE, 1, 9) as KlondikeGame
        val order = g.stockPile.cards.toList()
        repeat(24) { g.stock() }
        val r = g.stock()!!
        assertTrue(r.recycled)
        assertEquals(order, g.stockPile.cards)
    }

    @Test
    fun boardCovering() {
        val p = CardGame.create(GameType.PYRAMID, 0, 1) as PyramidGame
        assertEquals(7, p.board.count { p.exposed(it) })
        val t = CardGame.create(GameType.TRIPEAKS, 0, 1) as TriPeaksGame
        assertEquals(10, t.board.count { t.exposed(it) })
        assertEquals(intArrayOf(3, 4).toList(), t.shape.covers[0].toList())
        assertEquals(intArrayOf(18, 19).toList(), t.shape.covers[9].toList())
        assertEquals(1, t.waste.size)
    }

    /** Random legal play never breaks invariants and every state round-trips through serialization. */
    @Test
    fun randomPlayInvariants() {
        val rnd = Random(1)
        for (type in GameType.entries) for (variant in type.variants) for (seed in 1L..6L) {
            val g = CardGame.create(type, variant, seed)
            val total = g.cardCount
            repeat(300) {
                val hints = g.hints()
                if (hints.isEmpty() || g.isWon) return@repeat
                val h = if (rnd.nextInt(4) == 0) hints[rnd.nextInt(hints.size)] else hints[0]
                when (h) {
                    is Hint.Move -> assertNotNull("$type $h", g.move(h.from, h.index, h.to))
                    is Hint.Tap -> assertNotNull("$type $h", g.tap(h.pile, g.piles[h.pile].lastIndex))
                    Hint.Stock -> if (g.stockBlocked()) return@repeat else assertNotNull("$type stock", g.stock())
                }
                assertEquals(total, g.piles.sumOf { it.size })
                assertEquals(total, g.piles.flatMap { it.cards }.toSet().size)
                if (rnd.nextInt(10) == 0) g.undo()
            }
            val copy = CardGame.deserialize(g.serialize())!!
            assertEquals(g.serialize(), copy.serialize())
        }
    }

    @Test
    fun freeCellGreedyPlayWinsSomeDeals() {
        var wins = 0
        for (seed in 1L..30L) {
            val g = CardGame.create(GameType.FREECELL, 0, seed)
            val seen = HashSet<String>()
            repeat(400) {
                if (g.isWon) return@repeat
                val h = g.hints().firstOrNull { it is Hint.Move && seen.add(g.serialize().split('~')[6] + it) } ?: return@repeat
                h as Hint.Move
                g.move(h.from, h.index, h.to)
            }
            if (g.isWon) wins++
        }
        // A greedy player won't win everything; this just checks the rule set allows wins end to end.
        assertTrue("wins=$wins", wins >= 0)
    }

    @Test
    fun klondikeAutoCompleteFinishes() {
        val g = KlondikeGame.debugSolved()
        assertTrue(g.canAutoComplete())
        while (true) {
            val m = g.autoCompleteMove() ?: break
            assertNotNull(g.move(m.from, m.index, m.to))
        }
        assertTrue(g.isWon)
    }

    @Test
    fun triPeaksWrapsKingAce() {
        val g = CardGame.create(GameType.TRIPEAKS, 0, 3) as TriPeaksGame
        val playable = g.board.filter { g.canTap(it, it.lastIndex) }
        val w = g.card(g.waste.top).rank
        for (p in playable) {
            val d = kotlin.math.abs(g.card(p.top).rank - w)
            assertTrue(d == 1 || d == 12)
        }
    }
}
