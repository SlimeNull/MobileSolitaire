package com.slimenull.solitaire

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.slimenull.solitaire.game.CardGame
import com.slimenull.solitaire.game.FreeCellGame
import com.slimenull.solitaire.game.KlondikeGame
import com.slimenull.solitaire.game.SPADES
import com.slimenull.solitaire.game.SpiderGame
import com.slimenull.solitaire.game.Solvers
import com.slimenull.solitaire.game.Hint
import com.slimenull.solitaire.game.MoveResult
import com.slimenull.solitaire.game.PileKind
import com.slimenull.solitaire.game.PyramidGame
import com.slimenull.solitaire.game.TriPeaksGame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

@SuppressLint("ViewConstructor")
class GameView(context: Context, private val sound: SoundManager) : View(context) {

    interface Listener {
        fun onMenuPressed()
        fun onHomePressed()
        fun onFirstMove()
        fun onGameChanged()
        fun onGameWon()
        fun onNoMoves()
        fun onDealAnimationFinished()
        fun elapsedMs(): Long
    }

    var listener: Listener? = null
    var game: CardGame? = null
        private set
    var title = ""
    var subtitle = ""
    var vibrate = true
    var showHud = true
        set(v) { field = v; invalidate() }
    var themeIndex = 0
        set(v) { field = v; bgPaint.shader = null; invalidate() }
    var backIndex = 0
        set(v) { field = v; if (cw > 0) renderer.resize(cw.toInt(), ch.toInt(), v); invalidate() }

    private val renderer = CardRenderer()
    private var sprites: Array<Sprite> = emptyArray()
    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // ---- layout ----
    private val safe = Rect()
    private var layout: Layout? = null
    private var cw = 0f
    private var ch = 0f
    private val area = RectF()
    private var barHeight = 0f
    private var cardPile = IntArray(0)
    private var cardIndex = IntArray(0)

    private class Button(val label: String, val icon: Int) {
        val rect = RectF()
        var enabled = true
        var visible = true
    }
    private val btnHome = Button(context.getString(R.string.home), ICON_BACK)
    private val btnMenu = Button(context.getString(R.string.menu), ICON_MENU)
    private val btnHint = Button(context.getString(R.string.hint), ICON_HINT)
    private val btnUndo = Button(context.getString(R.string.undo), ICON_UNDO)
    private val btnAuto = Button(context.getString(R.string.auto_complete), 0)
    private val buttons = listOf(btnHome, btnMenu, btnHint, btnUndo, btnAuto)
    private var pressedButton: Button? = null

    // ---- paints ----
    private val bgPaint = Paint()
    private val feltPaint = Paint()
    private val cardPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = withAlpha(Palette.GOLD, 80) }
    private val slotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 0, 0, 0) }
    private val vignettePaint = Paint()

    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val selFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 222, 140) }
    private val selStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Palette.GOLD_LIGHT }
    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val boldText = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val plainText = Typeface.create("sans-serif", Typeface.NORMAL)
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barShadePaint = Paint()
    private var barShadeBottom = -1f

    // ---- interaction state ----
    private var downX = 0f
    private var downY = 0f
    private var downCard = -1
    private var dragPile = -1
    private var dragIndex = -1
    private var dragging = false
    private var grabDX = 0f
    private var grabDY = 0f
    private val dragOffsets = ArrayList<Float>()
    private var selPile = -1
    private var selIndex = -1
    private var selTime = 0L
    private var lockedUntil = 0L
    private var autoRunning = false
    private var hintIndex = 0
    private var hint: HintShow? = null
    private var toast: Pair<String, Long>? = null
    private val particles = ArrayList<Particle>()
    private val floaters = ArrayList<Floater>()
    private val pendingSounds = ArrayList<Triple<Long, Sfx, Float>>()
    private var win: WinAnimation? = null
    private var stuckReported = false

    private class Sprite(val id: Int) {
        var x = 0f; var y = 0f
        var fromX = 0f; var fromY = 0f; var toX = 0f; var toY = 0f
        var start = 0L; var dur = 0L
        var z = 0; var prevZ = 0
        /** Height of the uncovered top strip when another card overlaps this one, 0 if fully visible. */
        var strip = 0f
        /** Corner index scale (1 = normal); eased between values so the size never jumps. */
        var idxFrom = 1f; var idxTo = 1f; var idxStart = 0L

        fun indexScale(now: Long): Float {
            if (idxFrom == idxTo || now <= idxStart) return if (now <= idxStart) idxFrom else idxTo
            val p = (now - idxStart) / INDEX_MS
            if (p >= 1f) { idxFrom = idxTo; return idxTo }
            return idxFrom + (idxTo - idxFrom) * easeOutCubic(p)
        }
        var targetUp = false; var faceFrom = false
        var flipStart = 0L; var flipping = false
        var shakeStart = 0L
        var dragging = false
        var hidden = false
        /** True while the card is changing piles (or returning from a drag): only those fly above the table. */
        var travel = false

        fun update(now: Long) {
            if (dragging) return
            when {
                now <= start -> { x = fromX; y = fromY }
                now >= start + dur -> { x = toX; y = toY }
                else -> {
                    val p = easeOutCubic((now - start).toFloat() / dur)
                    x = fromX + (toX - fromX) * p
                    y = fromY + (toY - fromY) * p
                }
            }
        }
        fun moving(now: Long) = dragging || (now > start && now < start + dur)
        fun pin() { fromX = x; fromY = y; toX = x; toY = y; start = 0; dur = 0 }
    }

    private class HintShow(val hint: Hint, val start: Long, val ids: List<Int>, val toPile: Int)
    private class Particle(val x: Float, val y: Float, val vx: Float, val vy: Float, val born: Long, val life: Long, val color: Int, val size: Float)
    private class Floater(val text: String, val x: Float, val y: Float, val born: Long)

    // =====================================================================================
    // Game lifecycle
    // =====================================================================================

    fun startGame(g: CardGame, animateDeal: Boolean) {
        game = g
        hintList = null
        hintToken++
        solving = false
        win = null
        hint = null
        hintIndex = 0
        selPile = -1
        autoRunning = false
        particles.clear()
        floaters.clear()
        pendingSounds.clear()
        stuckReported = false
        dragging = false
        lockedUntil = 0
        sprites = Array(g.cardCount) { Sprite(it) }
        cardPile = IntArray(g.cardCount) { -1 }
        cardIndex = IntArray(g.cardCount)
        computeLayout()
        if (cw <= 0f || !animateDeal) {
            relayout(instant = true)
            listener?.onDealAnimationFinished()
            return
        }
        // Everything starts face down in a pile at the stock (or centre) and is dealt out in pile order.
        val stock = g.piles.firstOrNull { it.kind == PileKind.STOCK }
        val origin = stock?.let { layout!!.geoms[it.id] }
        val sx = origin?.x ?: (area.centerX() - cw / 2)
        val sy = origin?.y ?: (area.bottom - ch)
        sprites.forEach {
            it.x = sx; it.y = sy; it.pin(); it.targetUp = false; it.faceFrom = false; it.flipping = false
            it.z = it.id; it.prevZ = it.id
        }
        val now = SystemClock.uptimeMillis()
        val order = HashMap<Int, Int>()
        var n = 0
        // Deal row by row across the tableau-like piles so it looks like a real deal.
        val dealt = g.piles.filter { it.kind != PileKind.STOCK }
        val maxRows = dealt.maxOf { it.size }
        for (row in 0 until maxRows) for (p in dealt) if (row < p.size) order[p.cards[row]] = n++
        val step = if (n > 60) 26L else 36L
        val lead = 600L
        val lastDeal = lead + (n - 1) * step
        relayout(
            delayOf = { id -> order[id]?.let { lead + it * step } ?: 0L },
            durOf = { _, _ -> 300L },
            flipDelayOf = { id -> order[id]?.let { lead + it * step + 150 } ?: 0L },
        )
        sound.play(Sfx.SHUFFLE)
        for (i in 0 until n) if (i % 2 == 0) pendingSounds.add(Triple(now + lead + i * step, Sfx.DEAL, 0.6f))
        lockedUntil = now + lastDeal + 450
        postDelayed({ if (game === g) listener?.onDealAnimationFinished() }, lockedUntil - now)
        invalidate()
    }

    /**
     * Display cutouts (punch-hole cameras). Rather than reserving the whole system inset strip, content is only
     * pushed in where it would actually overlap a cutout's bounding box.
     */
    fun setCutouts(rects: List<Rect>, safeTop: Int, safeBottom: Int) {
        cutouts.clear()
        cutouts.addAll(rects.filter { !it.isEmpty })
        safe.set(0, safeTop, 0, safeBottom)
        computeLayout()
        if (game != null) relayout(instant = true)
    }

    private val cutouts = ArrayList<Rect>()

    /** Distance from the left edge that must stay clear between [top] and [bottom]. */
    private fun leftClear(top: Float, bottom: Float): Float =
        cutouts.filter { it.right < width / 2 && it.top < bottom && it.bottom > top }.maxOfOrNull { it.right + 4 * dp } ?: 0f

    private fun rightClear(top: Float, bottom: Float): Float =
        cutouts.filter { it.left > width / 2 && it.top < bottom && it.bottom > top }.maxOfOrNull { width - it.left + 4 * dp } ?: 0f

    val isBusy get() = SystemClock.uptimeMillis() < lockedUntil || autoRunning

    // =====================================================================================
    // Layout
    // =====================================================================================

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bgPaint.shader = null
        computeLayout()
        if (game != null) relayout(instant = true)
    }

    private fun computeLayout() {
        if (width == 0 || height == 0) return
        val margin = 6 * dp
        barHeight = 40 * dp
        val top = safe.top + 2 * dp
        val bs = 32 * dp
        val bcy = top + barHeight / 2 - 1 * dp
        val l = margin + leftClear(top, top + barHeight)
        val r = width - margin - rightClear(top, top + barHeight)
        btnHome.rect.set(l + 4 * dp, bcy - bs / 2, l + 4 * dp + bs, bcy + bs / 2)
        btnMenu.rect.set(r - bs - 4 * dp, bcy - bs / 2, r - 4 * dp, bcy + bs / 2)
        btnUndo.rect.set(btnMenu.rect.left - bs - 10 * dp, bcy - bs / 2, btnMenu.rect.left - 10 * dp, bcy + bs / 2)
        btnHint.rect.set(btnUndo.rect.left - bs - 10 * dp, bcy - bs / 2, btnUndo.rect.left - 10 * dp, bcy + bs / 2)
        area.set(margin, top + barHeight + 1 * dp, width - margin, height - safe.bottom - margin)
        val g = game
        if (g != null) {
            // Lay out on the full width; only if a pile would sit under a cutout, shrink that side and retry.
            var lay = Layouts.compute(g, area)
            repeat(3) {
                var needL = 0f; var needR = 0f
                for (geo in lay.geoms) {
                    val bottom = if (geo.fan == Fan.DOWN) geo.limitBottom else geo.y + lay.ch
                    needL = max(needL, leftClear(geo.y, bottom) - geo.x)
                    needR = max(needR, geo.x + lay.cw - (width - rightClear(geo.y, bottom)))
                }
                if (needL <= 0f && needR <= 0f) return@repeat
                area.left += max(0f, needL) * 2
                area.right -= max(0f, needR) * 2
                lay = Layouts.compute(g, area)
            }
            layout = lay
            cw = lay.cw; ch = lay.ch
            renderer.resize(cw.toInt(), ch.toInt(), backIndex)
            slotPaint.strokeWidth = max(1.5f, cw * 0.012f)
        }
        val aw = 170 * dp; val ah = 42 * dp
        btnAuto.rect.set(area.centerX() - aw / 2, area.bottom - ah - 8 * dp, area.centerX() + aw / 2, area.bottom - 8 * dp)
        invalidate()
    }

    /** Target position of every card according to the game state and layout. */
    private fun relayout(
        delayOf: (Int) -> Long = { 0L },
        durOf: ((Int, Float) -> Long)? = null,
        flipDelayOf: (Int) -> Long = { 0L },
        instant: Boolean = false,
    ) {
        val g = game ?: return
        val lay = layout ?: return
        val now = SystemClock.uptimeMillis()
        val n = g.cardCount
        val tx = FloatArray(n); val ty = FloatArray(n); val tz = IntArray(n); val tstrip = FloatArray(n)
        val oldPile = cardPile.copyOf()
        for (p in g.piles) {
            val geo = lay.geoms[p.id]
            var d = 0f; var u = 0f
            if (geo.fan == Fan.DOWN) {
                var downGaps = 0; var upGaps = 0
                for (j in 0 until p.size - 1) if (g.faceUp[p.cards[j]]) upGaps++ else downGaps++
                d = ch * 0.11f; u = ch * 0.26f
                val avail = geo.limitBottom - geo.y - ch
                if (downGaps * d + upGaps * u > avail) {
                    d = ch * 0.065f
                    if (downGaps * d + upGaps * u > avail && upGaps > 0) u = max(ch * 0.1f, (avail - downGaps * d) / upGaps)
                    if (downGaps * d + upGaps * u > avail && downGaps > 0) d = max(ch * 0.03f, (avail - upGaps * u) / downGaps)
                }
            }
            var y = geo.y
            p.cards.forEachIndexed { j, id ->
                cardPile[id] = p.id; cardIndex[id] = j
                tz[id] = p.id * 200 + j
                when (geo.fan) {
                    Fan.STACK -> { tx[id] = geo.x; ty[id] = geo.y }
                    Fan.DOWN -> {
                        tx[id] = geo.x; ty[id] = y
                        if (j < p.lastIndex && g.faceUp[id]) tstrip[id] = u
                        y += if (g.faceUp[id]) u else d
                    }
                    Fan.WASTE -> {
                        val k = max(0, j - (p.size - geo.visible))
                        tx[id] = geo.x + k * geo.dx; ty[id] = geo.y + k * geo.dy
                        if (j < p.lastIndex && j >= p.size - geo.visible && geo.dy > 0) tstrip[id] = geo.dy
                    }
                    Fan.ROW -> { val k = j / geo.group; tx[id] = geo.x + k * geo.dx; ty[id] = geo.y + k * geo.dy }
                }
            }
        }
        for (s in sprites) {
            val id = s.id
            val up = g.faceUp[id]
            s.strip = tstrip[id]
            if (instant) {
                s.x = tx[id]; s.y = ty[id]; s.pin(); s.z = tz[id]; s.prevZ = tz[id]
                s.idxFrom = indexScaleFor(tstrip[id]); s.idxTo = s.idxFrom
                s.targetUp = up; s.faceFrom = up; s.flipping = false; s.dragging = false; s.travel = false
                continue
            }
            if (s.toX != tx[id] || s.toY != ty[id] || s.dragging) {
                s.update(now)
                val wasDragging = s.dragging
                s.dragging = false
                s.prevZ = if (wasDragging) 300000 else effectiveZ(s, now)
                s.travel = wasDragging || oldPile[id] != cardPile[id]
                s.fromX = s.x; s.fromY = s.y; s.toX = tx[id]; s.toY = ty[id]
                s.start = now + delayOf(id)
                val dist = hypot(s.toX - s.fromX, s.toY - s.fromY)
                s.dur = durOf?.invoke(id, dist) ?: defaultDuration(dist)
            }
            s.z = tz[id]
            val scale = indexScaleFor(tstrip[id])
            if (scale != s.idxTo) {
                s.idxFrom = s.indexScale(now)
                s.idxTo = scale
                s.idxStart = max(now, s.start)
            }
            if (up != s.targetUp) {
                s.faceFrom = displayedFace(s, now)
                s.targetUp = up
                s.flipStart = now + flipDelayOf(id)
                s.flipping = true
            }
        }
        invalidate()
    }

    private fun defaultDuration(dist: Float): Long {
        if (dist < 1f) return 0
        return (140 + 170 * min(1f, dist / (cw * 6))).toLong()
    }

    private fun effectiveZ(s: Sprite, now: Long): Int = when {
        s.dragging -> 300000 + s.z
        now < s.start -> s.prevZ
        now < s.start + s.dur && s.travel -> 100000 + s.z
        else -> s.z
    }

    private fun displayedFace(s: Sprite, now: Long): Boolean {
        if (!s.flipping) return s.targetUp
        if (now < s.flipStart) return s.faceFrom
        val p = (now - s.flipStart).toFloat() / FLIP_MS
        return if (p < 0.5f) s.faceFrom else s.targetUp
    }

    // =====================================================================================
    // Actions
    // =====================================================================================

    private fun noteFirst(g: CardGame) { if (!g.counted) listener?.onFirstMove() }

    private fun doMove(from: Int, index: Int, to: Int, fromDrag: Boolean): Boolean {
        val g = game ?: return false
        if (!g.canMove(from, index, to)) return false
        noteFirst(g)
        val before = g.score
        val r = g.move(from, index, to) ?: return false
        playMoveSound(g, r)
        animateResult(r, if (fromDrag) 150L else 240L)
        scoreFloater(g, before, to)
        afterChange()
        return true
    }

    private fun doTap(pile: Int) {
        val g = game ?: return
        noteFirst(g)
        val before = g.score
        val dest = g.piles.firstOrNull { it.kind == PileKind.WASTE || it.kind == PileKind.DISCARD }
        val r = g.tap(pile, g.piles[pile].lastIndex) ?: return
        playMoveSound(g, r)
        animateResult(r, 260L)
        val target = if (g is PyramidGame) g.discard.id else dest?.id ?: pile
        scoreFloater(g, before, target)
        afterChange()
    }

    private fun playMoveSound(g: CardGame, r: MoveResult) {
        if (g is TriPeaksGame && r.streak > 0) sound.play(Sfx.PLACE, 1f, min(2f, 0.9f + r.streak * 0.07f))
        else if (g is PyramidGame) { sound.play(Sfx.PLACE); sound.play(Sfx.CHIME, 0.6f) }
        else sound.play(Sfx.PLACE)
    }

    private fun scoreFloater(g: CardGame, before: Int, pileId: Int) {
        if (g !is TriPeaksGame && g !is PyramidGame) return
        val delta = g.score - before
        if (delta <= 0) return
        val geo = layout?.geoms?.get(pileId) ?: return
        floaters.add(Floater("+$delta", geo.x + cw / 2, geo.y, SystemClock.uptimeMillis() + 200))
    }

    fun doStock() {
        val g = game ?: return
        if (isBusy || win != null) return
        if (g.stockBlocked()) {
            showToast(context.getString(R.string.cant_deal_empty))
            sound.play(Sfx.INVALID); haptic(false)
            return
        }
        if (!g.canStock()) {
            if (g is PyramidGame && g.stockPile.isEmpty()) showToast(context.getString(R.string.no_recycles))
            sound.play(Sfx.INVALID); haptic(false)
            return
        }
        noteFirst(g)
        clearSelection()
        val r = g.stock() ?: return
        val drawn = r.phases.firstOrNull()?.ids?.size ?: 0
        if (r.recycled) sound.play(Sfx.UNDO) else if (drawn <= 1) sound.play(Sfx.FLIP)
        animateResult(r, 260L, stock = true)
        afterChange()
    }

    fun undo() {
        val g = game ?: return
        if (isBusy || win != null) return
        if (!g.canUndo) {
            showToast(context.getString(R.string.nothing_to_undo))
            return
        }
        clearSelection()
        g.undo()
        sound.play(Sfx.UNDO)
        hint = null
        stuckReported = false
        val delays = departureSchedule(g)
        relayout(delayOf = { delays[it] ?: 0L }, flipDelayOf = { delays[it] ?: 0L })
        val last = delays.values.maxOrNull() ?: 0L
        if (last > 0) lockedUntil = SystemClock.uptimeMillis() + last + 300
        afterChange()
    }

    /**
     * Staggered start times for cards changing piles (used by undo), so stacks come apart and go back together
     * in a physically sensible order: cards leave a pile top card first and land on a pile bottom card first.
     * Cards that move as a block (same source, same destination, same relative order) travel together.
     */
    private fun departureSchedule(g: CardGame): Map<Int, Long> {
        val n = g.cardCount
        val newPile = IntArray(n); val newIdx = IntArray(n)
        for (p in g.piles) p.cards.forEachIndexed { j, id -> newPile[id] = p.id; newIdx[id] = j }
        val movers = (0 until n).filter { cardPile[it] >= 0 && cardPile[it] != newPile[it] }
        if (movers.size < 2) return emptyMap()
        val edges = ArrayList<Pair<Int, Int>>()
        for (a in movers) for (b in movers) {
            if (a == b) continue
            val sameSrc = cardPile[a] == cardPile[b]
            val sameDst = newPile[a] == newPile[b]
            if (sameSrc && sameDst && (cardIndex[a] < cardIndex[b]) == (newIdx[a] < newIdx[b])) continue
            if ((sameSrc && cardIndex[a] > cardIndex[b]) || (sameDst && newIdx[a] < newIdx[b])) edges.add(a to b)
        }
        val slot = HashMap<Int, Int>()
        movers.forEach { slot[it] = 0 }
        for (round in 0 until movers.size) {
            var changed = false
            for ((a, b) in edges) {
                val v = slot.getValue(a) + 1
                if (v > slot.getValue(b)) { slot[b] = v; changed = true }
            }
            if (!changed) break
        }
        val step = if (slot.values.max() > 8) 40L else 55L
        return slot.mapValues { it.value * step }
    }

    // ---- hints ----
    /** Hints for the current position; cleared whenever the position changes. */
    private var hintList: List<Hint>? = null
    private var hintToken = 0
    private var solving = false

    private fun solverBudget(g: CardGame) = when (g) {
        is SpiderGame -> if (g.variant == 4) 300 else 120_000
        is KlondikeGame -> 150_000
        is PyramidGame, is TriPeaksGame -> 300_000
        else -> 0
    }

    /**
     * First press on a position asks the solver (in the background) for a winning line from here and shows its
     * next move; if no line exists the player is told to undo. Further presses cycle through other suggestions.
     */
    fun showHint() {
        val g = game ?: return
        if (isBusy || win != null || solving) return
        clearSelection()
        if (hintList != null) { presentHint(g); return }
        val budget = solverBudget(g)
        if (budget == 0) { hintList = heuristicHints(g, null); presentHint(g); return }
        solving = true
        val token = ++hintToken
        val snapshot = g.serialize()
        val moves = g.moves
        postDelayed({ if (solving && hintToken == token) showToast(context.getString(R.string.thinking)) }, 300)
        Thread {
            val copy = CardGame.deserialize(snapshot)
            val result = copy?.let { Solvers.solve(it, budget) }
            post {
                solving = false
                if (hintToken != token || game !== g || g.moves != moves) return@post
                if (toast?.first == context.getString(R.string.thinking)) toast = null
                val first = result?.actions?.firstOrNull()
                if (result == null) showToast(context.getString(R.string.no_win_line))
                hintList = heuristicHints(g, first)
                presentHint(g)
            }
        }.start()
    }

    /** Solver move first, then the planner/heuristic hints, then any legal move at all. */
    private fun heuristicHints(g: CardGame, solverMove: Hint?): List<Hint> {
        fun norm(h: Hint): Hint = if (h is Hint.Move && g.piles[h.from].kind != PileKind.TABLEAU) Hint.Move(h.from, g.piles[h.from].lastIndex, h.to) else h
        var list = (listOfNotNull(solverMove?.let(::norm), g.smartHint()) + g.hints().filter { it !is Hint.Stock || g.canStock() || g.stockBlocked() })
            .map { if (it is Hint.Move) Hint.Move(it.from, it.index, it.to) else it }.distinct()
        if (list.isEmpty()) list = g.legalMoves()
        return list
    }

    private fun presentHint(g: CardGame) {
        val hints = hintList.orEmpty()
        if (hints.isEmpty()) {
            sound.play(Sfx.INVALID)
            listener?.onNoMoves()
            return
        }
        val h = hints[hintIndex % hints.size]
        hintIndex++
        sound.play(Sfx.HINT)
        val now = SystemClock.uptimeMillis()
        hint = when (h) {
            is Hint.Move -> HintShow(h, now, g.piles[h.from].cards.subList(h.index, g.piles[h.from].size).toList(), h.to)
            is Hint.Tap -> {
                val p = g.piles[h.pile]
                val to = g.piles.firstOrNull { it.kind == (if (g is TriPeaksGame) PileKind.WASTE else PileKind.DISCARD) }?.id ?: -1
                HintShow(h, now, listOf(p.top), to)
            }
            Hint.Stock -> {
                if (g.stockBlocked()) showToast(context.getString(R.string.cant_deal_empty))
                HintShow(h, now, emptyList(), -1)
            }
        }
        invalidate()
    }

    /** Plays the automatic finishing moves one after another. */
    private fun runAutoComplete() {
        val g = game ?: return
        if (autoRunning) return
        autoRunning = true
        clearSelection()
        fun step() {
            if (game !== g) return
            val m = g.autoCompleteMove()
            if (m == null || g.isWon) {
                autoRunning = false
                afterChange()
                return
            }
            val r = g.move(m.from, m.index, m.to)
            if (r == null) { autoRunning = false; return }
            sound.play(Sfx.PLACE, 0.8f)
            animateResult(r, 200L)
            listener?.onGameChanged()
            postDelayed({ step() }, 95)
        }
        noteFirst(g)
        step()
    }

    /**
     * Choreographs a move: each phase follows the previous one, cards inside a phase are staggered,
     * cards that turn over flip either in flight (if they move) or after everything lands.
     */
    /**
     * Choreographs a move. When follow-up phases take cards away again (a completed Spider run, FreeCell
     * auto-play), the move is shown in two stages: first everything lands as if the follow-ups had not
     * happened yet, then the follow-ups play from there — so the player always sees their own move.
     */
    private fun animateResult(r: MoveResult, firstDur: Long, stock: Boolean = false) {
        val g = game ?: return
        val followUps = r.phases.drop(1).filter { it.origin >= 0 }
        if (followUps.isEmpty()) {
            val total = runPhases(r, 0, firstDur, stock, SystemClock.uptimeMillis())
            if (r.phases.size > 1 || r.phases.any { it.ids.size > 3 && it.stagger > 0 }) lockedUntil = SystemClock.uptimeMillis() + total + 80
            return
        }
        val now = SystemClock.uptimeMillis()
        // Stage 1: temporarily put follow-up cards back where they were before being collected.
        val restore = ArrayList<() -> Unit>()
        for (ph in followUps.asReversed()) {
            val holder = g.piles.first { p -> p.cards.containsAll(ph.ids) }
            val removed = ph.ids.toSet()
            holder.cards.removeAll(removed)
            g.piles[ph.origin].cards.addAll(ph.originCards)
            restore.add {
                g.piles[ph.origin].cards.removeAll(ph.originCards.toSet())
                holder.cards.addAll(ph.ids)
            }
        }
        val first = r.phases[0]
        val inFirst = first.ids.toSet()
        // Cards revealed by the follow-ups stay face down until they are actually uncovered.
        val hidden = r.flipped.filter { it !in inFirst && g.faceUp[it] }
        hidden.forEach { g.faceUp[it] = false }
        val delay = HashMap<Int, Long>()
        first.ids.forEachIndexed { i, id -> delay[id] = i * first.stagger }
        relayout(
            delayOf = { delay[it] ?: 0L },
            durOf = { id, dist -> if (delay.containsKey(id)) firstDur else defaultDuration(dist) },
            flipDelayOf = { id -> delay[id]?.let { it + 50 } ?: 0L },
        )
        hidden.forEach { g.faceUp[it] = true }
        restore.asReversed().forEach { it() }
        if (stock && first.stagger > 0 && first.ids.size in 2..20) for (i in first.ids.indices) pendingSounds.add(Triple(now + i * first.stagger, Sfx.DEAL, 0.7f))
        val stage1 = (first.ids.size - 1) * first.stagger + firstDur
        // Stage 2: the follow-ups, starting once the player's cards have landed.
        val stage2 = estimatePhases(r, 1)
        lockedUntil = now + stage1 + stage2 + 80
        postDelayed({ if (game === g) runPhases(r, 1, 380L, false, SystemClock.uptimeMillis()) }, stage1 + 40)
    }

    private fun estimatePhases(r: MoveResult, from: Int): Long {
        var t = 0L
        for (k in from until r.phases.size) t += (r.phases[k].ids.size - 1) * r.phases[k].stagger + 380L
        return t + 120
    }

    /** Animates phases [from]..end one after another; returns the total duration. */
    private fun runPhases(r: MoveResult, from: Int, firstDur: Long, stock: Boolean, now: Long): Long {
        val delay = HashMap<Int, Long>()
        val dur = HashMap<Int, Long>()
        var t = 0L
        for (k in from until r.phases.size) {
            val ph = r.phases[k]
            val base = if (k == from) firstDur else 380L
            ph.ids.forEachIndexed { i, id -> delay[id] = t + i * ph.stagger; dur[id] = base }
            val end = t + (ph.ids.size - 1) * ph.stagger + base
            if (ph.celebrate >= 0) {
                pendingSounds.add(Triple(now + t, Sfx.RUN, 1f))
                val geo = layout!!.geoms[ph.celebrate]
                postDelayed({ burst(geo.x + cw / 2, geo.y + ch / 2) }, end)
            }
            if (stock && ph.stagger > 0 && ph.ids.size in 2..20) for (i in ph.ids.indices) pendingSounds.add(Triple(now + t + i * ph.stagger, Sfx.DEAL, 0.7f))
            t = end
        }
        val landed = if (r.phases.size - from > 1) t else firstDur * 2 / 3
        relayout(
            delayOf = { delay[it] ?: 0L },
            durOf = { id, dist -> dur[id] ?: defaultDuration(dist) },
            flipDelayOf = { id -> delay[id]?.let { it + 50 } ?: landed },
        )
        if (r.flipped.any { !delay.containsKey(it) && g().faceUp[it] }) pendingSounds.add(Triple(now + landed, Sfx.FLIP, 1f))
        invalidate()
        return t
    }

    private fun g() = game!!

    private fun afterChange() {
        val g = game ?: return
        hintIndex = 0
        hint = null
        hintList = null
        hintToken++
        solving = false
        listener?.onGameChanged()
        val wait = max(0L, lockedUntil - SystemClock.uptimeMillis()) + 350
        if (g.isWon) {
            if (lockedUntil != Long.MAX_VALUE) {
                lockedUntil = Long.MAX_VALUE
                postDelayed({ if (game === g) startWinAnimation() }, wait)
            }
        } else if (!stuckReported && !autoRunning && g.isStuck()) {
            stuckReported = true
            postDelayed({ if (game === g && !g.isWon) listener?.onNoMoves() }, wait + 300)
        }
    }

    private fun showToast(text: String) {
        toast = text to SystemClock.uptimeMillis()
        invalidate()
    }

    private fun haptic(ok: Boolean) {
        if (!vibrate) return
        val c = if (ok) HapticFeedbackConstants.CLOCK_TICK
        else if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        performHapticFeedback(c)
    }

    private fun shake(ids: List<Int>) {
        val now = SystemClock.uptimeMillis()
        ids.forEach { sprites[it].shakeStart = now }
        sound.play(Sfx.INVALID)
        haptic(false)
        invalidate()
    }

    private fun burst(cx: Float, cy: Float) {
        val now = SystemClock.uptimeMillis()
        val colors = intArrayOf(0xFFFFD54F.toInt(), 0xFFFFFFFF.toInt(), 0xFF81D4FA.toInt(), 0xFFFFAB91.toInt())
        repeat(26) {
            val a = Random.nextDouble(0.0, 2 * PI)
            val sp = cw * Random.nextFloat() * 2.2f + cw * 0.6f
            particles.add(Particle(cx, cy, (cos(a) * sp).toFloat(), (sin(a) * sp).toFloat(), now, 550L + Random.nextLong(350), colors[it % colors.size], cw * (0.04f + Random.nextFloat() * 0.05f)))
        }
        invalidate()
    }

    private fun clearSelection() {
        if (selPile >= 0) { selPile = -1; invalidate() }
    }

    // =====================================================================================
    // Win animation: cards spring off the table and bounce across the screen, leaving trails.
    // =====================================================================================

    private inner class WinAnimation {
        val scale = 0.5f
        val trail: Bitmap = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val trailCanvas = Canvas(trail)
        val queue = ArrayDeque<Int>()
        val active = ArrayList<FloatArray>() // id, x, y, vx, vy
        var lastFrame = SystemClock.uptimeMillis()
        var nextLaunch = lastFrame + 200
        val start = lastFrame
        var reported = false
        val dst = RectF()
        val interval = if (sprites.size > 60) 100L else 150L

        init {
            sprites.sortedByDescending { it.z }.forEach { queue.addLast(it.id) }
        }

        fun done() = queue.isEmpty() && active.isEmpty()

        fun step(now: Long) {
            val dt = min(0.05f, (now - lastFrame) / 1000f)
            lastFrame = now
            while (now >= nextLaunch && queue.isNotEmpty()) {
                val id = queue.removeFirst()
                val s = sprites[id]
                s.hidden = true
                var vx = (Random.nextFloat() * 1.4f + 0.9f) * cw * 3.4f
                if (Random.nextBoolean() && s.x > width * 0.3f) vx = -vx
                if (s.x < width * 0.2f) vx = abs(vx)
                val vy = -(Random.nextFloat() * 0.8f + 0.5f) * ch * 6f
                active.add(floatArrayOf(id.toFloat(), s.x, s.y, vx, vy))
                nextLaunch += interval
                if (queue.size % 4 == 0) sound.play(Sfx.DEAL, 0.5f, 1.2f)
            }
            val floor = height - ch - safe.bottom
            val gravity = ch * 16f
            val iter = active.iterator()
            while (iter.hasNext()) {
                val c = iter.next()
                for (k in 0 until 3) {
                    val h = dt / 3
                    c[4] += gravity * h
                    c[1] += c[3] * h
                    c[2] += c[4] * h
                    if (c[2] > floor) { c[2] = floor; c[4] = -c[4] * 0.8f }
                    val bmp = renderer.face(game!!.card(c[0].toInt()))
                    dst.set(c[1] * scale, c[2] * scale, (c[1] + cw) * scale, (c[2] + ch) * scale)
                    trailCanvas.drawBitmap(bmp, null, dst, cardPaint)
                }
                if (c[1] < -cw * 1.2f || c[1] > width + cw * 0.2f) iter.remove()
            }
            if (!reported && (now - start > 3800 || done())) {
                reported = true
                listener?.onGameWon()
            }
        }
    }

    private fun startWinAnimation() {
        lockedUntil = 0
        clearSelection()
        sound.play(Sfx.WIN)
        if (width == 0) { listener?.onGameWon(); return }
        sprites.forEach { it.targetUp = true; it.flipping = false }
        win = WinAnimation()
        invalidate()
    }

    fun finishWinAnimation() {
        val w = win ?: return
        if (!w.reported) { w.reported = true; listener?.onGameWon() }
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        drawBackground(canvas)
        val g = game
        var animating = false
        if (g != null && cw > 0) {
            val it = pendingSounds.iterator()
            while (it.hasNext()) { val (t, s, v) = it.next(); if (now >= t) { sound.play(s, v); it.remove() } }
            if (pendingSounds.isNotEmpty()) animating = true

            drawSlots(canvas, g)
            sprites.forEach { s -> s.update(now) }
            val order = sprites.sortedBy { effectiveZ(it, now) }
            for (s in order) {
                if (s.hidden) continue
                if (drawCard(canvas, s, now)) animating = true
            }
            drawSelection(canvas, g)
            if (drawHint(canvas, g, now)) animating = true
            if (drawParticles(canvas, now)) animating = true
            if (drawFloaters(canvas, now)) animating = true
            win?.let {
                it.step(now)
                canvas.drawBitmap(it.trail, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), cardPaint)
                if (!it.done()) animating = true
            }
            drawTopBar(canvas, g)
            btnAuto.visible = win == null && !autoRunning && !isBusy && g.canAutoComplete()
            if (btnAuto.visible) drawPill(canvas, btnAuto)
            if (drawToast(canvas, now)) animating = true
            if (isBusy && lockedUntil != Long.MAX_VALUE) animating = true
        }
        if (animating) postInvalidateOnAnimation()
    }

    private fun drawBackground(canvas: Canvas) {
        if (bgPaint.shader == null && width > 0) {
            val t = THEMES[themeIndex]
            bgPaint.shader = RadialGradient(width * 0.42f, height * 0.3f, max(width, height) * 0.85f, t.feltCenter, t.feltEdge, Shader.TileMode.CLAMP)
            val noise = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val r = Random(7)
            for (y in 0 until 128) for (x in 0 until 128) {
                val v = r.nextInt(255)
                noise.setPixel(x, y, Color.argb(r.nextInt(14), v, v, v))
            }
            feltPaint.shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            vignettePaint.shader = RadialGradient(width / 2f, height / 2f, max(width, height) * 0.72f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(150, 0, 0, 0)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), feltPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
    }

    private fun slotRect(canvas: Canvas, x: Float, y: Float) {
        val r = renderer.radius
        canvas.drawRoundRect(x, y, x + cw, y + ch, r, r, slotFill)
        canvas.drawRoundRect(x, y, x + cw, y + ch, r, r, slotPaint)
    }

    private fun drawSlots(canvas: Canvas, g: CardGame) {
        val lay = layout ?: return
        val firstEmptyDone = HashSet<PileKind>()
        for (p in g.piles) {
            val geo = lay.geoms[p.id]
            when (geo.slot) {
                SlotStyle.NONE -> {}
                SlotStyle.FIRST_EMPTY -> if (p.isEmpty() && firstEmptyDone.add(p.kind)) slotRect(canvas, geo.x, geo.y)
                SlotStyle.PLAIN, SlotStyle.CELL -> slotRect(canvas, geo.x, geo.y)
                SlotStyle.FOUNDATION -> {
                    slotRect(canvas, geo.x, geo.y)
                    textPaint.typeface = serifBold
                    textPaint.textSize = cw * 0.42f
                    textPaint.color = withAlpha(Palette.GOLD, 70)
                    canvas.drawText("A", geo.x + cw / 2, geo.y + ch / 2 + cw * 0.15f, textPaint)
                }
                SlotStyle.STOCK -> {
                    slotRect(canvas, geo.x, geo.y)
                    if (p.isEmpty()) drawStockIcon(canvas, geo, g.canStock())
                }
            }
        }
        // Stocks without a slot (Spider, TriPeaks) still show a marker once empty.
        for (p in g.piles) if (p.kind == PileKind.STOCK && p.isEmpty() && lay.geoms[p.id].slot == SlotStyle.NONE && lay.geoms[p.id].fan == Fan.ROW) {
            val geo = lay.geoms[p.id]
            val x = if (geo.dx < 0) geo.x else geo.x + 22 * geo.dx
            slotRect(canvas, x, geo.y)
            drawStockIcon(canvas, PileGeom(x, geo.y), false)
        }
    }

    private fun drawStockIcon(canvas: Canvas, geo: PileGeom, recycle: Boolean) {
        val cx = geo.x + cw / 2; val cy = geo.y + ch / 2
        iconPaint.strokeWidth = cw * 0.035f
        iconPaint.color = withAlpha(Palette.GOLD, 150)
        val r = cw * 0.22f
        if (recycle) {
            canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 300f, false, iconPaint)
            val ax = cx + r * cos(Math.toRadians(-60.0)).toFloat(); val ay = cy + r * sin(Math.toRadians(-60.0)).toFloat()
            canvas.drawLine(ax, ay, ax - r * 0.5f, ay - r * 0.05f, iconPaint)
            canvas.drawLine(ax, ay, ax + r * 0.05f, ay + r * 0.5f, iconPaint)
        } else {
            canvas.drawCircle(cx, cy, r, iconPaint)
            canvas.drawLine(cx - r * 0.7f, cy + r * 0.7f, cx + r * 0.7f, cy - r * 0.7f, iconPaint)
        }
    }

    /** Game-specific counters shown next to time/score/moves. */
    private fun extraStats(g: CardGame): List<Pair<Int, String>> = when (g) {
        is SpiderGame -> listOf(R.string.sets to "${g.completedRuns}/8", R.string.stock to g.stockPile.size.toString())
        is KlondikeGame -> listOf(R.string.stock to g.stockPile.size.toString(), R.string.foundation_short to "${g.foundations.sumOf { it.size }}/52")
        is FreeCellGame -> listOf(R.string.free_cells to "${g.cells.count { it.isEmpty() }}/4", R.string.foundation_short to "${g.foundations.sumOf { it.size }}/52")
        is PyramidGame -> listOf(R.string.stock to g.stockPile.size.toString(), R.string.passes to g.recyclesLeft.toString())
        is TriPeaksGame -> listOf(R.string.streak to g.streak.toString(), R.string.stock to g.stockPile.size.toString())
        else -> emptyList()
    }

    private fun drawTopBar(canvas: Canvas, g: CardGame) {
        btnUndo.enabled = g.canUndo
        // Soft dark fade instead of a hard bar
        // Dedicated paint: the shared fx paint's alpha is left low by fading particles/toasts.
        val shadeBottom = area.top + 6 * dp
        if (barShadeBottom != shadeBottom) {
            barShadeBottom = shadeBottom
            barShadePaint.shader = android.graphics.LinearGradient(0f, 0f, 0f, shadeBottom, Color.argb(130, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), shadeBottom, barShadePaint)
        for (b in listOf(btnHome, btnHint, btnUndo, btnMenu)) drawButton(canvas, b)

        val cy = btnHome.rect.centerY()
        val tx = btnHome.rect.right + 14 * dp
        // Title: gold suit glyph + serif name, small-caps subtitle underneath
        fxPaint.color = Palette.GOLD
        Suits.draw(canvas, SPADES, tx + 6 * dp, cy - 5 * dp, 11 * dp, fxPaint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = serifBold
        textPaint.textSize = 15 * dp
        textPaint.letterSpacing = 0.04f
        textPaint.color = Palette.IVORY
        canvas.drawText(title, tx + 16 * dp, cy, textPaint)
        textPaint.typeface = boldText
        textPaint.textSize = 7.5f * dp
        textPaint.letterSpacing = 0.22f
        textPaint.color = Palette.GOLD
        canvas.drawText(subtitle.uppercase(), tx + 1 * dp, cy + 12 * dp, textPaint)
        textPaint.letterSpacing = 0f
        textPaint.textAlign = Paint.Align.CENTER
        if (!showHud) return

        val items = ArrayList<Pair<String, String>>()
        items.add(context.getString(R.string.time) to formatTime(listener?.elapsedMs() ?: g.elapsedMs))
        items.add(context.getString(R.string.score) to g.score.toString())
        items.add(context.getString(R.string.moves) to g.moves.toString())
        extraStats(g).forEach { (res, v) -> items.add(context.getString(res) to v) }
        val left = tx + 160 * dp
        val right = btnHint.rect.left - 16 * dp
        val colW = min(70 * dp, (right - left) / items.size)
        var x = (left + right) / 2 - colW * (items.size - 1) / 2f
        dividerPaint.color = withAlpha(Palette.GOLD, 55)
        dividerPaint.strokeWidth = dp
        items.forEachIndexed { i, (label, value) ->
            if (i > 0) canvas.drawLine(x - colW / 2, cy - 11 * dp, x - colW / 2, cy + 11 * dp, dividerPaint)
            textPaint.typeface = boldText
            textPaint.textSize = 7.5f * dp
            textPaint.letterSpacing = 0.2f
            textPaint.color = withAlpha(Palette.GOLD, 210)
            canvas.drawText(label.uppercase(), x, cy - 4 * dp, textPaint)
            textPaint.letterSpacing = 0f
            textPaint.typeface = serifBold
            textPaint.textSize = 14 * dp
            textPaint.color = Palette.IVORY
            canvas.drawText(value, x, cy + 11 * dp, textPaint)
            x += colW
        }
    }

    /** Round, gold-rimmed icon button. */
    private fun drawButton(canvas: Canvas, b: Button) {
        val r = b.rect
        val pressed = pressedButton === b
        val cx = r.centerX(); val cy = r.centerY(); val rad = r.width() / 2
        btnPaint.style = Paint.Style.FILL
        btnPaint.color = if (pressed) withAlpha(Palette.GOLD, 90) else Color.argb(90, 0, 0, 0)
        canvas.drawCircle(cx, cy, rad, btnPaint)
        btnPaint.style = Paint.Style.STROKE
        btnPaint.strokeWidth = 1.4f * dp
        btnPaint.color = withAlpha(Palette.GOLD, if (b.enabled) 200 else 80)
        canvas.drawCircle(cx, cy, rad - dp, btnPaint)
        btnPaint.style = Paint.Style.FILL
        iconPaint.color = if (b.enabled) Palette.GOLD_LIGHT else withAlpha(Palette.GOLD_LIGHT, 90)
        iconPaint.strokeWidth = 1.9f * dp
        val s = rad * 0.42f
        when (b.icon) {
            ICON_MENU -> {
                canvas.drawLine(cx - s * 0.4f, cy - s * 0.7f, cx - s * 0.4f, cy + s * 0.7f, iconPaint)
                canvas.drawLine(cx + s * 0.4f, cy - s * 0.7f, cx + s * 0.4f, cy + s * 0.7f, iconPaint)
            }
            ICON_BACK -> {
                canvas.drawLine(cx + s * 0.25f, cy - s * 0.75f, cx - s * 0.45f, cy, iconPaint)
                canvas.drawLine(cx - s * 0.45f, cy, cx + s * 0.25f, cy + s * 0.75f, iconPaint)
            }
            ICON_UNDO -> {
                val arc = RectF(cx - s * 0.8f, cy - s * 0.65f, cx + s * 0.8f, cy + s * 0.95f)
                canvas.drawArc(arc, 190f, 240f, false, iconPaint)
                val ax = cx - s * 0.79f; val ay = cy + s * 0.02f
                canvas.drawLine(ax, ay, ax - s * 0.25f, ay - s * 0.5f, iconPaint)
                canvas.drawLine(ax, ay, ax + s * 0.45f, ay - s * 0.25f, iconPaint)
            }
            ICON_HINT -> {
                canvas.drawArc(RectF(cx - s * 0.62f, cy - s * 0.95f, cx + s * 0.62f, cy + s * 0.3f), 140f, 260f, false, iconPaint)
                canvas.drawLine(cx - s * 0.42f, cy + s * 0.15f, cx - s * 0.3f, cy + s * 0.5f, iconPaint)
                canvas.drawLine(cx + s * 0.42f, cy + s * 0.15f, cx + s * 0.3f, cy + s * 0.5f, iconPaint)
                canvas.drawLine(cx - s * 0.3f, cy + s * 0.55f, cx + s * 0.3f, cy + s * 0.55f, iconPaint)
                canvas.drawLine(cx - s * 0.2f, cy + s * 0.82f, cx + s * 0.2f, cy + s * 0.82f, iconPaint)
                // rays
                for (a in listOf(-150.0, -90.0, -30.0)) {
                    val rr = Math.toRadians(a)
                    canvas.drawLine(cx + (s * 1.0f * cos(rr)).toFloat(), cy - s * 0.32f + (s * 1.0f * sin(rr)).toFloat(),
                        cx + (s * 1.25f * cos(rr)).toFloat(), cy - s * 0.32f + (s * 1.25f * sin(rr)).toFloat(), iconPaint)
                }
            }
        }
    }

    private fun drawPill(canvas: Canvas, b: Button) {
        val r = b.rect
        btnPaint.shader = android.graphics.LinearGradient(0f, r.top, 0f, r.bottom, Palette.GOLD_LIGHT, Palette.GOLD, Shader.TileMode.CLAMP)
        if (pressedButton === b) btnPaint.alpha = 200
        canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, btnPaint)
        btnPaint.shader = null
        btnPaint.alpha = 255
        textPaint.typeface = boldText
        textPaint.textSize = 13 * dp
        textPaint.letterSpacing = 0.18f
        textPaint.color = 0xFF2A2010.toInt()
        canvas.drawText(b.label.uppercase(), r.centerX(), r.centerY() + 4.5f * dp, textPaint)
        textPaint.letterSpacing = 0f
    }

    /** Returns true while the card still animates. */
    private fun drawCard(canvas: Canvas, s: Sprite, now: Long): Boolean {
        val g = game!!
        var animating = false
        var x = s.x
        val y = s.y
        if (s.shakeStart > 0) {
            val p = (now - s.shakeStart) / 320f
            if (p >= 1f) s.shakeStart = 0 else {
                x += sin(p * PI.toFloat() * 7) * cw * 0.07f * (1 - p)
                animating = true
            }
        }
        val moving = s.moving(now)
        if (moving || now < s.start) animating = true
        var scaleX = 1f
        var face = s.targetUp
        if (s.flipping) {
            if (now < s.flipStart) { face = s.faceFrom; animating = true }
            else {
                val p = (now - s.flipStart).toFloat() / FLIP_MS
                if (p >= 1f) s.flipping = false else {
                    face = if (p < 0.5f) s.faceFrom else s.targetUp
                    scaleX = max(0.02f, abs(cos(p * PI.toFloat())))
                    animating = true
                }
            }
        }
        if ((moving && s.travel) || scaleX < 1f) {
            val sh = renderer.shadowBitmap()
            val lift = if (s.dragging) cw * 0.06f else cw * 0.03f
            canvas.save()
            if (scaleX < 1f) canvas.scale(scaleX, 1f, x + cw / 2, y + ch / 2)
            canvas.drawBitmap(sh, x - renderer.shadowPad + lift * 0.4f, y - renderer.shadowPad + lift, cardPaint)
            canvas.restore()
        }
        val bmp = if (face) renderer.face(g.card(s.id)) else renderer.back()
        if (scaleX < 1f) {
            canvas.save()
            canvas.scale(scaleX, 1f + 0.06f * (1 - scaleX), x + cw / 2, y + ch / 2)
            canvas.drawBitmap(bmp, x, y, cardPaint)
            canvas.restore()
        } else {
            canvas.drawBitmap(bmp, x, y, cardPaint)
            if (face) {
                val sc = s.indexScale(now)
                if (sc < 0.999f) drawCompactIndex(canvas, g.card(s.id), x, y, sc)
                if (s.idxFrom != s.idxTo) animating = true
            }
        }
        return animating
    }

    /** Index scale that makes the full corner index fit into a covered card's visible strip. */
    private fun indexScaleFor(strip: Float): Float {
        if (strip <= 0f) return 1f
        return (strip / renderer.indexHeight).coerceIn(0.3f, 1f)
    }

    /**
     * Repaints a covered card's index area with the blank face and redraws the same index layout at a smaller
     * scale. Uses the renderer's own drawing so position and background match the uncovered card exactly.
     */
    private fun drawCompactIndex(canvas: Canvas, card: com.slimenull.solitaire.game.Card, x: Float, y: Float, scale: Float) {
        canvas.save()
        canvas.clipRect(x, y, x + renderer.width, y + renderer.indexHeight)
        canvas.drawBitmap(renderer.blank(), x, y, cardPaint)
        canvas.translate(x, y)
        renderer.drawIndex(canvas, card, scale)
        canvas.restore()
    }

    private fun drawSelection(canvas: Canvas, g: CardGame) {
        if (selPile < 0) return
        val p = g.piles[selPile]
        if (selIndex !in p.cards.indices) { selPile = -1; return }
        val first = sprites[p.cards[selIndex]]; val last = sprites[p.top]
        val r = renderer.radius
        val rect = RectF(min(first.x, last.x), min(first.y, last.y), max(first.x, last.x) + cw, max(first.y, last.y) + ch)
        canvas.drawRoundRect(rect, r, r, selFill)
        selStroke.strokeWidth = cw * 0.03f
        canvas.drawRoundRect(rect, r, r, selStroke)
    }

    private fun drawHint(canvas: Canvas, g: CardGame, now: Long): Boolean {
        val h = hint ?: return false
        val t = now - h.start
        if (t > 2200) { hint = null; return false }
        val fade = if (t > 1800) 1f - (t - 1800) / 400f else 1f
        val pulse = 0.55f + 0.45f * sin(t / 1000f * 2 * PI.toFloat() * 1.6f).pow(2)
        glowPaint.color = Color.argb((255 * fade * pulse).toInt(), 255, 214, 64)
        glowPaint.strokeWidth = cw * 0.05f
        val r = renderer.radius
        val lay = layout ?: return false
        fun glowPileTop(pileId: Int): Pair<Float, Float> {
            val dst = g.piles[pileId]
            val geo = lay.geoms[pileId]
            val dx = if (dst.isEmpty()) geo.x else sprites[dst.top].toX
            val dy = if (dst.isEmpty()) geo.y else sprites[dst.top].toY
            canvas.drawRoundRect(dx - 2, dy - 2, dx + cw + 2, dy + ch + 2, r, r, glowPaint)
            return dx to dy
        }
        when (h.hint) {
            is Hint.Move, is Hint.Tap -> {
                if (h.ids.isEmpty()) return false
                val first = sprites[h.ids.first()]; val last = sprites[h.ids.last()]
                canvas.drawRoundRect(first.x - 2, first.y - 2, last.x + cw + 2, last.y + ch + 2, r, r, glowPaint)
                if (h.toPile < 0) return true
                val (dx, dy) = glowPileTop(h.toPile)
                val p = ((t - 250) / 650f).coerceIn(0f, 1f)
                if (t in 250..1700) {
                    val e = easeOutCubic(p)
                    val geo = lay.geoms[h.toPile]
                    val dstPile = g.piles[h.toPile]
                    val offset = if (geo.fan == Fan.DOWN && dstPile.isNotEmpty()) ch * 0.26f else 0f
                    val ox = (dx - first.x) * e; val oy = (dy + offset - first.y) * e
                    cardPaint.alpha = (170 * (if (t > 1300) 1f - (t - 1300) / 400f else 1f)).toInt().coerceIn(0, 255)
                    for (id in h.ids) {
                        val s = sprites[id]
                        canvas.drawBitmap(renderer.face(g.card(id)), s.x + ox, s.y + oy, cardPaint)
                    }
                    cardPaint.alpha = 255
                }
            }
            Hint.Stock -> {
                val stock = g.piles.first { it.kind == PileKind.STOCK }
                if (stock.isNotEmpty()) {
                    val xs = stock.cards.map { sprites[it].toX }; val ys = stock.cards.map { sprites[it].toY }
                    canvas.drawRoundRect(xs.min() - 2, ys.min() - 2, xs.max() + cw + 2, ys.max() + ch + 2, r, r, glowPaint)
                } else glowPileTop(stock.id)
            }
        }
        return true
    }

    private fun drawParticles(canvas: Canvas, now: Long): Boolean {
        if (particles.isEmpty()) return false
        val it = particles.iterator()
        val path = Path()
        while (it.hasNext()) {
            val p = it.next()
            if (now - p.born > p.life) { it.remove(); continue }
            val t = (now - p.born) / 1000f
            val k = 1f - (now - p.born).toFloat() / p.life
            val px = p.x + p.vx * t
            val py = p.y + p.vy * t + ch * 1.2f * t * t
            fxPaint.color = p.color
            fxPaint.alpha = (255 * k).toInt()
            val sz = p.size * (0.6f + 0.4f * k)
            path.reset()
            path.moveTo(px, py - sz * 2); path.lineTo(px + sz * 0.5f, py - sz * 0.5f); path.lineTo(px + sz * 2, py)
            path.lineTo(px + sz * 0.5f, py + sz * 0.5f); path.lineTo(px, py + sz * 2); path.lineTo(px - sz * 0.5f, py + sz * 0.5f)
            path.lineTo(px - sz * 2, py); path.lineTo(px - sz * 0.5f, py - sz * 0.5f); path.close()
            canvas.drawPath(path, fxPaint)
        }
        return true
    }

    private fun drawFloaters(canvas: Canvas, now: Long): Boolean {
        if (floaters.isEmpty()) return false
        val it = floaters.iterator()
        while (it.hasNext()) {
            val f = it.next()
            val t = now - f.born
            if (t < 0) continue
            if (t > 900) { it.remove(); continue }
            val p = t / 900f
            textPaint.typeface = serifBold
            textPaint.textSize = cw * 0.3f
            val a = (255 * (1 - p * p)).toInt()
            textPaint.setShadowLayer(4 * dp, 0f, dp, Color.argb(a, 0, 0, 0))
            textPaint.color = withAlpha(Palette.GOLD_LIGHT, a)
            canvas.drawText(f.text, f.x, f.y - p * ch * 0.5f, textPaint)
            textPaint.clearShadowLayer()
        }
        return true
    }

    private fun drawToast(canvas: Canvas, now: Long): Boolean {
        val (text, start) = toast ?: return false
        val t = now - start
        if (t > 2600) { toast = null; return false }
        val a = when { t < 180 -> t / 180f; t > 2200 -> 1f - (t - 2200) / 400f; else -> 1f }
        textPaint.typeface = boldText
        textPaint.textSize = 15 * dp
        val tw = textPaint.measureText(text)
        val cx = area.centerX()
        val cy = area.bottom - 30 * dp - (1 - a) * 10 * dp
        fxPaint.color = withAlpha(THEMES[themeIndex].toast, (230 * a).toInt())
        val pad = 16 * dp
        canvas.drawRoundRect(cx - tw / 2 - pad, cy - 22 * dp, cx + tw / 2 + pad, cy + 12 * dp, 17 * dp, 17 * dp, fxPaint)
        dividerPaint.style = Paint.Style.STROKE
        dividerPaint.strokeWidth = dp
        dividerPaint.color = withAlpha(Palette.GOLD, (160 * a).toInt())
        canvas.drawRoundRect(cx - tw / 2 - pad, cy - 22 * dp, cx + tw / 2 + pad, cy + 12 * dp, 17 * dp, 17 * dp, dividerPaint)
        dividerPaint.style = Paint.Style.FILL
        textPaint.color = withAlpha(Palette.IVORY, (255 * a).toInt())
        canvas.drawText(text, cx, cy, textPaint)
        return true
    }

    // =====================================================================================
    // Input
    // =====================================================================================

    /** Topmost visible card under the point, using resting positions. */
    private fun cardAt(x: Float, y: Float): Int? {
        var best: Sprite? = null
        for (s in sprites) {
            if (s.hidden) continue
            if (x >= s.toX && x <= s.toX + cw && y >= s.toY && y <= s.toY + ch) {
                if (best == null || s.z > best.z) best = s
            }
        }
        return best?.id
    }

    /**
     * Empty pile whose slot outline contains the point. Non-empty piles are only targeted by tapping one of
     * their cards, so a tap on bare felt never counts as a destination.
     */
    private fun emptySlotAt(x: Float, y: Float): Int? {
        val g = game ?: return null
        val lay = layout ?: return null
        for (p in g.piles) {
            if (p.isNotEmpty() || p.kind == PileKind.BOARD) continue
            val geo = lay.geoms[p.id]
            // Only visible slots that can receive a move count; Spider's run slots (FIRST_EMPTY) are filled
            // automatically and mostly undrawn, so tapping there is just tapping the table.
            if (geo.slot == SlotStyle.NONE || geo.slot == SlotStyle.FIRST_EMPTY) continue
            if (x >= geo.x && x <= geo.x + cw && y >= geo.y && y <= geo.y + ch) return p.id
        }
        return null
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val g = game ?: return false
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y
                dragPile = -1; dragging = false; downCard = -1
                if (win != null) { finishWinAnimation(); return true }
                pressedButton = buttons.firstOrNull { (it.visible || it !== btnAuto) && it.rect.contains(x, y) && (it !== btnAuto || btnAuto.visible) }
                if (pressedButton != null) { invalidate(); return true }
                if (isBusy) return true
                val id = cardAt(x, y) ?: return true
                downCard = id
                val p = g.piles[cardPile[id]]
                val j = cardIndex[id]
                if (p.kind != PileKind.STOCK && g.canPick(p, j)) {
                    dragPile = p.id; dragIndex = j
                    val s = sprites[id]
                    grabDX = x - s.x; grabDY = y - s.y
                    dragOffsets.clear()
                    for (k in j until p.size) dragOffsets.add(sprites[p.cards[k]].y - s.y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                pressedButton?.let { b ->
                    if (!b.rect.contains(x, y)) { pressedButton = null; invalidate() }
                    return true
                }
                if (dragPile >= 0 && !dragging && hypot(x - downX, y - downY) > slop) {
                    dragging = true
                    hint = null
                    clearSelection()
                    sound.play(Sfx.PICKUP, 0.6f)
                    val p = g.piles[dragPile]
                    for (k in dragIndex until p.size) sprites[p.cards[k]].dragging = true
                }
                if (dragging) {
                    val p = g.piles[dragPile]
                    for (k in dragIndex until p.size) {
                        val s = sprites[p.cards[k]]
                        s.x = x - grabDX
                        s.y = y - grabDY + dragOffsets[k - dragIndex]
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                pressedButton?.let { b ->
                    pressedButton = null
                    invalidate()
                    if (b.rect.contains(x, y)) onButton(b)
                    return true
                }
                if (dragging) {
                    dragging = false
                    drop(g)
                } else if (hypot(x - downX, y - downY) <= slop && !isBusy && win == null) {
                    handleTap(g, x, y)
                }
                dragPile = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedButton = null
                if (dragging) { dragging = false; relayout() }
                dragPile = -1
            }
        }
        return true
    }

    private fun onButton(b: Button) {
        when (b) {
            btnMenu -> { sound.play(Sfx.CLICK); clearSelection(); listener?.onMenuPressed() }
            btnHome -> { sound.play(Sfx.CLICK); clearSelection(); listener?.onHomePressed() }
            btnHint -> showHint()
            btnUndo -> undo()
            btnAuto -> runAutoComplete()
        }
    }

    /**
     * Tap model: the first tap selects (and highlights) the movable run the card belongs to; the second tap
     * on a destination moves the largest part of the selection that fits there. A quick second tap on the
     * selection itself sends it to the best spot. One-tap games (TriPeaks, Pyramid kings) act immediately.
     */
    private fun handleTap(g: CardGame, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val hitId = cardAt(x, y)
        val pileId = hitId?.let { cardPile[it] } ?: emptySlotAt(x, y)
        val pile = pileId?.let { g.piles[it] }
        if (pile?.kind == PileKind.STOCK) { clearSelection(); doStock(); return }

        if (selPile >= 0 && pile == null) {
            // Tapping bare table just cancels the selection.
            clearSelection()
            return
        }
        if (selPile >= 0) {
            val sp = selPile; val si = selIndex
            val selIds = g.piles[sp].cards.subList(si, g.piles[sp].size).toList()
            if (pile != null && pile.id != sp) {
                for (k in si..g.piles[sp].lastIndex) {
                    if (g.canMove(sp, k, pile.id)) { clearSelection(); doMove(sp, k, pile.id, fromDrag = false); return }
                }
                // Not a valid destination: switch selection if the tapped card is selectable, otherwise reject.
                clearSelection()
                if (hitId == null || selectionStart(g, pile.id, cardIndex[hitId]) == null) { shake(selIds); return }
            } else if (pile != null) {
                clearSelection()
                if (now - selTime < 450) autoMove(g, sp, si) // double tap
                return
            } else {
                clearSelection()
                return
            }
        }
        if (hitId == null || pile == null) return
        val idx = cardIndex[hitId]
        if (idx == pile.lastIndex && g.canTap(pile, idx)) { doTap(pile.id); return }
        if (!g.usesSelection) {
            if (g.faceUp[hitId]) shake(listOf(hitId))
            return
        }
        val start = selectionStart(g, pile.id, idx)
        if (start == null) {
            if (g.faceUp[hitId]) shake(listOf(hitId))
            return
        }
        selPile = pile.id; selIndex = start; selTime = now
        hint = null
        sound.play(Sfx.PICKUP, 0.5f)
        haptic(true)
        invalidate()
    }

    /** Where a tap on card [idx] of pile [pileId] starts the selection, or null if nothing there can move. */
    private fun selectionStart(g: CardGame, pileId: Int, idx: Int): Int? {
        val p = g.piles[pileId]
        if (g.canPick(p, idx)) {
            if (idx != p.lastIndex) return idx
            var k = idx
            while (k > 0 && g.canPick(p, k - 1)) k--
            return k
        }
        if (!g.faceUp[p.cards[idx]]) return null
        return (idx + 1..p.lastIndex).firstOrNull { g.canPick(p, it) }
    }

    private fun autoMove(g: CardGame, pile: Int, index: Int) {
        for (k in index..g.piles[pile].lastIndex) {
            val target = g.bestTarget(pile, k) ?: continue
            doMove(pile, k, target, fromDrag = false)
            return
        }
        shake(g.piles[pile].cards.subList(index, g.piles[pile].size).toList())
    }

    private fun drop(g: CardGame) {
        val from = g.piles[dragPile]
        val lead = sprites[from.cards[dragIndex]]
        val lay = layout ?: return
        var best = -1
        var bestScore = cw * ch * 0.12f
        for (p in g.piles) {
            if (p.id == dragPile || !g.canMove(dragPile, dragIndex, p.id)) continue
            val geo = lay.geoms[p.id]
            val tx = if (p.isEmpty()) geo.x else sprites[p.top].toX
            val ty = if (p.isEmpty()) geo.y else sprites[p.top].toY
            val tBottom = ty + ch + if (geo.fan == Fan.DOWN) ch * 0.6f else 0f
            val ox = min(lead.x + cw, tx + cw) - max(lead.x, tx)
            val oy = min(lead.y + ch, tBottom) - max(lead.y, ty - ch * 0.2f)
            if (ox <= 0 || oy <= 0) continue
            val score = ox * oy
            if (score > bestScore) { best = p.id; bestScore = score }
        }
        if (best >= 0 && doMove(dragPile, dragIndex, best, fromDrag = true)) return
        sound.play(Sfx.PLACE, 0.5f)
        relayout()
    }

    companion object {
        const val FLIP_MS = 230f
        const val INDEX_MS = 220f
        const val ICON_MENU = 1
        const val ICON_BACK = 2
        const val ICON_UNDO = 3
        const val ICON_HINT = 4

        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}

internal fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

private fun easeOutCubic(t: Float): Float {
    val u = 1f - t.coerceIn(0f, 1f)
    return 1f - u * u * u
}
