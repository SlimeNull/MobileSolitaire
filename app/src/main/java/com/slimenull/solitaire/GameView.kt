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
import com.slimenull.solitaire.game.CARD_COUNT
import com.slimenull.solitaire.game.Hint
import com.slimenull.solitaire.game.MoveResult
import com.slimenull.solitaire.game.PILE_COUNT
import com.slimenull.solitaire.game.SpiderGame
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
        fun onFirstMove()
        fun onGameChanged()
        fun onGameWon()
        fun onNoMoves()
        fun onDealAnimationFinished()
        fun elapsedMs(): Long
    }

    var listener: Listener? = null
    var game: SpiderGame? = null
        private set
    var tapToMove = true
    var vibrate = true
    var showHud = true
        set(v) { field = v; invalidate() }
    var themeIndex = 0
        set(v) { field = v; bgPaint.shader = null; invalidate() }
    var backIndex = 0
        set(v) { field = v; if (cw > 0) renderer.resize(cw.toInt(), ch.toInt(), v); invalidate() }

    private val renderer = CardRenderer()
    private val sprites = Array(CARD_COUNT) { Sprite(it) }
    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // ---- layout metrics ----
    private val safe = Rect()
    private var cw = 0f
    private var ch = 0f
    private var gap = 0f
    private val pileX = FloatArray(PILE_COUNT)
    private var pilesTop = 0f
    private var bottomLimit = 0f
    private var leftX = 0f
    private var rightX = 0f
    private var stockY = 0f
    private var foundationY = 0f
    private var foundationStep = 0f
    private val pileDown = FloatArray(PILE_COUNT)
    private val pileUp = FloatArray(PILE_COUNT)
    private val hudRect = RectF()

    private class Button(val id: Int, val label: String) {
        val rect = RectF()
        var enabled = true
    }
    private val btnMenu = Button(0, context.getString(R.string.menu))
    private val btnHint = Button(1, context.getString(R.string.hint))
    private val btnUndo = Button(2, context.getString(R.string.undo))
    private val buttons = listOf(btnMenu, btnHint, btnUndo)
    private var pressedButton: Button? = null

    // ---- paints ----
    private val bgPaint = Paint()
    private val feltPaint = Paint()
    private val cardPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.argb(90, 255, 255, 255) }
    private val slotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(28, 0, 0, 0) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val boldText = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val plainText = Typeface.create("sans-serif", Typeface.NORMAL)
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // ---- interaction state ----
    private var downX = 0f
    private var downY = 0f
    private var dragPile = -1
    private var dragIndex = -1
    private var dragging = false
    private var grabDX = 0f
    private var grabDY = 0f
    private val dragOffsets = ArrayList<Float>()
    private var touchedStock = false
    private var touchedBlocked: List<Int>? = null
    private var lockedUntil = 0L
    private var hintIndex = 0
    private var hint: HintShow? = null
    private var toast: Pair<String, Long>? = null
    private val particles = ArrayList<Particle>()
    private val pendingSounds = ArrayList<Pair<Long, Sfx>>()
    private var win: WinAnimation? = null
    private var stuckReported = false

    private class Sprite(val id: Int) {
        var x = 0f; var y = 0f
        var fromX = 0f; var fromY = 0f; var toX = 0f; var toY = 0f
        var start = 0L; var dur = 0L
        var z = 0; var prevZ = 0
        var targetUp = false; var faceFrom = false
        var flipStart = 0L; var flipping = false
        var shakeStart = 0L
        var dragging = false
        var hidden = false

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
    private class Particle(var x: Float, var y: Float, val vx: Float, val vy: Float, val born: Long, val life: Long, val color: Int, val size: Float)

    // =====================================================================================
    // Game lifecycle
    // =====================================================================================

    fun startGame(g: SpiderGame, animateDeal: Boolean) {
        game = g
        win = null
        hint = null
        hintIndex = 0
        particles.clear()
        pendingSounds.clear()
        stuckReported = false
        sprites.forEach { it.hidden = false; it.dragging = false; it.shakeStart = 0 }
        dragging = false
        if (cw <= 0f || !animateDeal) {
            relayout(instant = true)
            listener?.onDealAnimationFinished()
            return
        }
        // Everything starts face down in the stock, then is dealt round-robin.
        val sx = rightX; val sy = stockY
        sprites.forEach {
            it.x = sx; it.y = sy; it.pin(); it.targetUp = false; it.faceFrom = false; it.flipping = false
            it.z = it.id; it.prevZ = it.id
        }
        val now = SystemClock.uptimeMillis()
        val order = HashMap<Int, Int>()
        for (p in 0 until PILE_COUNT) g.piles[p].forEachIndexed { row, id -> order[id] = row * PILE_COUNT + p }
        val step = 32L
        val lead = 650L
        val lastDeal = lead + 53 * step
        relayout(
            delayOf = { id -> order[id]?.let { lead + it * step } ?: 0L },
            durOf = { _, _ -> 300L },
            flipDelayOf = { id ->
                val p = g.piles.indexOfFirst { it.isNotEmpty() && it.last() == id }
                lastDeal + 320 + p * 45L
            },
        )
        sound.play(Sfx.SHUFFLE)
        for (i in 0 until 54) if (i % 2 == 0) pendingSounds.add(now + lead + i * step to Sfx.DEAL)
        for (p in 0 until PILE_COUNT) pendingSounds.add(now + lastDeal + 320 + p * 45L to Sfx.FLIP)
        lockedUntil = now + lastDeal + 320 + PILE_COUNT * 45 + 250
        postDelayed({ if (game === g) listener?.onDealAnimationFinished() }, lockedUntil - now)
        invalidate()
    }

    fun setSafeInsets(l: Int, t: Int, r: Int, b: Int) {
        safe.set(l, t, r, b)
        computeLayout()
    }

    val isBusy get() = SystemClock.uptimeMillis() < lockedUntil

    // =====================================================================================
    // Layout
    // =====================================================================================

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bgPaint.shader = null
        computeLayout()
    }

    private fun computeLayout() {
        if (width == 0 || height == 0) return
        val margin = 6 * dp
        val l = safe.left + margin
        val r = width - safe.right - margin
        val t = safe.top + margin
        val b = height - safe.bottom - margin
        val availW = r - l
        val availH = b - t
        // 10 tableau columns + a side panel on each side, gaps of 0.12 card widths.
        var w = availW / (12f + 13 * 0.12f)
        w = min(w, availH / (1.4f * 3.3f))
        cw = w
        ch = w * 1.4f
        gap = w * 0.12f
        val used = 12 * cw + 13 * gap
        val x0 = l + (availW - used) / 2 + gap
        leftX = x0
        for (i in 0 until PILE_COUNT) pileX[i] = x0 + (cw + gap) * (i + 1)
        rightX = x0 + (cw + gap) * 11
        pilesTop = t
        bottomLimit = b
        stockY = t

        val bh = cw * 0.66f
        btnMenu.rect.set(leftX, t, leftX + cw, t + bh)
        btnUndo.rect.set(rightX, b - bh, rightX + cw, b)
        btnHint.rect.set(rightX, b - bh * 2 - gap, rightX + cw, b - bh - gap)
        hudRect.set(leftX, t + bh + gap, leftX + cw, t + bh + gap + cw * 1.25f)
        foundationStep = min(ch * 0.13f, (b - hudRect.bottom - gap - ch) / 7f)
        foundationY = b - ch - foundationStep * 7

        renderer.resize(cw.toInt(), ch.toInt(), backIndex)
        slotPaint.strokeWidth = max(1.5f, cw * 0.012f)
        if (game != null) relayout(instant = true)
        invalidate()
    }

    private fun computePileOffsets(p: Int) {
        val g = game ?: return
        val pile = g.piles[p]
        var downGaps = 0; var upGaps = 0
        for (j in 0 until pile.size - 1) if (g.faceUp[pile[j]]) upGaps++ else downGaps++
        var d = ch * 0.11f
        var u = ch * 0.27f
        val avail = bottomLimit - pilesTop - ch
        if (downGaps * d + upGaps * u > avail) {
            d = ch * 0.065f
            if (downGaps * d + upGaps * u > avail && upGaps > 0) u = max(ch * 0.09f, (avail - downGaps * d) / upGaps)
            if (downGaps * d + upGaps * u > avail && downGaps > 0) d = max(ch * 0.03f, (avail - upGaps * u) / downGaps)
        }
        pileDown[p] = d; pileUp[p] = u
    }

    private fun cardYInPile(p: Int, index: Int): Float {
        val g = game!!
        val pile = g.piles[p]
        var y = pilesTop
        for (j in 0 until index) y += if (g.faceUp[pile[j]]) pileUp[p] else pileDown[p]
        return y
    }

    private fun stockGroupY(group: Int) = stockY + group * ch * 0.085f

    private fun relayout(
        delayOf: (Int) -> Long = { 0L },
        durOf: ((Int, Float) -> Long)? = null,
        flipDelayOf: (Int) -> Long = { 0L },
        instant: Boolean = false,
    ) {
        val g = game ?: return
        if (cw <= 0f) return
        val now = SystemClock.uptimeMillis()
        val tx = FloatArray(CARD_COUNT); val ty = FloatArray(CARD_COUNT); val tz = IntArray(CARD_COUNT)
        g.stock.forEachIndexed { i, id -> tx[id] = rightX; ty[id] = stockGroupY(i / PILE_COUNT); tz[id] = i }
        g.foundations.forEachIndexed { k, run ->
            run.forEachIndexed { i, id -> tx[id] = leftX; ty[id] = foundationY + k * foundationStep; tz[id] = 200 + k * 13 + i }
        }
        for (p in 0 until PILE_COUNT) {
            computePileOffsets(p)
            var y = pilesTop
            g.piles[p].forEachIndexed { j, id ->
                tx[id] = pileX[p]; ty[id] = y; tz[id] = 1000 + j
                y += if (g.faceUp[id]) pileUp[p] else pileDown[p]
            }
        }
        for (s in sprites) {
            val id = s.id
            val up = g.faceUp[id]
            if (instant) {
                s.x = tx[id]; s.y = ty[id]; s.pin(); s.z = tz[id]; s.prevZ = tz[id]
                s.targetUp = up; s.faceFrom = up; s.flipping = false; s.dragging = false
                continue
            }
            if (s.toX != tx[id] || s.toY != ty[id] || s.dragging) {
                s.update(now)
                val wasDragging = s.dragging
                s.dragging = false
                s.prevZ = if (wasDragging) 300000 else effectiveZ(s, now)
                s.fromX = s.x; s.fromY = s.y; s.toX = tx[id]; s.toY = ty[id]
                s.start = now + delayOf(id)
                val dist = hypot(s.toX - s.fromX, s.toY - s.fromY)
                s.dur = durOf?.invoke(id, dist) ?: defaultDuration(dist)
            }
            s.z = tz[id]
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
        now < s.start + s.dur -> 100000 + s.z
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

    private fun tryMove(from: Int, index: Int, to: Int, fromDrag: Boolean): Boolean {
        val g = game ?: return false
        val first = !g.counted
        val r = g.move(from, index, to) ?: return false
        if (first) listener?.onFirstMove()
        sound.play(Sfx.PLACE)
        animateResult(r, if (fromDrag) 150L else 230L)
        afterChange()
        return true
    }

    fun deal() {
        val g = game ?: return
        if (isBusy || win != null) return
        if (g.stock.isEmpty()) return
        if (!g.canDeal()) {
            showToast(context.getString(R.string.cant_deal_empty))
            sound.play(Sfx.INVALID)
            haptic(false)
            return
        }
        val first = !g.counted
        val r = g.deal() ?: return
        if (first) listener?.onFirstMove()
        hint = null
        val now = SystemClock.uptimeMillis()
        val step = 75L
        val order = r.moved.withIndex().associate { it.value to it.index }
        val runCards = r.completedRuns.flatten().toSet()
        val dealEnd = (PILE_COUNT - 1) * step + 280
        relayout(
            delayOf = { id ->
                when {
                    order.containsKey(id) && !runCards.contains(id) -> order.getValue(id) * step
                    runCards.contains(id) -> runDelay(r, id, dealEnd)
                    order.containsKey(id) -> order.getValue(id) * step
                    else -> 0L
                }
            },
            durOf = { id, dist -> if (order.containsKey(id)) 280L else if (runCards.contains(id)) 380L else defaultDuration(dist) },
            flipDelayOf = { id -> order[id]?.let { it * step + 60 } ?: (dealEnd + r.completedRuns.size * 13 * RUN_STEP + 400) },
        )
        for (i in 0 until PILE_COUNT) pendingSounds.add(now + i * step to Sfx.DEAL)
        scheduleRunEffects(r, now, dealEnd)
        lockedUntil = now + dealEnd + if (r.completedRuns.isNotEmpty()) r.completedRuns.size * 13 * RUN_STEP + 500 else 0
        afterChange()
    }

    fun undo() {
        val g = game ?: return
        if (isBusy || win != null) return
        if (!g.canUndo) {
            showToast(context.getString(R.string.nothing_to_undo))
            return
        }
        g.undo()
        sound.play(Sfx.UNDO)
        hint = null
        stuckReported = false
        // Cards returning to the stock go in reverse deal order for a nice "rewind".
        val stockIds = g.stock.takeLast(PILE_COUNT).withIndex().associate { it.value to (PILE_COUNT - 1 - it.index) }
        relayout(
            delayOf = { id -> stockIds[id]?.let { it * 40L } ?: 0L },
            flipDelayOf = { id -> stockIds[id]?.let { it * 40L } ?: 0L },
        )
        afterChange()
    }

    fun showHint() {
        val g = game ?: return
        if (isBusy || win != null) return
        val hints = g.hints()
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
            is Hint.Move -> HintShow(h, now, g.piles[h.fromPile].subList(h.index, g.piles[h.fromPile].size).toList(), h.toPile)
            Hint.Deal -> {
                if (!g.canDeal()) showToast(context.getString(R.string.cant_deal_empty))
                else showToast(context.getString(R.string.hint_deal))
                HintShow(h, now, emptyList(), -1)
            }
        }
        invalidate()
    }

    private fun runDelay(r: MoveResult, id: Int, base: Long): Long {
        r.completedRuns.forEachIndexed { k, run ->
            val i = run.indexOf(id)
            if (i >= 0) return base + 80 + k * 13 * RUN_STEP + (12 - i) * RUN_STEP
        }
        return 0
    }

    private fun scheduleRunEffects(r: MoveResult, now: Long, base: Long) {
        r.completedRuns.forEachIndexed { k, _ ->
            val t = now + base + 80 + k * 13 * RUN_STEP
            pendingSounds.add(t to Sfx.RUN)
            val slot = game!!.foundations.size - r.completedRuns.size + k
            postDelayed({ burst(leftX + cw / 2, foundationY + slot * foundationStep + ch / 2) }, base + 80 + k * 13 * RUN_STEP + 12 * RUN_STEP + 380)
        }
    }

    private fun animateResult(r: MoveResult, moveDur: Long) {
        val now = SystemClock.uptimeMillis()
        val moved = r.moved.toSet()
        val runCards = r.completedRuns.flatten().toSet()
        val runsEnd = if (r.completedRuns.isEmpty()) 0L else moveDur + 80 + r.completedRuns.size * 13 * RUN_STEP + 300
        relayout(
            delayOf = { id -> if (runCards.contains(id)) runDelay(r, id, moveDur) else 0L },
            durOf = { id, dist ->
                when {
                    runCards.contains(id) -> 380L
                    moved.contains(id) -> moveDur
                    else -> defaultDuration(dist)
                }
            },
            flipDelayOf = { if (runsEnd > 0) runsEnd else moveDur * 2 / 3 },
        )
        if (r.flipped.isNotEmpty()) pendingSounds.add(now + (if (runsEnd > 0) runsEnd else moveDur * 2 / 3) to Sfx.FLIP)
        scheduleRunEffects(r, now, moveDur)
        if (runsEnd > 0) lockedUntil = now + runsEnd + 150
    }

    private fun afterChange() {
        val g = game ?: return
        hintIndex = 0
        hint = null
        listener?.onGameChanged()
        val wait = max(0L, lockedUntil - SystemClock.uptimeMillis()) + 350
        if (g.isWon) {
            lockedUntil = Long.MAX_VALUE
            postDelayed({ if (game === g) startWinAnimation() }, wait)
        } else if (!stuckReported && g.isStuck()) {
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

    // =====================================================================================
    // Win animation: cards spring off the foundations and bounce across the table, leaving trails.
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
        val src = Rect()
        val dst = RectF()

        init {
            val g = game!!
            for (r in 12 downTo 0) for (f in 0 until g.foundations.size) queue.addLast(g.foundations[f][r])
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
                nextLaunch += 110
                if (queue.size % 4 == 0) sound.play(Sfx.DEAL, 0.5f, 1.2f)
            }
            val floor = height - ch - safe.bottom
            val gravity = ch * 16f
            val it = active.iterator()
            // sub-steps keep the trail dense even when frames are long
            while (it.hasNext()) {
                val c = it.next()
                val sub = 3
                for (k in 0 until sub) {
                    val h = dt / sub
                    c[4] += gravity * h
                    c[1] += c[3] * h
                    c[2] += c[4] * h
                    if (c[2] > floor) {
                        c[2] = floor; c[4] = -c[4] * 0.8f
                    }
                    drawTrailCard(c[0].toInt(), c[1], c[2])
                }
                if (c[1] < -cw * 1.2f || c[1] > width + cw * 0.2f) it.remove()
            }
            if (!reported && (now - start > 3800 || done())) {
                reported = true
                listener?.onGameWon()
            }
        }

        fun drawTrailCard(id: Int, x: Float, y: Float) {
            val bmp = renderer.face(game!!.card(id))
            dst.set(x * scale, y * scale, (x + cw) * scale, (y + ch) * scale)
            trailCanvas.drawBitmap(bmp, null, dst, cardPaint)
        }
    }

    private fun startWinAnimation() {
        lockedUntil = 0
        sound.play(Sfx.WIN)
        if (width == 0) { listener?.onGameWon(); return }
        win = WinAnimation()
        invalidate()
    }

    /** Called when leaving the win screen. */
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
            while (it.hasNext()) { val (t, s) = it.next(); if (now >= t) { sound.play(s, if (s == Sfx.DEAL) 0.7f else 1f); it.remove() } }
            if (pendingSounds.isNotEmpty()) animating = true

            drawSlots(canvas, g)
            drawPanels(canvas, g)

            sprites.forEach { it.update(now) }
            val order = sprites.sortedBy { effectiveZ(it, now) }
            for (s in order) {
                if (s.hidden) continue
                if (drawCard(canvas, s, now)) animating = true
            }
            if (drawHint(canvas, g, now)) animating = true
            if (drawParticles(canvas, now)) animating = true
            if (drawToast(canvas, now)) animating = true
            win?.let {
                it.step(now)
                canvas.drawBitmap(it.trail, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), cardPaint)
                if (!it.done()) animating = true
            }
        }
        if (animating) postInvalidateOnAnimation()
    }

    private fun drawBackground(canvas: Canvas) {
        if (bgPaint.shader == null && width > 0) {
            val t = THEMES[themeIndex]
            bgPaint.shader = RadialGradient(width / 2f, height * 0.42f, max(width, height) * 0.75f, t.feltCenter, t.feltEdge, Shader.TileMode.CLAMP)
            val noise = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val r = Random(7)
            for (y in 0 until 96) for (x in 0 until 96) {
                val v = r.nextInt(255)
                noise.setPixel(x, y, Color.argb(r.nextInt(10), v, v, v))
            }
            feltPaint.shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), feltPaint)
    }

    private fun slot(canvas: Canvas, x: Float, y: Float) {
        val r = renderer.radius
        canvas.drawRoundRect(x, y, x + cw, y + ch, r, r, slotFill)
        canvas.drawRoundRect(x, y, x + cw, y + ch, r, r, slotPaint)
    }

    private fun drawSlots(canvas: Canvas, g: SpiderGame) {
        for (p in 0 until PILE_COUNT) slot(canvas, pileX[p], pilesTop)
        if (g.stock.isEmpty()) {
            slot(canvas, rightX, stockY)
            iconPaint.strokeWidth = cw * 0.03f
            iconPaint.color = Color.argb(90, 255, 255, 255)
            canvas.drawCircle(rightX + cw / 2, stockY + ch / 2, cw * 0.2f, iconPaint)
            canvas.drawLine(rightX + cw * 0.36f, stockY + ch / 2 + cw * 0.14f, rightX + cw * 0.64f, stockY + ch / 2 - cw * 0.14f, iconPaint)
            iconPaint.color = Color.WHITE
        }
        if (g.foundations.size < 8) slot(canvas, leftX, foundationY + g.foundations.size * foundationStep)
    }

    private fun drawPanels(canvas: Canvas, g: SpiderGame) {
        btnUndo.enabled = g.canUndo
        for (b in buttons) drawButton(canvas, b)
        if (!showHud) return
        val cx = hudRect.centerX()
        var y = hudRect.top + cw * 0.17f
        textPaint.typeface = boldText
        textPaint.textSize = cw * 0.15f
        textPaint.color = 0xFFFFD54F.toInt()
        val diff = context.getString(when (g.suits) { 1 -> R.string.easy; 2 -> R.string.medium; else -> R.string.hard })
        canvas.drawText(diff, cx, y, textPaint)
        y += cw * 0.08f
        val items = listOf(
            context.getString(R.string.time) to formatTime(listener?.elapsedMs() ?: g.elapsedMs),
            context.getString(R.string.score) to g.score.toString(),
            context.getString(R.string.moves) to g.moves.toString(),
        )
        for ((label, value) in items) {
            y += cw * 0.14f
            textPaint.typeface = plainText
            textPaint.textSize = cw * 0.11f
            textPaint.color = Color.argb(170, 255, 255, 255)
            canvas.drawText(label, cx, y, textPaint)
            y += cw * 0.19f
            textPaint.typeface = boldText
            textPaint.textSize = cw * 0.19f
            textPaint.color = Color.WHITE
            canvas.drawText(value, cx, y, textPaint)
        }
    }

    private fun drawButton(canvas: Canvas, b: Button) {
        val r = b.rect
        val pressed = pressedButton === b
        btnPaint.color = if (pressed) Color.argb(110, 255, 255, 255) else Color.argb(48, 0, 0, 0)
        canvas.drawRoundRect(r, r.height() * 0.25f, r.height() * 0.25f, btnPaint)
        btnPaint.color = Color.argb(if (pressed) 0 else 40, 255, 255, 255)
        btnPaint.style = Paint.Style.STROKE
        btnPaint.strokeWidth = dp
        canvas.drawRoundRect(r, r.height() * 0.25f, r.height() * 0.25f, btnPaint)
        btnPaint.style = Paint.Style.FILL
        val alpha = if (b.enabled) 255 else 90
        iconPaint.alpha = alpha
        iconPaint.strokeWidth = r.height() * 0.07f
        val icx = r.centerX(); val icy = r.top + r.height() * 0.38f; val s = r.height() * 0.2f
        when (b) {
            btnMenu -> for (k in -1..1) canvas.drawLine(icx - s, icy + k * s * 0.62f, icx + s, icy + k * s * 0.62f, iconPaint)
            btnUndo -> {
                val arc = RectF(icx - s, icy - s * 0.85f, icx + s, icy + s * 0.85f)
                canvas.drawArc(arc, 200f, 250f, false, iconPaint)
                val ax = icx - s * 0.94f; val ay = icy - s * 0.29f
                canvas.drawLine(ax, ay, ax - s * 0.1f, ay - s * 0.6f, iconPaint)
                canvas.drawLine(ax, ay, ax + s * 0.55f, ay - s * 0.15f, iconPaint)
            }
            btnHint -> {
                canvas.drawArc(RectF(icx - s * 0.75f, icy - s * 1.05f, icx + s * 0.75f, icy + s * 0.45f), 135f, 270f, false, iconPaint)
                canvas.drawLine(icx - s * 0.53f, icy + s * 0.24f, icx - s * 0.35f, icy + s * 0.7f, iconPaint)
                canvas.drawLine(icx + s * 0.53f, icy + s * 0.24f, icx + s * 0.35f, icy + s * 0.7f, iconPaint)
                canvas.drawLine(icx - s * 0.35f, icy + s * 0.7f, icx + s * 0.35f, icy + s * 0.7f, iconPaint)
                canvas.drawLine(icx - s * 0.22f, icy + s * 0.98f, icx + s * 0.22f, icy + s * 0.98f, iconPaint)
            }
        }
        textPaint.typeface = boldText
        textPaint.textSize = r.height() * 0.2f
        textPaint.color = Color.argb(alpha, 255, 255, 255)
        canvas.drawText(b.label, icx, r.bottom - r.height() * 0.11f, textPaint)
        iconPaint.alpha = 255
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
        if (moving || scaleX < 1f) {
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
        }
        return animating
    }

    private fun drawHint(canvas: Canvas, g: SpiderGame, now: Long): Boolean {
        val h = hint ?: return false
        val t = now - h.start
        if (t > 2200) { hint = null; return false }
        val fade = if (t > 1800) 1f - (t - 1800) / 400f else 1f
        val pulse = 0.55f + 0.45f * sin(t / 1000f * 2 * PI.toFloat() * 1.6f).pow(2)
        glowPaint.color = Color.argb((255 * fade * pulse).toInt(), 255, 214, 64)
        glowPaint.strokeWidth = cw * 0.05f
        val r = renderer.radius
        when (val hh = h.hint) {
            is Hint.Move -> {
                if (h.ids.isEmpty()) return false
                val first = sprites[h.ids.first()]; val last = sprites[h.ids.last()]
                canvas.drawRoundRect(first.x - 2, first.y - 2, first.x + cw + 2, last.y + ch + 2, r, r, glowPaint)
                val dst = g.piles[hh.toPile]
                val dx = pileX[hh.toPile]
                val dy = if (dst.isEmpty()) pilesTop else sprites[dst.last()].y
                canvas.drawRoundRect(dx - 2, dy - 2, dx + cw + 2, dy + ch + 2, r, r, glowPaint)
                // Ghost of the cards travelling to the destination.
                val p = ((t - 250) / 650f).coerceIn(0f, 1f)
                if (t in 250..1700) {
                    val e = easeOutCubic(p)
                    val targetY = if (dst.isEmpty()) pilesTop else dy + pileUp[hh.toPile]
                    val ox = (dx - first.x) * e; val oy = (targetY - first.y) * e
                    cardPaint.alpha = (170 * (if (t > 1300) 1f - (t - 1300) / 400f else 1f)).toInt().coerceIn(0, 255)
                    for (id in h.ids) {
                        val s = sprites[id]
                        canvas.drawBitmap(renderer.face(g.card(id)), s.x + ox, s.y + oy, cardPaint)
                    }
                    cardPaint.alpha = 255
                }
            }
            Hint.Deal -> {
                if (g.stock.isNotEmpty()) {
                    val top = stockGroupY(g.stock.size / PILE_COUNT - 1)
                    canvas.drawRoundRect(rightX - 2, stockY - 2, rightX + cw + 2, top + ch + 2, r, r, glowPaint)
                }
            }
        }
        return true
    }

    private fun drawParticles(canvas: Canvas, now: Long): Boolean {
        if (particles.isEmpty()) return false
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            val t = (now - p.born) / 1000f
            if (now - p.born > p.life) { it.remove(); continue }
            val k = 1f - (now - p.born).toFloat() / p.life
            val px = p.x + p.vx * t
            val py = p.y + p.vy * t + ch * 1.2f * t * t
            fxPaint.color = p.color
            fxPaint.alpha = (255 * k).toInt()
            val sz = p.size * (0.6f + 0.4f * k)
            // four-point sparkle
            val path = Path()
            path.moveTo(px, py - sz * 2); path.lineTo(px + sz * 0.5f, py - sz * 0.5f); path.lineTo(px + sz * 2, py)
            path.lineTo(px + sz * 0.5f, py + sz * 0.5f); path.lineTo(px, py + sz * 2); path.lineTo(px - sz * 0.5f, py + sz * 0.5f)
            path.lineTo(px - sz * 2, py); path.lineTo(px - sz * 0.5f, py - sz * 0.5f); path.close()
            canvas.drawPath(path, fxPaint)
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
        val cx = (pileX[0] + pileX[PILE_COUNT - 1] + cw) / 2
        val cy = bottomLimit - 30 * dp - (1 - a) * 10 * dp
        fxPaint.color = Color.argb((200 * a).toInt(), 20, 20, 24)
        val pad = 16 * dp
        canvas.drawRoundRect(cx - tw / 2 - pad, cy - 22 * dp, cx + tw / 2 + pad, cy + 12 * dp, 17 * dp, 17 * dp, fxPaint)
        textPaint.color = Color.argb((255 * a).toInt(), 255, 255, 255)
        canvas.drawText(text, cx, cy, textPaint)
        return true
    }

    // =====================================================================================
    // Input
    // =====================================================================================

    private fun hitPile(x: Float, y: Float): Pair<Int, Int>? {
        val g = game ?: return null
        for (p in 0 until PILE_COUNT) {
            if (x < pileX[p] || x > pileX[p] + cw) continue
            val pile = g.piles[p]
            for (j in pile.indices.reversed()) {
                val s = sprites[pile[j]]
                if (y >= s.toY && y <= s.toY + ch) return p to j
            }
            return p to -1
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
                dragPile = -1; dragging = false; touchedStock = false; touchedBlocked = null
                if (win != null) { finishWinAnimation(); return true }
                pressedButton = buttons.firstOrNull { it.rect.contains(x, y) }
                if (pressedButton != null) { invalidate(); return true }
                if (isBusy) return true
                val stockBottom = if (g.stock.isEmpty()) stockY + ch else stockGroupY(g.stock.size / PILE_COUNT - 1) + ch
                if (x >= rightX && x <= rightX + cw && y >= stockY && y <= stockBottom) { touchedStock = true; return true }
                val hit = hitPile(x, y) ?: return true
                val (p, j) = hit
                if (j < 0) return true
                if (g.canPickUp(p, j)) {
                    dragPile = p; dragIndex = j
                    val s = sprites[g.piles[p][j]]
                    grabDX = x - s.x; grabDY = y - s.y
                    dragOffsets.clear()
                    for (k in j until g.piles[p].size) dragOffsets.add(sprites[g.piles[p][k]].y - s.y)
                } else if (g.faceUp[g.piles[p][j]]) {
                    touchedBlocked = g.piles[p].subList(j, g.piles[p].size).toList()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedButton != null) {
                    val inside = pressedButton!!.rect.contains(x, y)
                    if (!inside) { pressedButton = null; invalidate() }
                    return true
                }
                if (dragPile >= 0 && !dragging && hypot(x - downX, y - downY) > slop) {
                    dragging = true
                    hint = null
                    sound.play(Sfx.PICKUP, 0.6f)
                    for (k in dragIndex until g.piles[dragPile].size) sprites[g.piles[dragPile][k]].dragging = true
                }
                if (dragging) {
                    val ids = g.piles[dragPile]
                    for (k in dragIndex until ids.size) {
                        val s = sprites[ids[k]]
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
                val tap = hypot(x - downX, y - downY) <= slop
                if (dragging) {
                    dragging = false
                    drop(g)
                } else if (tap && touchedStock) {
                    deal()
                } else if (tap && dragPile >= 0) {
                    tapMove(g, dragPile, dragIndex)
                } else if (tap && touchedBlocked != null) {
                    shake(touchedBlocked!!)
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
            btnMenu -> { sound.play(Sfx.CLICK); listener?.onMenuPressed() }
            btnHint -> showHint()
            btnUndo -> undo()
        }
    }

    private fun drop(g: SpiderGame) {
        val lead = sprites[g.piles[dragPile][dragIndex]]
        var best = -1
        var bestScore = 0f
        for (p in 0 until PILE_COUNT) {
            if (p == dragPile) continue
            val overlap = min(lead.x + cw, pileX[p] + cw) - max(lead.x, pileX[p])
            if (overlap < cw * 0.25f) continue
            if (!g.canMove(dragPile, dragIndex, p)) continue
            val dst = g.piles[p]
            val targetY = if (dst.isEmpty()) pilesTop else sprites[dst.last()].toY
            val vertical = abs(lead.y - targetY)
            val score = overlap - vertical * 0.15f
            if (best < 0 || score > bestScore) { best = p; bestScore = score }
        }
        if (best >= 0 && tryMove(dragPile, dragIndex, best, fromDrag = true)) return
        sound.play(Sfx.PLACE, 0.5f)
        relayout()
    }

    private fun tapMove(g: SpiderGame, p: Int, j: Int) {
        if (!tapToMove) return
        val moving = g.card(g.piles[p][j])
        var best = -1
        var bestScore = -1
        for (k in 1 until PILE_COUNT) {
            val to = (p + k) % PILE_COUNT
            if (!g.canMove(p, j, to)) continue
            val dst = g.piles[to]
            val score = when {
                dst.isEmpty() -> if (j == 0) -1 else 1
                g.card(dst.last()).suit == moving.suit -> 3
                else -> 2
            }
            if (score > bestScore) { best = to; bestScore = score }
        }
        if (best >= 0 && bestScore >= 0) {
            hint = null
            tryMove(p, j, best, fromDrag = false)
        } else {
            shake(g.piles[p].subList(j, g.piles[p].size).toList())
        }
    }

    companion object {
        const val FLIP_MS = 230f
        const val RUN_STEP = 42L

        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}

private fun easeOutCubic(t: Float): Float {
    val u = 1f - t.coerceIn(0f, 1f)
    return 1f - u * u * u
}
