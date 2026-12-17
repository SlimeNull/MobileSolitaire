package com.slimenull.solitaire.game

import java.util.Random

const val SPADES = 0
const val HEARTS = 1
const val CLUBS = 2
const val DIAMONDS = 3

class Card(val id: Int, val suit: Int, val rank: Int) {
    val isRed get() = suit == HEARTS || suit == DIAMONDS
}

enum class GameType(val key: String, val variants: IntArray) {
    KLONDIKE("klondike", intArrayOf(1, 3)),
    SPIDER("spider", intArrayOf(1, 2, 4)),
    FREECELL("freecell", intArrayOf(0)),
    PYRAMID("pyramid", intArrayOf(0)),
    TRIPEAKS("tripeaks", intArrayOf(0));

    fun statsKey(variant: Int) = "$key$variant"
}

enum class PileKind { TABLEAU, FOUNDATION, STOCK, WASTE, CELL, BOARD, DISCARD }

class Pile(val id: Int, val kind: PileKind, val index: Int) {
    val cards = ArrayList<Int>()
    val size get() = cards.size
    val lastIndex get() = cards.size - 1
    fun isEmpty() = cards.isEmpty()
    fun isNotEmpty() = cards.isNotEmpty()
    val top: Int get() = cards[cards.size - 1]
}

sealed class Hint {
    /** Move the cards of pile [from] starting at [index] onto pile [to]. */
    data class Move(val from: Int, val index: Int, val to: Int, val priority: Int = 0) : Hint()
    /** Single-tap action on the top card of [pile] (TriPeaks play, Pyramid king). */
    data class Tap(val pile: Int, val priority: Int = 0) : Hint()
    data object Stock : Hint()
}

/**
 * A group of cards that animate together; [stagger] spaces them out, [celebrate] marks a pile for sparkles.
 * For follow-up phases (a completed Spider run, a FreeCell auto-play) [origin] is the pile the cards were
 * sitting on, in [originCards] order, just before this phase — so the view can first show them landing there.
 */
class Phase(
    val ids: List<Int>,
    val stagger: Long = 0,
    val celebrate: Int = -1,
    val origin: Int = -1,
    val originCards: List<Int> = emptyList(),
)

class MoveResult {
    val phases = ArrayList<Phase>()
    val flipped = ArrayList<Int>()
    var recycled = false
    var streak = 0
    fun phase(ids: List<Int>, stagger: Long = 0, celebrate: Int = -1, origin: Int = -1, originCards: List<Int> = emptyList()) {
        if (ids.isNotEmpty()) phases.add(Phase(ids, stagger, celebrate, origin, originCards))
    }
}

/**
 * Shared machinery for every solitaire: piles of card ids, face-up flags, score/moves, snapshot-based
 * undo and serialization. Subclasses define piles, the deal and the rules.
 */
abstract class CardGame(val type: GameType, val variant: Int, val seed: Long) {
    abstract val deckCount: Int
    lateinit var cards: Array<Card>
        private set
    lateinit var faceUp: BooleanArray
        private set
    val piles = ArrayList<Pile>()
    var score = 0
        protected set
    var moves = 0
        private set
    var elapsedMs = 0L
    var counted = false
    /** Game specific counters (recycles, streaks…), included in snapshots. */
    protected val state = IntArray(4)
    private val undoStack = ArrayList<String>()

    val canUndo get() = undoStack.isNotEmpty()
    val cardCount get() = cards.size

    fun card(id: Int) = cards[id]

    protected open fun makeCard(id: Int) = Card(id, id / 13 % 4, id % 13 + 1)
    protected abstract fun setupPiles()
    protected abstract fun deal(deck: MutableList<Int>)
    abstract val isWon: Boolean
    abstract fun canPick(p: Pile, index: Int): Boolean
    abstract fun canDrop(from: Pile, index: Int, to: Pile): Boolean
    protected abstract fun performMove(from: Pile, index: Int, to: Pile, r: MoveResult)
    abstract fun hints(): List<Hint>

    open fun canStock() = false
    /** True when the stock has cards but a rule (e.g. Spider's empty columns) blocks dealing. */
    open fun stockBlocked() = false
    protected open fun stockAction(r: MoveResult) {}
    open fun canTap(p: Pile, index: Int) = false
    protected open fun tapAction(p: Pile, r: MoveResult) {}
    protected open fun afterAction(r: MoveResult) {}
    open val undoPenalty = 0
    /** False for games played purely by tapping (TriPeaks): a tap never selects. */
    open val usesSelection = true
    open fun isStuck() = !isWon && hints().isEmpty() && legalMoves().isEmpty()

    /** A stronger suggestion than [hints] when the game has a planner (Spider); shown first by the Hint button. */
    open fun smartHint(): Hint? = null

    /**
     * Every legal action, including ones the hint engine considers pointless. Moving a whole pile into an
     * empty pile is skipped because it never changes anything.
     */
    fun legalMoves(): List<Hint> {
        val out = ArrayList<Hint>()
        for (from in piles) {
            if (from.isEmpty()) continue
            for (idx in from.cards.indices) {
                if (!canPick(from, idx)) continue
                for (to in piles) {
                    if (to === from || !canDrop(from, idx, to)) continue
                    if (idx == 0 && to.isEmpty() && to.kind == from.kind) continue
                    out.add(Hint.Move(from.id, idx, to.id))
                }
            }
            if (canTap(from, from.lastIndex)) out.add(Hint.Tap(from.id))
        }
        if (canStock()) out.add(Hint.Stock)
        return out
    }
    open fun canAutoComplete() = false
    open fun autoCompleteMove(): Hint.Move? = null
    open fun winBonus(seconds: Long) = 0

    fun applyWinBonus(seconds: Long): Int {
        val b = winBonus(seconds)
        score += b
        return b
    }

    protected fun addPiles(kind: PileKind, n: Int): List<Pile> =
        List(n) { i -> Pile(piles.size, kind, i).also { piles.add(it) } }

    internal fun initialize(fresh: Boolean) {
        cards = Array(deckCount * 52) { makeCard(it) }
        faceUp = BooleanArray(cards.size)
        setupPiles()
        if (fresh) {
            val deck = (0 until cards.size).toMutableList()
            shuffle(deck)
            deal(deck)
        }
    }

    protected open fun shuffle(deck: MutableList<Int>) {
        val rnd = Random(seed * 1_000_003L + type.ordinal * 31 + variant)
        for (i in deck.size - 1 downTo 1) {
            val j = rnd.nextInt(i + 1)
            val t = deck[i]; deck[i] = deck[j]; deck[j] = t
        }
    }

    // ---- actions -------------------------------------------------------------------------

    fun canMove(from: Int, index: Int, to: Int): Boolean {
        if (from == to) return false
        val f = piles[from]; val t = piles[to]
        return index in f.cards.indices && canPick(f, index) && canDrop(f, index, t)
    }

    fun move(from: Int, index: Int, to: Int): MoveResult? {
        if (!canMove(from, index, to)) return null
        pushUndo()
        val r = MoveResult()
        performMove(piles[from], index, piles[to], r)
        moves++
        afterAction(r)
        return r
    }

    fun stock(): MoveResult? {
        if (!canStock()) return null
        pushUndo()
        val r = MoveResult()
        stockAction(r)
        moves++
        afterAction(r)
        return r
    }

    fun tap(pile: Int, index: Int): MoveResult? {
        val p = piles[pile]
        if (index != p.lastIndex || !canTap(p, index)) return null
        pushUndo()
        val r = MoveResult()
        tapAction(p, r)
        moves++
        afterAction(r)
        return r
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val currentMoves = moves
        restore(undoStack.removeAt(undoStack.size - 1))
        moves = currentMoves + 1
        score -= undoPenalty
        return true
    }

    /** Best destination for an auto-move (double tap): foundations first, then building moves. */
    open fun bestTarget(from: Int, index: Int): Int? {
        var best: Int? = null
        var bestScore = Int.MIN_VALUE
        val moving = cards[piles[from].cards[index]]
        for (p in piles) {
            if (!canMove(from, index, p.id)) continue
            val s = when (p.kind) {
                PileKind.FOUNDATION -> 100
                PileKind.DISCARD -> 90
                PileKind.TABLEAU -> if (p.isEmpty()) 10 else if (cards[p.top].suit == moving.suit) 60 else 50
                PileKind.CELL -> 5
                else -> 40
            }
            if (s > bestScore) { bestScore = s; best = p.id }
        }
        return best
    }

    // ---- helpers for subclasses -----------------------------------------------------------

    protected fun transfer(from: Pile, index: Int, to: Pile): List<Int> {
        val moving = from.cards.subList(index, from.size).toList()
        repeat(moving.size) { from.cards.removeAt(from.size - 1) }
        to.cards.addAll(moving)
        return moving
    }

    protected fun flipTop(p: Pile, r: MoveResult): Boolean {
        if (p.isNotEmpty() && !faceUp[p.top]) {
            faceUp[p.top] = true
            r.flipped.add(p.top)
            return true
        }
        return false
    }

    protected fun foundationAccepts(f: Pile, cardId: Int): Boolean {
        val c = cards[cardId]
        if (f.isEmpty()) return c.rank == 1
        val t = cards[f.top]
        return t.suit == c.suit && t.rank + 1 == c.rank
    }

    protected fun isAltRun(p: Pile, index: Int): Boolean {
        if (!faceUp[p.cards[index]]) return false
        for (k in index until p.lastIndex) {
            val a = cards[p.cards[k]]; val b = cards[p.cards[k + 1]]
            if (a.isRed == b.isRed || a.rank != b.rank + 1) return false
        }
        return true
    }

    // ---- persistence ---------------------------------------------------------------------

    private fun pushUndo() { undoStack.add(snapshot()) }

    private fun snapshot(): String {
        val sb = StringBuilder()
        sb.append(score).append(';').append(moves).append(';')
        state.joinTo(sb, ","); sb.append(';')
        for ((i, p) in piles.withIndex()) {
            if (i > 0) sb.append(';')
            p.cards.joinTo(sb, ",") { (it * 2 + if (faceUp[it]) 1 else 0).toString() }
        }
        return sb.toString()
    }

    private fun restore(s: String) {
        val parts = s.split(';')
        score = parts[0].toInt()
        moves = parts[1].toInt()
        parts[2].split(',').forEachIndexed { i, v -> state[i] = v.toInt() }
        faceUp.fill(false)
        for ((i, p) in piles.withIndex()) {
            p.cards.clear()
            val str = parts[3 + i]
            if (str.isNotEmpty()) for (code in str.split(',')) {
                val v = code.toInt()
                p.cards.add(v / 2)
                faceUp[v / 2] = v % 2 == 1
            }
        }
    }

    protected fun setInitialScore(s: Int) { score = s }

    fun serialize(): String =
        listOf("v2", type.name, variant, seed, elapsedMs, if (counted) 1 else 0, snapshot().replace(';', '!'),
            undoStack.joinToString("#") { it.replace(';', '!') }).joinToString("~")

    companion object {
        fun create(type: GameType, variant: Int, seed: Long): CardGame = instantiate(type, variant, seed).apply { initialize(true) }

        private fun instantiate(type: GameType, variant: Int, seed: Long): CardGame = when (type) {
            GameType.KLONDIKE -> KlondikeGame(variant, seed)
            GameType.SPIDER -> SpiderGame(variant, seed)
            GameType.FREECELL -> FreeCellGame(seed)
            GameType.PYRAMID -> PyramidGame(seed)
            GameType.TRIPEAKS -> TriPeaksGame(seed)
        }

        fun deserialize(s: String): CardGame? = try {
            val f = s.split('~')
            require(f[0] == "v2")
            instantiate(GameType.valueOf(f[1]), f[2].toInt(), f[3].toLong()).apply {
                initialize(false)
                elapsedMs = f[4].toLong()
                counted = f[5] == "1"
                restore(f[6].replace('!', ';'))
                if (f[7].isNotEmpty()) f[7].split('#').mapTo(undoStack) { it.replace('!', ';') }
            }
        } catch (e: Exception) {
            null
        }

        /** Debug helper used by tests and the debug-only launch extra. */
        fun debugRestore(g: CardGame, snapshot: String) = g.restore(snapshot)
    }
}
