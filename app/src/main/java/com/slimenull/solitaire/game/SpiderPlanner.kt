package com.slimenull.solitaire.game

import java.util.Random

/**
 * Chooses a Spider move the way a strong player would, without peeking at face-down cards: it searches a few
 * moves ahead over face-up cards only, treats any line that turns a hidden card over as a leaf (scored as
 * progress, but not explored further), and picks the first move of the best line. Deals only when no line
 * improves the position. Used for the in-game hint and to vet deals offline.
 */
class SpiderPlanner(private val g: SpiderGame, private val nodeLimit: Int = 4000, private val maxDepth: Int = 5, private val rnd: Random? = null) {
    private val rank = IntArray(104) { g.card(it).rank }
    private val suit = IntArray(104) { g.card(it).suit }

    private class S(val piles: Array<IntArray>, val down: IntArray, val done: Int, val reveals: Int, val first: Hint?)

    /** Cards below these indices were face down when planning started: their identity is unknown. */
    private val hidden = IntArray(10) { p -> g.tableau[p].cards.count { !g.faceUp[it] } }
    private var nodes = 0
    private val seen = HashSet<Long>()

    /** Best action from the current position, or null when nothing helps and no deal is possible. */
    fun choose(): Hint? {
        val start = S(Array(10) { g.tableau[it].cards.toIntArray() }, IntArray(10) { p -> g.tableau[p].cards.count { !g.faceUp[it] } }, 0, 0, null)
        val base = score(start)
        // Normal look-ahead first; if nothing improves, look much deeper for a line that uncovers a card or
        // empties a column. Only when neither helps is it time to deal a new row.
        for ((depth, limit) in listOf(maxDepth to nodeLimit, maxDepth * 2 to nodeLimit * 10)) {
            val (move, sc) = search(start, depth, limit)
            if (move != null && sc > base) return move
        }
        return if (g.canStock()) Hint.Stock else null
    }

    private fun search(start: S, maxDepth: Int, limit: Int): Pair<Hint?, Int> {
        nodes = 0
        seen.clear()
        var bestScore = Int.MIN_VALUE
        var best: Hint? = null
        fun visit(s: S, depth: Int) {
            if (nodes++ > limit) return
            if (!seen.add(hash(s))) return
            if (s.first != null) {
                val sc = score(s) * 8 + (rnd?.nextInt(8) ?: 0)
                if (sc > bestScore) { bestScore = sc; best = s.first }
            }
            if (depth == maxDepth || s.reveals > 0) return
            for (n in successors(s)) visit(n, depth + 1)
        }
        visit(start, 0)
        return best to if (best == null) Int.MIN_VALUE else bestScore / 8
    }

    private fun successors(s: S): List<S> {
        val out = ArrayList<S>()
        var firstEmpty = -1
        for (p in 0 until 10) if (s.piles[p].isEmpty()) { firstEmpty = p; break }
        for (src in 0 until 10) {
            val pile = s.piles[src]
            if (pile.isEmpty()) continue
            val rs = runStart(pile, s.down[src])
            for (k in rs until pile.size) {
                val c = pile[k]
                val belowUp = k - 1 >= s.down[src]
                val below = if (k > 0) pile[k - 1] else -1
                val sitsNext = belowUp && rank[below] == rank[c] + 1
                if (sitsNext && suit[below] == suit[c]) continue
                for (dst in 0 until 10) {
                    if (dst == src || s.piles[dst].isEmpty()) continue
                    val top = s.piles[dst].last()
                    if (rank[top] != rank[c] + 1) continue
                    if (sitsNext && suit[top] != suit[c]) continue
                    out.add(move(s, src, k, dst))
                }
                if (firstEmpty >= 0 && k > 0 && !(sitsNext && k != rs)) out.add(move(s, src, k, firstEmpty))
            }
        }
        return out
    }

    private fun runStart(pile: IntArray, down: Int): Int {
        if (pile.isEmpty()) return 0
        var i = pile.size - 1
        while (i > down) {
            val a = pile[i - 1]; val b = pile[i]
            if (suit[a] != suit[b] || rank[a] != rank[b] + 1) break
            i--
        }
        return i
    }

    private fun move(s: S, src: Int, k: Int, dst: Int): S {
        val piles = s.piles.copyOf()
        val down = s.down.copyOf()
        piles[dst] = s.piles[dst] + s.piles[src].copyOfRange(k, s.piles[src].size)
        piles[src] = s.piles[src].copyOf(k)
        var reveals = s.reveals
        if (piles[src].isNotEmpty() && down[src] >= piles[src].size) { down[src] = piles[src].size - 1; reveals++ }
        var done = s.done
        val n = piles[dst].size
        if (n >= 13 && n - 13 >= down[dst] && rank[piles[dst][n - 13]] == 13 &&
            (n - 13 until n - 1).all { suit[piles[dst][it]] == suit[piles[dst][it + 1]] && rank[piles[dst][it]] == rank[piles[dst][it + 1]] + 1 }
        ) {
            piles[dst] = piles[dst].copyOf(n - 13)
            done++
            if (piles[dst].isNotEmpty() && down[dst] >= piles[dst].size) { down[dst] = piles[dst].size - 1; reveals++ }
        }
        return S(piles, down, done, reveals, s.first ?: Hint.Move(g.tableau[src].id, k, g.tableau[dst].id))
    }

    /** Position quality from visible cards only (a card turned over during planning still counts as unknown). */
    private fun score(s: S): Int {
        var sc = s.done * 4000 + s.reveals * 300
        for (p in 0 until 10) {
            val pile = s.piles[p]
            val d = maxOf(s.down[p], minOf(hidden[p], pile.size))
            sc -= s.down[p] * 60
            if (pile.isEmpty()) sc += 250
            for (i in d until pile.size - 1) {
                val a = pile[i]; val b = pile[i + 1]
                if (rank[a] == rank[b] + 1) sc += if (suit[a] == suit[b]) 45 else 10
            }
            // A column topped by a long same-suit run is easier to finish.
            if (pile.isNotEmpty()) sc += (pile.size - runStart(pile, d)) * 6
        }
        return sc
    }

    private fun hash(s: S): Long {
        var h = -3750763034362895579L
        for (p in 0 until 10) {
            val pile = s.piles[p]
            for (i in pile.indices) h = (h xor (if (i < maxOf(s.down[p], minOf(hidden[p], pile.size))) 999 else suit[pile[i]] * 16 + rank[pile[i]]).toLong()) * 1099511628211L
            h = (h xor 255L) * 1099511628211L
        }
        return h
    }

}
