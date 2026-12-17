package com.slimenull.solitaire.game

const val SPIDER_START_SCORE = 500
const val RUN_BONUS = 100

/**
 * Spider: two decks, ten columns, a fifty-card stock dealt ten at a time, eight King-to-Ace same-suit
 * runs to clear. [variant] is the number of suits (1, 2 or 4).
 */
class SpiderGame(suits: Int, seed: Long) : CardGame(GameType.SPIDER, suits, seed) {
    override val deckCount = 2
    lateinit var tableau: List<Pile>; private set
    lateinit var foundations: List<Pile>; private set
    lateinit var stockPile: Pile; private set

    override fun makeCard(id: Int): Card {
        val deck = id / 13
        val suit = when (variant) {
            1 -> SPADES
            2 -> if (deck % 2 == 0) SPADES else HEARTS
            else -> deck % 4
        }
        return Card(id, suit, id % 13 + 1)
    }

    override fun setupPiles() {
        tableau = addPiles(PileKind.TABLEAU, 10)
        foundations = addPiles(PileKind.FOUNDATION, 8)
        stockPile = addPiles(PileKind.STOCK, 1)[0]
    }

    override fun deal(deck: MutableList<Int>) {
        setInitialScore(SPIDER_START_SCORE)
        for (i in 0 until 54) tableau[i % 10].cards.add(deck[i])
        for (i in 54 until deck.size) stockPile.cards.add(deck[i])
        for (p in tableau) faceUp[p.top] = true
    }

    override val isWon get() = foundations.all { it.size == 13 }
    override val undoPenalty = 1
    val completedRuns get() = foundations.count { it.isNotEmpty() }

    /** Index where the movable same-suit descending run at the top of [p] begins. */
    fun runStart(p: Pile): Int {
        if (p.isEmpty()) return 0
        var i = p.lastIndex
        while (i > 0) {
            val below = p.cards[i - 1]
            if (!faceUp[below]) break
            val a = cards[below]; val b = cards[p.cards[i]]
            if (a.suit != b.suit || a.rank != b.rank + 1) break
            i--
        }
        return i
    }

    override fun canPick(p: Pile, index: Int) =
        p.kind == PileKind.TABLEAU && index in p.cards.indices && faceUp[p.cards[index]] && index >= runStart(p)

    override fun canDrop(from: Pile, index: Int, to: Pile) =
        to.kind == PileKind.TABLEAU && (to.isEmpty() || cards[to.top].rank == cards[from.cards[index]].rank + 1)

    override fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult) {
        r.phase(transfer(from, index, to))
        score--
        flipTop(from, r)
        collectRun(to, r)
    }

    override fun canStock() = stockPile.isNotEmpty() && tableau.none { it.isEmpty() }
    override fun stockBlocked() = stockPile.isNotEmpty() && tableau.any { it.isEmpty() }

    override fun stockAction(r: MoveResult) {
        val dealt = ArrayList<Int>()
        for (p in tableau) {
            val id = stockPile.cards.removeAt(stockPile.lastIndex)
            faceUp[id] = true
            p.cards.add(id)
            dealt.add(id)
            r.flipped.add(id)
        }
        r.phase(dealt, stagger = 75)
        score--
        for (p in tableau) collectRun(p, r)
    }

    private fun collectRun(p: Pile, r: MoveResult) {
        if (p.size < 13) return
        val from = p.size - 13
        if (runStart(p) > from || cards[p.cards[from]].rank != 13) return
        val f = foundations.first { it.isEmpty() }
        val run = p.cards.subList(from, p.size).toList()
        repeat(13) { p.cards.removeAt(p.lastIndex) }
        f.cards.addAll(run.reversed()) // Ace first, King ends up on top
        score += RUN_BONUS
        r.phase(run.reversed(), stagger = 42, celebrate = f.id, origin = p.id, originCards = run)
        flipTop(p, r)
    }

    override fun hints(): List<Hint> {
        val result = ArrayList<Hint.Move>()
        for (src in tableau) {
            if (src.isEmpty()) continue
            val rs = runStart(src)
            for (index in rs until src.size) {
                val c = cards[src.cards[index]]
                val below = if (index > 0) src.cards[index - 1] else -1
                val belowUp = below >= 0 && faceUp[below]
                val belowCard = if (below >= 0) cards[below] else null
                val sitsOnNext = belowUp && belowCard!!.rank == c.rank + 1
                if (sitsOnNext && belowCard!!.suit == c.suit) continue // never break a same-suit run
                var firstEmpty: Pile? = null
                for (dst in tableau) {
                    if (dst === src) continue
                    if (dst.isEmpty()) { if (firstEmpty == null) firstEmpty = dst; continue }
                    val top = cards[dst.top]
                    if (top.rank != c.rank + 1) continue
                    val sameSuit = top.suit == c.suit
                    if (!sameSuit && sitsOnNext) continue
                    var priority = 0
                    if (sameSuit) priority += 50 + (src.size - index)
                    if (below >= 0 && !belowUp) priority += 40
                    if (index == 0) priority += 30
                    if (priority == 0) {
                        if (belowCard != null && belowUp && tableau.any { it !== src && it.isNotEmpty() && cards[it.top].rank == belowCard.rank + 1 }) priority = 10
                        else continue
                    }
                    result.add(Hint.Move(src.id, index, dst.id, priority))
                }
                if (firstEmpty != null && index > 0 && !sitsOnNext && index == rs) {
                    result.add(Hint.Move(src.id, index, firstEmpty.id, if (!belowUp) 20 else 5))
                }
            }
        }
        val sorted: MutableList<Hint> = result.sortedByDescending { it.priority }.distinctBy { it.from to it.index }.toMutableList()
        if (stockPile.isNotEmpty()) sorted.add(Hint.Stock)
        return sorted
    }

    override fun smartHint(): Hint? = SpiderPlanner(this).choose()?.takeIf { it !is Hint.Stock || canStock() }

    override fun isStuck() = !isWon && stockPile.isEmpty() && legalMoves().isEmpty()

    override fun bestTarget(from: Int, index: Int): Int? {
        val moving = cards[piles[from].cards[index]]
        var best: Int? = null
        var bestScore = -1
        for (p in tableau) {
            if (!canMove(from, index, p.id)) continue
            val s = when {
                p.isEmpty() -> if (index == 0) -1 else 1
                cards[p.top].suit == moving.suit -> 3
                else -> 2
            }
            if (s > bestScore) { bestScore = s; best = p.id }
        }
        return if (bestScore >= 0) best else null
    }

    companion object {
        /**
         * Debug: one move (Ace onto the 2 in column 0) completes the first run but does not win; the other
         * cards sit face down in columns 2–9 and ten remain in the stock, so undo and deals can be exercised.
         */
        fun runTest(): SpiderGame {
            val g = CardGame.create(GameType.SPIDER, 1, 0) as SpiderGame
            val rest = (13 until 104).toMutableList()
            val stock = rest.takeLast(10); rest.removeAll(stock.toSet())
            val cols = Array(8) { ArrayList<Int>() }
            rest.forEachIndexed { i, id -> cols[i % 8].add(id) }
            val sb = StringBuilder("$SPIDER_START_SCORE;0;0,0,0,0")
            sb.append(';').append((12 downTo 1).joinToString(",") { (it * 2 + 1).toString() })
            sb.append(";1")
            for (c in cols) sb.append(';').append(c.mapIndexed { i, id -> (id * 2 + if (i == c.lastIndex) 1 else 0).toString() }.joinToString(","))
            repeat(8) { sb.append(';') } // foundations
            sb.append(';').append(stock.joinToString(",") { (it * 2).toString() })
            CardGame.debugRestore(g, sb.toString())
            return g
        }

        /** Debug: seven runs done, one move (Ace onto the 2) finishes the game. */
        fun nearWin(): SpiderGame {
            val g = CardGame.create(GameType.SPIDER, 1, 0) as SpiderGame
            val sb = StringBuilder("$SPIDER_START_SCORE;0;0,0,0,0")
            sb.append(';').append((12 downTo 1).joinToString(",") { (it * 2 + 1).toString() })
            sb.append(";1")
            repeat(8) { sb.append(';') }
            for (d in 1..7) sb.append(';').append((0..12).joinToString(",") { ((d * 13 + it) * 2 + 1).toString() })
            sb.append(';') // 8th foundation
            sb.append(';') // stock
            CardGame.debugRestore(g, sb.toString())
            return g
        }
    }
}
