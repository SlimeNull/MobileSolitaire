package com.slimenull.solitaire

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.slimenull.solitaire.game.CLUBS
import com.slimenull.solitaire.game.Card
import com.slimenull.solitaire.game.DIAMONDS
import com.slimenull.solitaire.game.HEARTS
import com.slimenull.solitaire.game.SPADES
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Animated home-screen backdrop: felt gradient with grain and vignette, slowly turning gold compass rings,
 * a gently floating fan of cards, drifting suit glyphs and twinkling dust.
 */
class HubBackdrop(context: Context) : View(context) {
    var themeIndex = 0
        set(v) { field = v; bgPaint.shader = null; invalidate() }

    private val dp = resources.displayMetrics.density
    private val bgPaint = Paint()
    private val grainPaint = Paint()
    private val vignettePaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val start = SystemClock.uptimeMillis()
    private var fan: List<Bitmap> = emptyList()
    private var shadow: Bitmap? = null
    private var shadowPad = 0f

    private class Mote(var x: Float, var y: Float, val speed: Float, val size: Float, val phase: Float, val suit: Int, val red: Boolean, val spin: Float)
    private val motes = ArrayList<Mote>()
    private val dust = ArrayList<FloatArray>() // x, y, size, phase

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bgPaint.shader = null
        val r = Random(11)
        motes.clear(); dust.clear()
        repeat(26) {
            motes.add(Mote(r.nextFloat() * w, r.nextFloat() * h, (6 + r.nextFloat() * 14) * dp, (7 + r.nextFloat() * 11) * dp,
                r.nextFloat() * 6.28f, r.nextInt(4), r.nextInt(3) == 0, (r.nextFloat() - 0.5f) * 30f))
        }
        repeat(60) { dust.add(floatArrayOf(r.nextFloat() * w, r.nextFloat() * h, (0.8f + r.nextFloat() * 1.8f) * dp, r.nextFloat() * 6.28f)) }
        // Fan of cards for the right-hand side
        val cw = (min(h * 0.3f, w * 0.15f)).toInt()
        val chh = (cw * 1.4f).toInt()
        val renderer = CardRenderer()
        fan = listOf(Card(0, CLUBS, 11), Card(1, HEARTS, 13), Card(2, DIAMONDS, 12), Card(3, SPADES, 1)).map { renderer.renderFacePreview(it, cw, chh) }
        shadowPad = cw * 0.15f
        shadow = Bitmap.createBitmap((cw + shadowPad * 2).toInt(), (chh + shadowPad * 2).toInt(), Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(140, 0, 0, 0)
                maskFilter = android.graphics.BlurMaskFilter(shadowPad * 0.7f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            c.drawRoundRect(shadowPad, shadowPad, shadowPad + cw, shadowPad + chh, cw * 0.08f, cw * 0.08f, p)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w == 0f) return
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        if (bgPaint.shader == null) {
            val th = THEMES[themeIndex]
            bgPaint.shader = RadialGradient(w * 0.68f, h * 0.45f, max(w, h) * 0.8f, th.feltCenter, th.feltEdge, Shader.TileMode.CLAMP)
            val noise = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val r = Random(3)
            for (y in 0 until 128) for (x in 0 until 128) { val v = r.nextInt(255); noise.setPixel(x, y, Color.argb(r.nextInt(14), v, v, v)) }
            grainPaint.shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            vignettePaint.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.7f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(170, 0, 0, 0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawRect(0f, 0f, w, h, grainPaint)

        // Compass rings behind the fan
        val cx = w * 0.76f; val cy = h * 0.56f
        val base = min(w, h)
        glowPaint.shader = RadialGradient(cx, cy, base * 0.45f, intArrayOf(withAlpha(Palette.GOLD, 46), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, base * 0.45f, glowPaint)
        linePaint.strokeWidth = dp
        for ((i, rr) in listOf(0.2f, 0.33f, 0.47f, 0.62f).withIndex()) {
            linePaint.color = withAlpha(Palette.GOLD, 34 - i * 6)
            canvas.drawCircle(cx, cy, base * rr, linePaint)
        }
        canvas.save()
        canvas.rotate(t * 2f, cx, cy)
        for (k in 0 until 48) {
            val a = k * PI.toFloat() * 2 / 48
            val inner = base * (if (k % 4 == 0) 0.47f else 0.55f)
            val outer = base * 0.62f
            linePaint.color = withAlpha(Palette.GOLD, if (k % 4 == 0) 40 else 22)
            canvas.drawLine(cx + cos(a) * inner, cy + sin(a) * inner, cx + cos(a) * outer, cy + sin(a) * outer, linePaint)
        }
        linePaint.color = withAlpha(Palette.GOLD, 18)
        for (k in 0 until 8) {
            val a = k * PI.toFloat() / 4 + PI.toFloat() / 8
            canvas.drawLine(cx + cos(a) * base * 0.2f, cy + sin(a) * base * 0.2f, cx + cos(a) * base * 0.8f, cy + sin(a) * base * 0.8f, linePaint)
        }
        canvas.restore()

        // Fanned cards, gently floating
        if (fan.isNotEmpty()) {
            val bob = sin(t * 1.1f) * 5 * dp
            val sway = sin(t * 0.7f) * 1.5f
            val cwf = fan[0].width.toFloat(); val chf = fan[0].height.toFloat()
            val pivotX = cx; val pivotY = cy + chf * 0.9f + bob
            fan.forEachIndexed { i, bmp ->
                val angle = (i - 1.5f) * 11f + sway
                canvas.save()
                canvas.rotate(angle, pivotX, pivotY)
                val x = cx - cwf / 2; val y = cy - chf * 0.55f + bob
                shadow?.let { canvas.drawBitmap(it, x - shadowPad + 4 * dp, y - shadowPad + 7 * dp, cardPaint) }
                canvas.drawBitmap(bmp, x, y, cardPaint)
                canvas.restore()
            }
        }

        // Dust motes twinkle in place, drifting slightly
        for (d in dust) {
            val a = (0.5f + 0.5f * sin(t * 1.6f + d[3])) * 150
            fxPaint.color = withAlpha(Palette.GOLD_LIGHT, a.toInt())
            canvas.drawCircle(d[0] + sin(t * 0.3f + d[3]) * 6 * dp, d[1] + cos(t * 0.25f + d[3]) * 4 * dp, d[2] * 0.5f, fxPaint)
        }
        // Suit glyphs rise slowly with a little sway, fading near the edges
        for (m in motes) {
            var y = m.y - t * m.speed
            val span = h + m.size * 4
            y = ((y % span) + span) % span - m.size * 2
            val x = m.x + sin(t * 0.6f + m.phase) * 14 * dp
            val edge = min(1f, min(y / (h * 0.25f), (h - y) / (h * 0.25f))).coerceIn(0f, 1f)
            val alpha = (edge * (if (m.red) 80 else 70)).toInt()
            fxPaint.color = if (m.red) withAlpha(0xFFC23A4E.toInt(), alpha) else withAlpha(Palette.GOLD, alpha)
            canvas.save()
            canvas.rotate(m.spin * sin(t * 0.5f + m.phase), x, y)
            Suits.draw(canvas, m.suit, x, y, m.size, fxPaint)
            canvas.restore()
        }
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
        if (isShown) postInvalidateOnAnimation()
    }
}
