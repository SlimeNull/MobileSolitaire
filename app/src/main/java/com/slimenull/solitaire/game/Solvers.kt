package com.slimenull.solitaire.game

/**
 * Full-information solvers (they can see face-down cards) used offline to find winnable deals. Each returns
 * a list of actions in engine terms that can be replayed with [replay], or null when no win was found within
 * the node budget.
 */
object Solvers {
    class Result(val actions: List<Hint>, val nodes: Int)

    fun solve(g: CardGame, nodeLimit: Int): Result? = when (g) {
        is SpiderGame -> if (g.variant == 4) SpiderBeamSolver(g, beamWidth = nodeLimit).solve() else SpiderSolver(g, nodeLimit).solve()
        is KlondikeGame -> KlondikeSolver(g, nodeLimit).solve()
        is PyramidGame -> PyramidSolver(g, nodeLimit).solve()
        is TriPeaksGame -> TriPeaksSolver(g, nodeLimit).solve()
        else -> null
    }

    /** Plays [actions] on [g] through the normal engine; true if the game ends up won. */
    fun replay(g: CardGame, actions: List<Hint>): Boolean {
        for (a in actions) {
            val ok = when (a) {
                is Hint.Move -> {
                    val from = g.piles[a.from]
                    val idx = if (from.kind == PileKind.TABLEAU) a.index else from.lastIndex
                    g.move(a.from, idx, a.to) != null
                }
                is Hint.Tap -> g.tap(a.pile, g.piles[a.pile].lastIndex) != null
                Hint.Stock -> g.stock() != null
            }
            if (!ok) return false
        }
        return g.isWon
    }
}

private const val FNV_OFFSET = -3750763034362895579L
private const val FNV_PRIME = 1099511628211L

// =========================================================================================
// Spider
// =========================================================================================

private class SpiderSolver(g: SpiderGame, private val limit: Int) {
    private val rank = IntArray(104) { g.card(it).rank }
    private val suit = IntArray(104) { g.card(it).suit }
    private val pileIds = IntArray(10) { g.tableau[it].id }
    private val piles = Array(10) { IntArray(104) }
    private val sizes = IntArray(10)
    private val down = IntArray(10)
    private val deals: Array<IntArray>
    private var dealt = 0
    private var done = 0
    private val seen = HashSet<Long>()
    private var nodes = 0
    private val path = ArrayList<Hint>()

    init {
        for (p in 0 until 10) {
            val src = g.tableau[p]
            src.cards.forEachIndexed { i, id -> piles[p][i] = id }
            sizes[p] = src.size
            down[p] = src.cards.count { !g.faceUp[it] }
        }
        val stock = g.stockPile.cards
        deals = Array(stock.size / 10) { k -> IntArray(10) { p -> stock[stock.size - 1 - (k * 10 + p)] } }
        done = g.completedRuns
    }

    fun solve(): Solvers.Result? = if (dfs()) Solvers.Result(path.toList(), nodes) else null

    private fun runStart(p: Int): Int {
        val n = sizes[p]
        if (n == 0) return 0
        var i = n - 1
        while (i > down[p]) {
            val a = piles[p][i - 1]; val b = piles[p][i]
            if (suit[a] != suit[b] || rank[a] != rank[b] + 1) break
            i--
        }
        return i
    }

    private fun hash(): Long {
        var h = FNV_OFFSET
        for (p in 0 until 10) {
            for (i in 0 until sizes[p]) {
                val c = piles[p][i]
                h = (h xor (suit[c] * 16 + rank[c] + if (i < down[p]) 100 else 0).toLong()) * FNV_PRIME
            }
            h = (h xor 255L) * FNV_PRIME
        }
        return (h xor dealt.toLong()) * FNV_PRIME
    }

    private class Move(val from: Int, val index: Int, val to: Int, val priority: Int)

    private fun moves(): List<Move> {
        val out = ArrayList<Move>()
        var hasEmpty = false
        var firstEmpty = -1
        for (p in 0 until 10) if (sizes[p] == 0) { hasEmpty = true; if (firstEmpty < 0) firstEmpty = p }
        for (src in 0 until 10) {
            val n = sizes[src]
            if (n == 0) continue
            val rs = runStart(src)
            for (k in rs until n) {
                val c = piles[src][k]
                val belowUp = k - 1 >= down[src]
                val below = if (k > 0) piles[src][k - 1] else -1
                val sitsNext = belowUp && rank[below] == rank[c] + 1
                if (sitsNext && suit[below] == suit[c]) continue
                val reveals = k > 0 && k == down[src]
                for (dst in 0 until 10) {
                    if (dst == src || sizes[dst] == 0) continue
                    val top = piles[dst][sizes[dst] - 1]
                    if (rank[top] != rank[c] + 1) continue
                    val same = suit[top] == suit[c]
                    if (sitsNext && !same) continue
                    var pr = 0
                    if (same) pr += 100 + (n - k)
                    if (reveals) pr += 60
                    if (k == 0) pr += 40
                    if (pr == 0) { if (k != rs) continue; pr = 1 }
                    out.add(Move(src, k, dst, pr))
                }
                if (firstEmpty >= 0 && k == rs && k > 0 && !sitsNext) out.add(Move(src, k, firstEmpty, if (reveals) 30 else 3))
            }
        }
        if (!hasEmpty && dealt < deals.size) out.add(Move(-1, 0, -1, -5))
        out.sortByDescending { it.priority }
        return out
    }

    private fun flip(p: Int) { if (sizes[p] > 0 && down[p] >= sizes[p]) down[p] = sizes[p] - 1 }

    private fun collect(p: Int) {
        val n = sizes[p]
        if (n < 13 || n - 13 < down[p]) return
        val start = n - 13
        if (rank[piles[p][start]] != 13) return
        for (i in start until n - 1) {
            val a = piles[p][i]; val b = piles[p][i + 1]
            if (suit[a] != suit[b] || rank[a] != rank[b] + 1) return
        }
        sizes[p] = start
        done++
        flip(p)
    }

    private fun dfs(): Boolean {
        if (done == 8) return true
        if (++nodes > limit) return false
        if (!seen.add(hash())) return false
        for (m in moves()) {
            val saved = Array(10) { piles[it].copyOf(sizes[it]) }
            val sSizes = sizes.copyOf(); val sDown = down.copyOf(); val sDealt = dealt; val sDone = done
            if (m.from < 0) {
                for (p in 0 until 10) { piles[p][sizes[p]++] = deals[dealt][p] }
                dealt++
                for (p in 0 until 10) collect(p)
                path.add(Hint.Stock)
            } else {
                val cnt = sizes[m.from] - m.index
                for (i in 0 until cnt) piles[m.to][sizes[m.to] + i] = piles[m.from][m.index + i]
                sizes[m.to] += cnt
                sizes[m.from] = m.index
                flip(m.from)
                collect(m.to)
                path.add(Hint.Move(pileIds[m.from], m.index, pileIds[m.to]))
            }
            if (dfs()) return true
            path.removeAt(path.size - 1)
            for (p in 0 until 10) saved[p].copyInto(piles[p])
            sSizes.copyInto(sizes); sDown.copyInto(down); dealt = sDealt; done = sDone
            if (nodes > limit) return false
        }
        return false
    }
}

/**
 * Beam search for four-suit Spider, where depth-first search drowns: each layer keeps only the [beamWidth]
 * best positions by a score that rewards completed runs, same-suit chains, revealed cards and empty columns.
 */
private class SpiderBeamSolver(g: SpiderGame, private val beamWidth: Int) {
    private val rank = IntArray(104) { g.card(it).rank }
    private val suit = IntArray(104) { g.card(it).suit }
    private val pileIds = IntArray(10) { g.tableau[it].id }
    private val deals: Array<IntArray>
    private val start: S
    private var nodes = 0

    private class PathNode(val parent: PathNode?, val action: Hint)
    private class S(val piles: Array<IntArray>, val down: IntArray, val dealt: Int, val done: Int, val path: PathNode?) { var score = 0 }

    init {
        val stock = g.stockPile.cards
        deals = Array(stock.size / 10) { k -> IntArray(10) { p -> stock[stock.size - 1 - (k * 10 + p)] } }
        start = S(Array(10) { g.tableau[it].cards.toIntArray() }, IntArray(10) { p -> g.tableau[p].cards.count { !g.faceUp[it] } }, 0, g.completedRuns, null)
    }

    fun solve(): Solvers.Result? {
        var beam = listOf(start)
        val seen = HashSet<Long>()
        repeat(1500) {
            val next = ArrayList<S>()
            for (s in beam) for (n in successors(s)) {
                nodes++
                if (n.done == 8) return Solvers.Result(actions(n), nodes)
                if (seen.add(hash(n))) { n.score = score(n); next.add(n) }
            }
            if (next.isEmpty()) return null
            next.sortByDescending { it.score }
            beam = if (next.size > beamWidth) next.subList(0, beamWidth) else next
        }
        return null
    }

    private fun actions(s: S): List<Hint> {
        val out = ArrayList<Hint>()
        var p = s.path
        while (p != null) { out.add(p.action); p = p.parent }
        out.reverse()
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
        if (firstEmpty < 0 && s.dealt < deals.size) {
            val piles = Array(10) { p -> s.piles[p] + deals[s.dealt][p] }
            val down = s.down.copyOf()
            var done = s.done
            for (p in 0 until 10) done += collect(piles, down, p)
            out.add(S(piles, down, s.dealt + 1, done, PathNode(s.path, Hint.Stock)))
        }
        return out
    }

    private fun move(s: S, src: Int, k: Int, dst: Int): S {
        val piles = s.piles.copyOf()
        val down = s.down.copyOf()
        piles[dst] = s.piles[dst] + s.piles[src].copyOfRange(k, s.piles[src].size)
        piles[src] = s.piles[src].copyOf(k)
        if (piles[src].isNotEmpty() && down[src] >= piles[src].size) down[src] = piles[src].size - 1
        val done = s.done + collect(piles, down, dst)
        return S(piles, down, s.dealt, done, PathNode(s.path, Hint.Move(pileIds[src], k, pileIds[dst])))
    }

    private fun collect(piles: Array<IntArray>, down: IntArray, p: Int): Int {
        val pile = piles[p]
        val n = pile.size
        if (n < 13 || n - 13 < down[p] || rank[pile[n - 13]] != 13) return 0
        for (i in n - 13 until n - 1) if (suit[pile[i]] != suit[pile[i + 1]] || rank[pile[i]] != rank[pile[i + 1]] + 1) return 0
        piles[p] = pile.copyOf(n - 13)
        if (piles[p].isNotEmpty() && down[p] >= piles[p].size) down[p] = piles[p].size - 1
        return 1
    }

    private fun score(s: S): Int {
        var sc = s.done * 5000
        for (p in 0 until 10) {
            val pile = s.piles[p]
            val d = s.down[p]
            sc -= d * 60
            if (pile.isEmpty()) sc += 150
            for (i in d until pile.size - 1) {
                val a = pile[i]; val b = pile[i + 1]
                if (rank[a] == rank[b] + 1) sc += if (suit[a] == suit[b]) 40 else 8
            }
        }
        return sc
    }

    private fun hash(s: S): Long {
        var h = FNV_OFFSET
        for (p in 0 until 10) {
            val pile = s.piles[p]
            for (i in pile.indices) h = (h xor (suit[pile[i]] * 16 + rank[pile[i]] + if (i < s.down[p]) 100 else 0).toLong()) * FNV_PRIME
            h = (h xor 255L) * FNV_PRIME
        }
        return (h xor s.dealt.toLong()) * FNV_PRIME
    }
}

// =========================================================================================
// Klondike
// =========================================================================================

private class KlondikeSolver(private val g: KlondikeGame, private val limit: Int) {
    private val draw = g.variant
    private val rank = IntArray(52) { g.card(it).rank }
    private val suit = IntArray(52) { g.card(it).suit }
    private val red = BooleanArray(52) { g.card(it).isRed }
    private val tab = Array(7) { IntArray(52) }
    private val sizes = IntArray(7)
    private val down = IntArray(7)
    private val foundTop = IntArray(4)        // rank on each engine foundation pile
    private val foundSuit = IntArray(4) { -1 }
    private val talon = IntArray(24)
    private var tn = 0
    private var w = 0
    private val seen = HashSet<Long>()
    private var nodes = 0
    private val path = ArrayList<Hint>()

    init {
        for (p in 0 until 7) {
            val src = g.tableau[p]
            src.cards.forEachIndexed { i, id -> tab[p][i] = id }
            sizes[p] = src.size
            down[p] = src.cards.count { !g.faceUp[it] }
        }
        for (f in 0 until 4) {
            val fp = g.foundations[f]
            if (fp.isNotEmpty()) { foundSuit[f] = suit[fp.top]; foundTop[f] = fp.size }
        }
        // Talon in draw order: waste (bottom to top, the first w entries) followed by the stock as it will be drawn.
        val waste = g.waste.cards
        val stock = g.stockPile.cards
        for (i in waste.indices) talon[i] = waste[i]
        for (i in stock.indices) talon[waste.size + i] = stock[stock.size - 1 - i]
        tn = waste.size + stock.size
        w = waste.size
    }

    fun solve(): Solvers.Result? = if (dfs()) Solvers.Result(path.toList(), nodes) else null

    private fun foundationFor(c: Int): Int {
        for (f in 0 until 4) if (foundSuit[f] == suit[c] && foundTop[f] == rank[c] - 1) return f
        if (rank[c] == 1) for (f in 0 until 4) if (foundSuit[f] < 0) return f
        return -1
    }

    private fun suitTop(s: Int): Int { for (f in 0 until 4) if (foundSuit[f] == s) return foundTop[f]; return 0 }

    private fun safe(c: Int): Boolean {
        if (rank[c] <= 2) return true
        val opp = if (red[c]) intArrayOf(SPADES, CLUBS) else intArrayOf(HEARTS, DIAMONDS)
        return suitTop(opp[0]) >= rank[c] - 1 && suitTop(opp[1]) >= rank[c] - 1
    }

    private fun fits(c: Int, p: Int): Boolean {
        if (sizes[p] == 0) return rank[c] == 13
        val t = tab[p][sizes[p] - 1]
        return red[t] != red[c] && rank[t] == rank[c] + 1
    }

    private fun hash(): Long {
        var h = FNV_OFFSET
        for (p in 0 until 7) {
            for (i in 0 until sizes[p]) h = (h xor (tab[p][i] + if (i < down[p]) 64 else 0).toLong()) * FNV_PRIME
            h = (h xor 255L) * FNV_PRIME
        }
        for (f in 0 until 4) h = (h xor (foundSuit[f] * 16 + foundTop[f] + 20).toLong()) * FNV_PRIME
        for (i in 0 until tn) h = (h xor talon[i].toLong()) * FNV_PRIME
        return (h xor (w + 1000).toLong()) * FNV_PRIME
    }

    private fun won() = foundTop.sum() == 52

    private class Move(val kind: Int, val from: Int, val index: Int, val to: Int, val priority: Int)
    // kind: 0 tableau->foundation, 1 waste->foundation, 2 tableau->tableau, 3 waste->tableau, 4 draw

    private fun moves(): List<Move> {
        val out = ArrayList<Move>()
        for (p in 0 until 7) {
            val n = sizes[p]
            if (n == 0) continue
            val top = tab[p][n - 1]
            val f = foundationFor(top)
            if (f >= 0) out.add(Move(0, p, n - 1, f, if (n - 1 == down[p] && down[p] > 0) 95 else 90))
            val first = down[p]
            for (k in first until n) {
                // run from k must be alternating (it always is from the first face-up card in a legal state)
                val c = tab[p][k]
                var emptyTried = false
                for (d in 0 until 7) {
                    if (d == p || !fits(c, d)) continue
                    if (sizes[d] == 0) { if (emptyTried) continue; emptyTried = true }
                    val pr = when {
                        k == first && first > 0 -> 70
                        k == first && sizes[d] == 0 -> -1 // king already at the bottom of a column
                        k == first -> 15
                        foundationFor(tab[p][k - 1]) >= 0 -> 60
                        else -> -1
                    }
                    if (pr > 0) out.add(Move(2, p, k, d, pr))
                }
            }
        }
        if (w > 0) {
            val c = talon[w - 1]
            val f = foundationFor(c)
            if (f >= 0) out.add(Move(1, -1, 0, f, 85))
            var emptyTried = false
            for (d in 0 until 7) {
                if (!fits(c, d)) continue
                if (sizes[d] == 0) { if (emptyTried) continue; emptyTried = true }
                out.add(Move(3, -1, 0, d, if (sizes[d] == 0) 45 else 50))
            }
        }
        if (tn > 0) out.add(Move(4, -1, 0, -1, 0))
        out.sortByDescending { it.priority }
        return out
    }

    private fun toFoundation(c: Int, f: Int) {
        if (foundSuit[f] < 0) foundSuit[f] = suit[c]
        foundTop[f] = rank[c]
    }

    /** Plays obviously safe foundation moves without branching; returns how many path entries were added. */
    private fun autoPlay(): Int {
        var added = 0
        loop@ while (true) {
            for (p in 0 until 7) {
                val n = sizes[p]
                if (n == 0) continue
                val c = tab[p][n - 1]
                val f = foundationFor(c)
                if (f >= 0 && safe(c)) {
                    path.add(Hint.Move(g.tableau[p].id, n - 1, g.foundations[f].id))
                    toFoundation(c, f); sizes[p]--; if (down[p] >= sizes[p] && sizes[p] > 0) down[p] = sizes[p] - 1
                    added++; continue@loop
                }
            }
            if (w > 0) {
                val c = talon[w - 1]
                val f = foundationFor(c)
                if (f >= 0 && safe(c)) {
                    path.add(Hint.Move(g.waste.id, 0, g.foundations[f].id))
                    toFoundation(c, f); removeTalon(w - 1); w--
                    added++; continue@loop
                }
            }
            break
        }
        return added
    }

    private fun removeTalon(i: Int) {
        for (k in i until tn - 1) talon[k] = talon[k + 1]
        tn--
    }

    private fun dfs(): Boolean {
        val pathMark = path.size
        val snap = snapshot()
        autoPlay()
        if (won()) return true
        if (++nodes > limit || !seen.add(hash())) { restore(snap, pathMark); return false }
        for (m in moves()) {
            val s2 = snapshot()
            val mark = path.size
            when (m.kind) {
                0 -> { val c = tab[m.from][sizes[m.from] - 1]; path.add(Hint.Move(g.tableau[m.from].id, sizes[m.from] - 1, g.foundations[m.to].id)); toFoundation(c, m.to); sizes[m.from]--; flip(m.from) }
                1 -> { val c = talon[w - 1]; path.add(Hint.Move(g.waste.id, 0, g.foundations[m.to].id)); toFoundation(c, m.to); removeTalon(w - 1); w-- }
                2 -> {
                    val cnt = sizes[m.from] - m.index
                    path.add(Hint.Move(g.tableau[m.from].id, m.index, g.tableau[m.to].id))
                    for (i in 0 until cnt) tab[m.to][sizes[m.to] + i] = tab[m.from][m.index + i]
                    sizes[m.to] += cnt; sizes[m.from] = m.index; flip(m.from)
                }
                3 -> { val c = talon[w - 1]; path.add(Hint.Move(g.waste.id, 0, g.tableau[m.to].id)); tab[m.to][sizes[m.to]++] = c; removeTalon(w - 1); w-- }
                4 -> { path.add(Hint.Stock); w = if (w >= tn) 0 else minOf(w + draw, tn) }
            }
            if (dfs()) return true
            restore(s2, mark)
            if (nodes > limit) break
        }
        restore(snap, pathMark)
        return false
    }

    private fun flip(p: Int) { if (sizes[p] > 0 && down[p] >= sizes[p]) down[p] = sizes[p] - 1 }

    private class Snap(val tab: Array<IntArray>, val sizes: IntArray, val down: IntArray, val ft: IntArray, val fs: IntArray, val talon: IntArray, val tn: Int, val w: Int)

    private fun snapshot() = Snap(Array(7) { tab[it].copyOf(sizes[it]) }, sizes.copyOf(), down.copyOf(), foundTop.copyOf(), foundSuit.copyOf(), talon.copyOf(tn), tn, w)

    private fun restore(s: Snap, mark: Int) {
        for (p in 0 until 7) s.tab[p].copyInto(tab[p])
        s.sizes.copyInto(sizes); s.down.copyInto(down); s.ft.copyInto(foundTop); s.fs.copyInto(foundSuit)
        s.talon.copyInto(talon); tn = s.tn; w = s.w
        while (path.size > mark) path.removeAt(path.size - 1)
    }
}

// =========================================================================================
// Pyramid
// =========================================================================================

private class PyramidSolver(private val g: PyramidGame, private val limit: Int) {
    private val shape = g.shape
    private val board = IntArray(28) { if (g.board[it].isEmpty()) -1 else g.board[it].top }
    private val rank = IntArray(52) { g.card(it).rank }
    /** Waste (bottom to top) followed by the stock in draw order. */
    private val talonCards: IntArray = (g.waste.cards + g.stockPile.cards.reversed()).toIntArray()
    private val failed = HashSet<Long>()
    private var nodes = 0
    private val path = ArrayList<Hint>()

    fun solve(): Solvers.Result? {
        var mask = 0
        for (i in 0 until 28) if (board[i] < 0) mask = mask or (1 shl i)
        val passes = PyramidGame.MAX_RECYCLES - g.recyclesLeft
        return if (dfs(mask, 0L, g.waste.size, passes)) Solvers.Result(path.toList(), nodes) else null
    }

    /** Indices into [talonCards] still in play, in order; derived from the removed mask. */
    private fun talonList(tRemoved: Long): IntArray = (0 until talonCards.size).filter { (tRemoved shr it) and 1L == 0L }.toIntArray()

    private fun exposed(mask: Int, i: Int) = (mask shr i) and 1 == 0 && shape.covers[i].all { (mask shr it) and 1 == 1 }

    /** [w] = number of remaining talon cards currently face up on the waste (its top is talon[w-1]). */
    private fun dfs(mask: Int, tRemoved: Long, w: Int, passes: Int): Boolean {
        if (mask == (1 shl 28) - 1) return true
        if (++nodes > limit) return false
        val key = mask.toLong() or (tRemoved shl 28) or (w.toLong() shl 52) or (passes.toLong() shl 58)
        if (!failed.add(key)) return false
        val talon = talonList(tRemoved)
        val wasteTop = if (w > 0) talon[w - 1] else -1
        val wasteCard = if (wasteTop >= 0) talonCards[wasteTop] else -1
        val open = (0 until 28).filter { exposed(mask, it) }
        // Kings come off for free.
        for (i in open) if (rank[board[i]] == 13) {
            path.add(Hint.Tap(g.board[i].id))
            if (dfs(mask or (1 shl i), tRemoved, w, passes)) return true
            path.removeAt(path.size - 1)
            return false
        }
        if (wasteCard >= 0 && rank[wasteCard] == 13) {
            path.add(Hint.Tap(g.waste.id))
            if (dfs(mask, tRemoved or (1L shl wasteTop), w - 1, passes)) return true
            path.removeAt(path.size - 1)
            return false
        }
        for (a in open.indices) for (b in a + 1 until open.size) {
            val i = open[a]; val j = open[b]
            if (rank[board[i]] + rank[board[j]] != 13) continue
            path.add(Hint.Move(g.board[i].id, 0, g.board[j].id))
            if (dfs(mask or (1 shl i) or (1 shl j), tRemoved, w, passes)) return true
            path.removeAt(path.size - 1)
        }
        if (wasteCard >= 0) for (i in open) {
            if (rank[board[i]] + rank[wasteCard] != 13) continue
            path.add(Hint.Move(g.waste.id, 0, g.board[i].id))
            if (dfs(mask or (1 shl i), tRemoved or (1L shl wasteTop), w - 1, passes)) return true
            path.removeAt(path.size - 1)
        }
        if (w < talon.size) {
            path.add(Hint.Stock)
            if (dfs(mask, tRemoved, w + 1, passes)) return true
            path.removeAt(path.size - 1)
        } else if (talon.isNotEmpty() && passes < PyramidGame.MAX_RECYCLES) {
            path.add(Hint.Stock)
            if (dfs(mask, tRemoved, 0, passes + 1)) return true
            path.removeAt(path.size - 1)
        }
        return false
    }
}

// =========================================================================================
// TriPeaks
// =========================================================================================

private class TriPeaksSolver(private val g: TriPeaksGame, private val limit: Int) {
    private val shape = g.shape
    private val board = IntArray(28) { if (g.board[it].isEmpty()) -1 else g.board[it].top }
    private val rank = IntArray(52) { g.card(it).rank }
    private val stock: IntArray = g.stockPile.cards.reversed().toIntArray()
    private val failed = HashSet<Long>()
    private var nodes = 0
    private val path = ArrayList<Hint>()

    fun solve(): Solvers.Result? {
        var mask = 0
        for (i in 0 until 28) if (board[i] < 0) mask = mask or (1 shl i)
        return if (dfs(mask, 0, g.waste.top)) Solvers.Result(path.toList(), nodes) else null
    }

    private fun exposed(mask: Int, i: Int) = (mask shr i) and 1 == 0 && shape.covers[i].all { (mask shr it) and 1 == 1 }

    private fun dfs(mask: Int, drawn: Int, waste: Int): Boolean {
        if (mask == (1 shl 28) - 1) return true
        if (++nodes > limit) return false
        val key = mask.toLong() or (drawn.toLong() shl 28) or (waste.toLong() shl 34)
        if (!failed.add(key)) return false
        val wr = rank[waste]
        val cands = (0 until 28).filter { exposed(mask, it) && (kotlin.math.abs(rank[board[it]] - wr).let { d -> d == 1 || d == 12 }) }
            // prefer cards that uncover something, then lower rows
            .sortedByDescending { i -> (0 until 28).count { j -> shape.covers[j].contains(i) } * 10 + shape.rows[i] }
        for (i in cands) {
            path.add(Hint.Tap(g.board[i].id))
            if (dfs(mask or (1 shl i), drawn, board[i])) return true
            path.removeAt(path.size - 1)
        }
        if (drawn < stock.size) {
            path.add(Hint.Stock)
            if (dfs(mask, drawn + 1, stock[drawn])) return true
            path.removeAt(path.size - 1)
        }
        return false
    }
}
