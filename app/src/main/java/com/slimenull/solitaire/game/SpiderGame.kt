package com.slimenull.solitaire.game

import java.util.Random

const val SPADES = 0
const val HEARTS = 1
const val CLUBS = 2
const val DIAMONDS = 3

const val PILE_COUNT = 10
const val CARD_COUNT = 104
const val START_SCORE = 500
const val RUN_BONUS = 100

class Card(val id: Int, val suit: Int, val rank: Int) {
    val isRed get() = suit == HEARTS || suit == DIAMONDS
}

sealed class Hint {
    /** Move the cards of [fromPile] starting at [index] onto [toPile]. */
    data class Move(val fromPile: Int, val index: Int, val toPile: Int, val priority: Int) : Hint()
    data object Deal : Hint()
}

/** Things that happened as a side effect of a move; the view uses them for choreography. */
class MoveResult(
    val moved: List<Int> = emptyList(),
    val flipped: List<Int> = emptyList(),
    val completedRuns: List<List<Int>> = emptyList(),
)

/**
 * Spider Solitaire rules engine. Two decks, ten tableau piles, fifty-card stock dealt ten at a time,
 * eight King-to-Ace same-suit runs to clear. Undo is snapshot based so every operation (including
 * deals and completed runs) reverts exactly.
 */
class SpiderGame private constructor(val suits: Int, val seed: Long) {
    val cards: Array<Card> = Array(CARD_COUNT) { id ->
        val deck = id / 13
        val suit = when (suits) {
            1 -> SPADES
            2 -> if (deck % 2 == 0) SPADES else HEARTS
            else -> deck % 4
        }
        Card(id, suit, id % 13 + 1)
    }
    val piles = Array(PILE_COUNT) { ArrayList<Int>() }
    val stock = ArrayList<Int>()
    val foundations = ArrayList<List<Int>>()
    val faceUp = BooleanArray(CARD_COUNT)
    var score = START_SCORE
        private set
    var moves = 0
        private set
    var elapsedMs = 0L
    /** Whether this game has been counted as "played" in the statistics. */
    var counted = false
    private val undoStack = ArrayList<String>()

    val isWon get() = foundations.size == 8
    val canUndo get() = undoStack.isNotEmpty()
    val dealsLeft get() = stock.size / PILE_COUNT

    fun card(id: Int) = cards[id]

    private fun dealInitial() {
        val deck = (0 until CARD_COUNT).toMutableList()
        val rnd = Random(seed * 1_000_003L + suits)
        for (i in deck.size - 1 downTo 1) {
            val j = rnd.nextInt(i + 1)
            val t = deck[i]; deck[i] = deck[j]; deck[j] = t
        }
        for (i in 0 until 54) piles[i % PILE_COUNT].add(deck[i])
        for (i in 54 until CARD_COUNT) stock.add(deck[i])
        for (p in piles) faceUp[p.last()] = true
    }

    // ---- queries -------------------------------------------------------------------------

    /** Index where the movable same-suit descending run at the top of [pile] begins. */
    fun runStart(pile: Int): Int {
        val p = piles[pile]
        if (p.isEmpty()) return 0
        var i = p.size - 1
        while (i > 0) {
            val below = p[i - 1]
            if (!faceUp[below]) break
            val a = cards[below]; val b = cards[p[i]]
            if (a.suit != b.suit || a.rank != b.rank + 1) break
            i--
        }
        return i
    }

    fun canPickUp(pile: Int, index: Int): Boolean {
        val p = piles[pile]
        if (index !in p.indices || !faceUp[p[index]]) return false
        return index >= runStart(pile)
    }

    fun canDrop(cardId: Int, toPile: Int): Boolean {
        val p = piles[toPile]
        return p.isEmpty() || cards[p.last()].rank == cards[cardId].rank + 1
    }

    fun canMove(fromPile: Int, index: Int, toPile: Int) =
        fromPile != toPile && canPickUp(fromPile, index) && canDrop(piles[fromPile][index], toPile)

    fun canDeal() = stock.isNotEmpty() && piles.none { it.isEmpty() }

    // ---- actions -------------------------------------------------------------------------

    fun move(fromPile: Int, index: Int, toPile: Int): MoveResult? {
        if (!canMove(fromPile, index, toPile)) return null
        pushUndo()
        val src = piles[fromPile]
        val moving = src.subList(index, src.size).toList()
        repeat(moving.size) { src.removeAt(src.size - 1) }
        piles[toPile].addAll(moving)
        moves++
        score--
        val flipped = ArrayList<Int>()
        flipTop(fromPile, flipped)
        val runs = ArrayList<List<Int>>()
        collectRun(toPile, runs, flipped)
        return MoveResult(moving, flipped, runs)
    }

    fun deal(): MoveResult? {
        if (!canDeal()) return null
        pushUndo()
        val dealt = ArrayList<Int>()
        for (p in piles) {
            val id = stock.removeAt(stock.size - 1)
            faceUp[id] = true
            p.add(id)
            dealt.add(id)
        }
        moves++
        score--
        val flipped = ArrayList<Int>()
        val runs = ArrayList<List<Int>>()
        for (i in 0 until PILE_COUNT) collectRun(i, runs, flipped)
        return MoveResult(dealt, flipped, runs)
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val currentMoves = moves
        restore(undoStack.removeAt(undoStack.size - 1))
        moves = currentMoves + 1
        score--
        return true
    }

    private fun flipTop(pile: Int, flipped: MutableList<Int>) {
        val p = piles[pile]
        if (p.isNotEmpty() && !faceUp[p.last()]) {
            faceUp[p.last()] = true
            flipped.add(p.last())
        }
    }

    private fun collectRun(pile: Int, runs: MutableList<List<Int>>, flipped: MutableList<Int>) {
        val p = piles[pile]
        if (p.size < 13) return
        val start = runStart(pile)
        if (p.size - start < 13) return
        val from = p.size - 13
        if (cards[p[from]].rank != 13) return
        val run = p.subList(from, p.size).toList()
        repeat(13) { p.removeAt(p.size - 1) }
        foundations.add(run.reversed()) // Ace first, King last (on top)
        score += RUN_BONUS
        runs.add(run)
        flipTop(pile, flipped)
    }

    // ---- hints ---------------------------------------------------------------------------

    /** Useful moves, best first. Dealing from the stock is offered last. */
    fun hints(): List<Hint> {
        val result = ArrayList<Hint.Move>()
        for (from in 0 until PILE_COUNT) {
            val src = piles[from]
            if (src.isEmpty()) continue
            val rs = runStart(from)
            for (index in rs until src.size) {
                val c = cards[src[index]]
                val below = if (index > 0) src[index - 1] else -1
                val belowUp = below >= 0 && faceUp[below]
                val belowCard = if (below >= 0) cards[below] else null
                val sitsOnNext = belowUp && belowCard!!.rank == c.rank + 1
                val sitsOnSameSuit = sitsOnNext && belowCard!!.suit == c.suit
                if (sitsOnSameSuit) continue // never break a same-suit run
                var bestEmpty = -1
                for (to in 0 until PILE_COUNT) {
                    if (to == from) continue
                    val dst = piles[to]
                    if (dst.isEmpty()) {
                        if (bestEmpty < 0) bestEmpty = to
                        continue
                    }
                    val top = cards[dst.last()]
                    if (top.rank != c.rank + 1) continue
                    val sameSuit = top.suit == c.suit
                    val reveals = below >= 0 && !belowUp
                    val empties = index == 0
                    var priority = 0
                    if (sameSuit) priority += 50 + (src.size - index)
                    if (reveals) priority += 40
                    if (empties) priority += 30
                    if (!sameSuit && sitsOnNext) continue // just shuffling between equal spots
                    if (priority == 0) {
                        // Different-suit move that doesn't reveal or empty anything: only helpful when it
                        // exposes a card that can then go somewhere useful.
                        if (belowCard != null && belowUp && freesUsefulCard(below, from)) priority = 10 else continue
                    }
                    result.add(Hint.Move(from, index, to, priority))
                }
                if (bestEmpty >= 0 && index > 0 && !sitsOnNext && index == rs) {
                    val reveals = !belowUp
                    result.add(Hint.Move(from, index, bestEmpty, if (reveals) 20 else 5))
                }
            }
        }
        val sorted: MutableList<Hint> = result.sortedByDescending { it.priority }.distinctBy { it.fromPile to it.index }.toMutableList()
        if (stock.isNotEmpty()) sorted.add(Hint.Deal)
        return sorted
    }

    private fun freesUsefulCard(cardId: Int, pile: Int): Boolean {
        val c = cards[cardId]
        for (to in 0 until PILE_COUNT) {
            if (to == pile) continue
            val dst = piles[to]
            if (dst.isNotEmpty() && cards[dst.last()].rank == c.rank + 1) return true
        }
        return false
    }

    /** True when no productive move remains and the stock is empty (or blocked with no empties fixable). */
    fun isStuck(): Boolean {
        if (isWon) return false
        if (stock.isNotEmpty()) return false
        // Any legal move at all counts as "not stuck" from the player's perspective only if it is useful.
        return hints().isEmpty()
    }

    // ---- persistence ---------------------------------------------------------------------

    private fun pushUndo() { undoStack.add(snapshot()) }

    private fun snapshot(): String {
        val sb = StringBuilder()
        sb.append(score).append(';').append(moves).append(';')
        for (p in piles) { p.joinTo(sb, ",") { (it * 2 + if (faceUp[it]) 1 else 0).toString() }; sb.append(';') }
        stock.joinTo(sb, ","); sb.append(';')
        foundations.joinTo(sb, "/") { run -> run.joinToString(",") }
        return sb.toString()
    }

    private fun restore(s: String) {
        val parts = s.split(';')
        score = parts[0].toInt()
        moves = parts[1].toInt()
        faceUp.fill(false)
        for (i in 0 until PILE_COUNT) {
            piles[i].clear()
            if (parts[2 + i].isNotEmpty()) for (code in parts[2 + i].split(',')) {
                val v = code.toInt()
                piles[i].add(v / 2)
                faceUp[v / 2] = v % 2 == 1
            }
        }
        stock.clear()
        if (parts[12].isNotEmpty()) parts[12].split(',').mapTo(stock) { it.toInt() }
        foundations.clear()
        if (parts[13].isNotEmpty()) for (run in parts[13].split('/')) {
            val ids = run.split(',').map { it.toInt() }
            ids.forEach { faceUp[it] = true }
            foundations.add(ids)
        }
    }

    fun serialize(): String =
        listOf("v1", suits, seed, elapsedMs, if (counted) 1 else 0, snapshot().replace(';', '!'),
            undoStack.joinToString("#") { it.replace(';', '!') }).joinToString("~")

    companion object {
        fun newGame(suits: Int, seed: Long) = SpiderGame(suits, seed).apply { dealInitial() }

        /** Debug helper: seven runs done, the last one needs a single move (Ace onto the 2). */
        fun nearWin() = SpiderGame(1, 0).apply {
            val found = (1..7).joinToString("/") { d -> (0..12).joinToString(",") { (d * 13 + it).toString() } }
            val pile0 = (12 downTo 1).joinToString(",") { (it * 2 + 1).toString() }
            restore("$START_SCORE;0;$pile0;1;;;;;;;;;;$found")
        }

        fun deserialize(s: String): SpiderGame? = try {
            val f = s.split('~')
            require(f[0] == "v1")
            SpiderGame(f[1].toInt(), f[2].toLong()).apply {
                elapsedMs = f[3].toLong()
                counted = f[4] == "1"
                restore(f[5].replace('!', ';'))
                if (f[6].isNotEmpty()) f[6].split('#').mapTo(undoStack) { it.replace('!', ';') }
            }
        } catch (e: Exception) {
            null
        }
    }
}
