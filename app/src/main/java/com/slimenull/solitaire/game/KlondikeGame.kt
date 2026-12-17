package com.slimenull.solitaire.game

/**
 * Klondike with draw-1 or draw-3 ([variant]), unlimited passes through the stock and Windows-style
 * standard scoring.
 */
class KlondikeGame(draw: Int, seed: Long) : CardGame(GameType.KLONDIKE, draw, seed) {
    override val deckCount = 1
    lateinit var stockPile: Pile; private set
    lateinit var waste: Pile; private set
    lateinit var foundations: List<Pile>; private set
    lateinit var tableau: List<Pile>; private set

    override fun setupPiles() {
        stockPile = addPiles(PileKind.STOCK, 1)[0]
        waste = addPiles(PileKind.WASTE, 1)[0]
        foundations = addPiles(PileKind.FOUNDATION, 4)
        tableau = addPiles(PileKind.TABLEAU, 7)
    }

    override fun deal(deck: MutableList<Int>) {
        var k = 0
        for (row in 0 until 7) for (col in row until 7) tableau[col].cards.add(deck[k++])
        for (p in tableau) faceUp[p.top] = true
        while (k < deck.size) stockPile.cards.add(deck[k++])
    }

    override val isWon get() = foundations.all { it.size == 13 }

    override fun canPick(p: Pile, index: Int): Boolean = when (p.kind) {
        PileKind.TABLEAU -> index in p.cards.indices && isAltRun(p, index)
        PileKind.WASTE, PileKind.FOUNDATION -> index == p.lastIndex && p.isNotEmpty()
        else -> false
    }

    override fun canDrop(from: Pile, index: Int, to: Pile): Boolean {
        val id = from.cards[index]
        return when (to.kind) {
            PileKind.FOUNDATION -> index == from.lastIndex && from.kind != PileKind.FOUNDATION && foundationAccepts(to, id)
            PileKind.TABLEAU -> tableauAccepts(to, id)
            else -> false
        }
    }

    private fun tableauAccepts(to: Pile, id: Int): Boolean {
        val c = cards[id]
        if (to.isEmpty()) return c.rank == 13
        val t = cards[to.top]
        return faceUp[to.top] && t.isRed != c.isRed && t.rank == c.rank + 1
    }

    override fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult) {
        val moved = transfer(from, index, to)
        score += when {
            from.kind == PileKind.WASTE && to.kind == PileKind.TABLEAU -> 5
            to.kind == PileKind.FOUNDATION -> 10
            from.kind == PileKind.FOUNDATION -> -15
            else -> 0
        }
        r.phase(moved, celebrate = if (to.kind == PileKind.FOUNDATION && to.size == 13) to.id else -1)
        if (from.kind == PileKind.TABLEAU && flipTop(from, r)) score += 5
        if (score < 0) score = 0
    }

    override fun canStock() = stockPile.isNotEmpty() || waste.isNotEmpty()

    override fun stockAction(r: MoveResult) {
        if (stockPile.isNotEmpty()) {
            val drawn = ArrayList<Int>()
            repeat(minOf(variant, stockPile.size)) {
                val id = stockPile.cards.removeAt(stockPile.lastIndex)
                faceUp[id] = true
                waste.cards.add(id)
                drawn.add(id)
                r.flipped.add(id)
            }
            r.phase(drawn, stagger = 70)
        } else {
            val back = waste.cards.reversed()
            waste.cards.clear()
            back.forEach { faceUp[it] = false; r.flipped.add(it) }
            stockPile.cards.addAll(back)
            r.phase(back.reversed(), stagger = 8)
            r.recycled = true
            state[0]++
            score = maxOf(0, score - if (variant == 1) 100 else 20)
        }
    }

    override fun hints(): List<Hint> {
        val out = ArrayList<Hint.Move>()
        val sources = ArrayList<Pile>()
        sources.addAll(tableau)
        if (waste.isNotEmpty()) sources.add(waste)
        for (src in sources) {
            if (src.isEmpty()) continue
            // To the foundation.
            val top = src.lastIndex
            for (f in foundations) if (canDrop(src, top, f)) {
                val reveals = src.kind == PileKind.TABLEAU && top > 0 && !faceUp[src.cards[top - 1]]
                out.add(Hint.Move(src.id, top, f.id, if (reveals) 110 else 100))
                break
            }
            if (src.kind == PileKind.WASTE) {
                for (t in tableau) if (canDrop(src, top, t)) { out.add(Hint.Move(src.id, top, t.id, 50)); break }
                continue
            }
            // Tableau to tableau: whole face-up run (reveals or empties) or a sub-run that frees a foundation card.
            val first = src.cards.indexOfFirst { faceUp[it] }
            if (first < 0) continue
            for (index in first..src.lastIndex) {
                if (!isAltRun(src, index)) continue
                for (t in tableau) {
                    if (t === src || !canDrop(src, index, t)) continue
                    val priority = when {
                        index == first && index > 0 -> 80 // reveals a face-down card
                        index == 0 -> if (t.isEmpty()) -1 else 40 // empties a column
                        foundations.any { foundationAccepts(it, src.cards[index - 1]) } -> 60
                        else -> -1
                    }
                    if (priority > 0 && !(t.isEmpty() && index == 0)) { out.add(Hint.Move(src.id, index, t.id, priority)); break }
                }
            }
        }
        val sorted: MutableList<Hint> = out.sortedByDescending { it.priority }.toMutableList()
        if (stockUseful()) sorted.add(Hint.Stock)
        return sorted
    }

    /** True when cycling the stock could eventually produce a playable card. */
    private fun stockUseful(): Boolean {
        if (stockPile.isEmpty() && waste.isEmpty()) return false
        val pool = stockPile.cards + waste.cards
        return pool.any { id -> foundations.any { foundationAccepts(it, id) } || tableau.any { tableauAccepts(it, id) } }
    }

    override fun canAutoComplete() =
        !isWon && stockPile.isEmpty() && waste.isEmpty() && tableau.all { p -> p.cards.all { faceUp[it] } }

    override fun autoCompleteMove(): Hint.Move? {
        var best: Hint.Move? = null
        var bestRank = 99
        for (src in tableau) {
            if (src.isEmpty()) continue
            val c = cards[src.top]
            if (c.rank >= bestRank) continue
            val f = foundations.firstOrNull { foundationAccepts(it, src.top) } ?: continue
            best = Hint.Move(src.id, src.lastIndex, f.id); bestRank = c.rank
        }
        return best
    }

    override fun winBonus(seconds: Long) = if (seconds >= 30) (700_000 / seconds).toInt() else 0

    companion object {
        /** Debug: every suit sorted King-to-Ace in its own column, ready for Auto Complete. */
        fun debugSolved(): KlondikeGame {
            val g = CardGame.create(GameType.KLONDIKE, 1, 1) as KlondikeGame
            val sb = StringBuilder("0;0;0,0,0,0;;")
            repeat(4) { sb.append(';') }
            for (col in 0 until 7) {
                sb.append(';')
                if (col < 4) sb.append((12 downTo 0).joinToString(",") { ((col * 13 + it) * 2 + 1).toString() })
            }
            CardGame.debugRestore(g, sb.toString())
            return g
        }
    }
}
