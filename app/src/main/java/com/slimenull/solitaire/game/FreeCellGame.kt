package com.slimenull.solitaire.game

/**
 * FreeCell: four cells, four foundations, eight cascades, all cards face up. Deals are numbered and use the
 * well-known linear-congruential deal generator, so deal #N matches other FreeCell implementations.
 */
class FreeCellGame(seed: Long) : CardGame(GameType.FREECELL, 0, seed) {
    override val deckCount = 1
    lateinit var cells: List<Pile>; private set
    lateinit var foundations: List<Pile>; private set
    lateinit var tableau: List<Pile>; private set

    override fun setupPiles() {
        cells = addPiles(PileKind.CELL, 4)
        foundations = addPiles(PileKind.FOUNDATION, 4)
        tableau = addPiles(PileKind.TABLEAU, 8)
    }

    override fun shuffle(deck: MutableList<Int>) {
        // Generator order: index k is rank k/4 with suits clubs, diamonds, hearts, spades.
        val suitMap = intArrayOf(CLUBS, DIAMONDS, HEARTS, SPADES)
        val source = MutableList(52) { k -> suitMap[k % 4] * 13 + k / 4 }
        var s = seed
        var left = 52
        for (i in 0 until 52) {
            s = (s * 214013 + 2531011) and 0x7fffffff
            val j = ((s shr 16) % left).toInt()
            deck[i] = source[j]
            source[j] = source[--left]
        }
    }

    override fun deal(deck: MutableList<Int>) {
        for (i in 0 until 52) {
            tableau[i % 8].cards.add(deck[i])
            faceUp[deck[i]] = true
        }
    }

    override val isWon get() = foundations.all { it.size == 13 }

    override fun canPick(p: Pile, index: Int) = when (p.kind) {
        PileKind.TABLEAU -> index in p.cards.indices && isAltRun(p, index)
        PileKind.CELL -> p.isNotEmpty() && index == 0
        else -> false
    }

    /** Largest run that can move in one go given free cells and empty columns. */
    fun capacity(toEmpty: Boolean): Int {
        val free = cells.count { it.isEmpty() }
        val empty = tableau.count { it.isEmpty() } - if (toEmpty) 1 else 0
        return (free + 1) shl maxOf(0, empty)
    }

    override fun canDrop(from: Pile, index: Int, to: Pile): Boolean {
        val n = from.size - index
        val id = from.cards[index]
        val c = cards[id]
        return when (to.kind) {
            PileKind.CELL -> n == 1 && to.isEmpty()
            PileKind.FOUNDATION -> n == 1 && foundationAccepts(to, id)
            PileKind.TABLEAU -> {
                if (n > capacity(to.isEmpty())) return false
                if (to.isEmpty()) return true
                val t = cards[to.top]
                t.isRed != c.isRed && t.rank == c.rank + 1
            }
            else -> false
        }
    }

    override fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult) {
        val moved = transfer(from, index, to)
        if (to.kind == PileKind.FOUNDATION) score += 10
        r.phase(moved, stagger = if (moved.size > 1) 35 else 0, celebrate = if (to.kind == PileKind.FOUNDATION && to.size == 13) to.id else -1)
    }

    /** Automatically play cards to the foundations when nothing could ever need them. */
    override fun afterAction(r: MoveResult) {
        while (true) {
            var played = false
            for (src in cells + tableau) {
                if (src.isEmpty()) continue
                val id = src.top
                if (!isSafe(id)) continue
                val f = foundations.firstOrNull { foundationAccepts(it, id) } ?: continue
                transfer(src, src.lastIndex, f)
                score += 10
                r.phase(listOf(id), celebrate = if (f.size == 13) f.id else -1, origin = src.id, originCards = listOf(id))
                played = true
            }
            if (!played) break
        }
    }

    private fun isSafe(id: Int): Boolean {
        val c = cards[id]
        if (c.rank <= 2) return true
        // Safe when both opposite-colour foundations already hold rank-1.
        val opposite = foundations.filter { it.isNotEmpty() && cards[it.top].isRed != c.isRed }
        return opposite.size == 2 && opposite.all { cards[it.top].rank >= c.rank - 1 }
    }

    override fun hints(): List<Hint> {
        val out = ArrayList<Hint.Move>()
        for (src in cells + tableau) {
            if (src.isEmpty()) continue
            val top = src.lastIndex
            for (f in foundations) if (canDrop(src, top, f)) { out.add(Hint.Move(src.id, top, f.id, 100)); break }
            val start = if (src.kind == PileKind.CELL) 0 else (0..top).first { isAltRun(src, it) }
            for (index in start..top) {
                for (t in tableau) {
                    if (t === src || !canPick(src, index) || !canDrop(src, index, t)) continue
                    if (t.isEmpty() && (index == 0 && src.kind == PileKind.TABLEAU)) continue
                    val priority = when {
                        src.kind == PileKind.CELL && t.isNotEmpty() -> 70
                        t.isNotEmpty() && index == start && index == 0 -> 65 // empties a column
                        t.isNotEmpty() && index == start -> 55
                        t.isNotEmpty() && index > 0 && foundations.any { foundationAccepts(it, src.cards[index - 1]) } -> 60
                        t.isEmpty() && index == start && index > 0 -> 20
                        else -> -1
                    }
                    if (priority > 0) out.add(Hint.Move(src.id, index, t.id, priority))
                }
            }
            // Parking a card in a free cell is worthwhile when it releases a foundation card beneath it.
            if (src.kind == PileKind.TABLEAU && top > 0 && foundations.any { foundationAccepts(it, src.cards[top - 1]) }) {
                cells.firstOrNull { it.isEmpty() }?.let { out.add(Hint.Move(src.id, top, it.id, 30)) }
            }
        }
        return out.sortedByDescending { it.priority }.distinctBy { Triple(it.from, it.index, it.to) }
    }

    override fun isStuck(): Boolean {
        if (isWon) return false
        if (hints().isNotEmpty()) return false
        // Any legal move at all (including parking in a cell) means the player can still try something.
        for (src in cells + tableau) {
            if (src.isEmpty()) continue
            for (t in piles) if (t !== src && canPick(src, src.lastIndex) && canDrop(src, src.lastIndex, t)) return false
        }
        return true
    }

    override fun canAutoComplete(): Boolean {
        if (isWon) return false
        return tableau.all { p -> (0 until p.lastIndex).all { cards[p.cards[it]].rank > cards[p.cards[it + 1]].rank } }
    }

    override fun autoCompleteMove(): Hint.Move? {
        for (src in cells + tableau) {
            if (src.isEmpty()) continue
            val f = foundations.firstOrNull { foundationAccepts(it, src.top) } ?: continue
            return Hint.Move(src.id, src.lastIndex, f.id)
        }
        return null
    }

    override fun winBonus(seconds: Long) = if (seconds >= 30) (700_000 / seconds).toInt() else 0
}
