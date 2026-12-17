package com.slimenull.solitaire.game

/**
 * Slot positions for the pyramid-shaped boards: each slot has a row and an x coordinate in card widths.
 * A slot is covered by the slots of the next row that sit half a card to either side.
 */
class BoardShape(val rows: IntArray, val xs: FloatArray) {
    val covers: Array<IntArray> = Array(rows.size) { i ->
        (rows.indices).filter { j -> rows[j] == rows[i] + 1 && kotlin.math.abs(xs[j] - xs[i]) == 0.5f }.toIntArray()
    }
    val size get() = rows.size
}

private val PYRAMID_SHAPE: BoardShape = run {
    val rows = ArrayList<Int>(); val xs = ArrayList<Float>()
    for (r in 0 until 7) for (c in 0..r) { rows.add(r); xs.add(3f - r / 2f + c) }
    BoardShape(rows.toIntArray(), xs.toFloatArray())
}

private val TRIPEAKS_SHAPE: BoardShape = run {
    val rows = ArrayList<Int>(); val xs = ArrayList<Float>()
    for (p in 0 until 3) { rows.add(0); xs.add(3f * p + 1.5f) }
    for (p in 0 until 3) for (k in 0 until 2) { rows.add(1); xs.add(3f * p + 1 + k) }
    for (i in 0 until 9) { rows.add(2); xs.add(i + 0.5f) }
    for (i in 0 until 10) { rows.add(3); xs.add(i.toFloat()) }
    BoardShape(rows.toIntArray(), xs.toFloatArray())
}

abstract class BoardGame(type: GameType, seed: Long) : CardGame(type, 0, seed) {
    override val deckCount = 1
    abstract val shape: BoardShape
    lateinit var board: List<Pile>; protected set
    lateinit var stockPile: Pile; protected set
    lateinit var waste: Pile; protected set

    fun exposed(p: Pile): Boolean =
        p.kind == PileKind.BOARD && p.isNotEmpty() && shape.covers[p.index].all { board[it].isEmpty() }

    override val isWon get() = board.all { it.isEmpty() }
}

/** Pyramid: remove pairs that add up to 13 (J=11, Q=12, K alone). Two recycles of the stock. */
class PyramidGame(seed: Long) : BoardGame(GameType.PYRAMID, seed) {
    override val shape = PYRAMID_SHAPE
    lateinit var discard: Pile; private set
    val recyclesLeft get() = MAX_RECYCLES - state[0]

    override fun setupPiles() {
        board = addPiles(PileKind.BOARD, 28)
        stockPile = addPiles(PileKind.STOCK, 1)[0]
        waste = addPiles(PileKind.WASTE, 1)[0]
        discard = addPiles(PileKind.DISCARD, 1)[0]
    }

    override fun deal(deck: MutableList<Int>) {
        for (i in 0 until 28) { board[i].cards.add(deck[i]); faceUp[deck[i]] = true }
        for (i in 28 until 52) stockPile.cards.add(deck[i])
    }

    private fun available(p: Pile) = exposed(p) || (p.kind == PileKind.WASTE && p.isNotEmpty())

    override fun canPick(p: Pile, index: Int) = index == p.lastIndex && available(p)

    override fun canDrop(from: Pile, index: Int, to: Pile): Boolean {
        if (from === to || !available(to) || !available(from)) return false
        return cards[from.cards[index]].rank + cards[to.top].rank == 13
    }

    override fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult) {
        val a = from.cards.removeAt(from.lastIndex)
        val b = to.cards.removeAt(to.lastIndex)
        discard.cards.add(b); discard.cards.add(a)
        score += 10
        r.phase(listOf(b, a), stagger = 60, celebrate = if (isWon) discard.id else -1)
        if (isWon) score += 500
    }

    override fun canTap(p: Pile, index: Int) = available(p) && cards[p.top].rank == 13

    override fun tapAction(p: Pile, r: MoveResult) {
        val id = p.cards.removeAt(p.lastIndex)
        discard.cards.add(id)
        score += 5
        r.phase(listOf(id), celebrate = if (isWon) discard.id else -1)
        if (isWon) score += 500
    }

    override fun canStock() = stockPile.isNotEmpty() || (waste.isNotEmpty() && recyclesLeft > 0)

    override fun stockAction(r: MoveResult) {
        if (stockPile.isNotEmpty()) {
            val id = stockPile.cards.removeAt(stockPile.lastIndex)
            faceUp[id] = true
            waste.cards.add(id)
            r.flipped.add(id)
            r.phase(listOf(id))
        } else {
            val back = waste.cards.reversed()
            waste.cards.clear()
            back.forEach { faceUp[it] = false; r.flipped.add(it) }
            stockPile.cards.addAll(back)
            r.phase(back.reversed(), stagger = 10)
            r.recycled = true
            state[0]++
        }
    }

    override fun hints(): List<Hint> {
        val out = ArrayList<Hint>()
        val avail = (board + waste).filter { available(it) }
        for (p in avail) if (cards[p.top].rank == 13) out.add(Hint.Tap(p.id, if (p.kind == PileKind.BOARD) 90 else 50))
        for (i in avail.indices) for (j in i + 1 until avail.size) {
            val a = avail[i]; val b = avail[j]
            if (cards[a.top].rank + cards[b.top].rank == 13) {
                // Drag the waste card onto the board card when one of them is the waste.
                val (from, to) = if (a.kind == PileKind.WASTE) a to b else if (b.kind == PileKind.WASTE) b to a else a to b
                out.add(Hint.Move(from.id, from.lastIndex, to.id, if (from.kind == PileKind.BOARD) 80 else 60))
            }
        }
        val sorted: MutableList<Hint> = out.sortedByDescending { if (it is Hint.Move) it.priority else (it as Hint.Tap).priority }.toMutableList()
        if (canStock()) sorted.add(Hint.Stock)
        return sorted
    }

    companion object { const val MAX_RECYCLES = 2 }
}

/** TriPeaks: play exposed cards one rank above or below the waste card (wrapping K–A) to clear three peaks. */
class TriPeaksGame(seed: Long) : BoardGame(GameType.TRIPEAKS, seed) {
    override val shape = TRIPEAKS_SHAPE
    val streak get() = state[0]
    override val usesSelection = false

    override fun setupPiles() {
        board = addPiles(PileKind.BOARD, 28)
        stockPile = addPiles(PileKind.STOCK, 1)[0]
        waste = addPiles(PileKind.WASTE, 1)[0]
    }

    override fun deal(deck: MutableList<Int>) {
        for (i in 0 until 28) board[i].cards.add(deck[i])
        for (i in 18 until 28) faceUp[deck[i]] = true
        for (i in 28 until 51) stockPile.cards.add(deck[i])
        waste.cards.add(deck[51]); faceUp[deck[51]] = true
    }

    private fun playable(p: Pile): Boolean {
        if (!exposed(p) || waste.isEmpty()) return false
        val a = cards[p.top].rank; val b = cards[waste.top].rank
        val d = kotlin.math.abs(a - b)
        return d == 1 || d == 12
    }

    override fun canPick(p: Pile, index: Int) = index == p.lastIndex && exposed(p)
    override fun canDrop(from: Pile, index: Int, to: Pile) = to.kind == PileKind.WASTE && playable(from)
    override fun canTap(p: Pile, index: Int) = playable(p)

    override fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult) = play(from, r)
    override fun tapAction(p: Pile, r: MoveResult) = play(p, r)

    private fun play(p: Pile, r: MoveResult) {
        val peak = shape.rows[p.index] == 0
        val id = transfer(p, p.lastIndex, waste)
        state[0]++
        score += 100 + (state[0] - 1) * 50
        if (peak) score += 1000
        r.streak = state[0]
        r.phase(id, celebrate = if (peak || isWon) waste.id else -1)
        for (b in board) if (exposed(b) && !faceUp[b.top]) { faceUp[b.top] = true; r.flipped.add(b.top) }
        if (isWon) score += stockPile.size * 250 + 2000
    }

    override fun canStock() = stockPile.isNotEmpty()

    override fun stockAction(r: MoveResult) {
        val id = stockPile.cards.removeAt(stockPile.lastIndex)
        faceUp[id] = true
        waste.cards.add(id)
        r.flipped.add(id)
        r.phase(listOf(id))
        state[0] = 0
    }

    override fun hints(): List<Hint> {
        val out = ArrayList<Hint.Tap>()
        for (p in board) if (playable(p)) {
            // Prefer cards that uncover face-down cards, then higher rows.
            val uncovers = board.count { b -> b.isNotEmpty() && !faceUp[b.top] && shape.covers[b.index].contains(p.index) }
            out.add(Hint.Tap(p.id, uncovers * 10 + (3 - shape.rows[p.index])))
        }
        val sorted: MutableList<Hint> = out.sortedByDescending { it.priority }.toMutableList()
        if (canStock()) sorted.add(Hint.Stock)
        return sorted
    }
}
