package com.slimenull.solitaire

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.slimenull.solitaire.game.CLUBS
import com.slimenull.solitaire.game.Card
import com.slimenull.solitaire.game.DIAMONDS
import com.slimenull.solitaire.game.HEARTS
import com.slimenull.solitaire.game.SPADES

object Suits {
    private val unit = HashMap<Int, Path>()

    /** Suit shape in a 1x1 box. */
    fun path(suit: Int): Path = unit.getOrPut(suit) {
        Path().apply {
            when (suit) {
                HEARTS -> {
                    moveTo(0.5f, 0.26f)
                    cubicTo(0.5f, 0.04f, 0.0f, -0.02f, 0.0f, 0.34f)
                    cubicTo(0.0f, 0.62f, 0.36f, 0.76f, 0.5f, 1.0f)
                    cubicTo(0.64f, 0.76f, 1.0f, 0.62f, 1.0f, 0.34f)
                    cubicTo(1.0f, -0.02f, 0.5f, 0.04f, 0.5f, 0.26f)
                    close()
                }
                DIAMONDS -> {
                    moveTo(0.5f, 0f)
                    quadTo(0.7f, 0.28f, 0.9f, 0.5f)
                    quadTo(0.7f, 0.72f, 0.5f, 1f)
                    quadTo(0.3f, 0.72f, 0.1f, 0.5f)
                    quadTo(0.3f, 0.28f, 0.5f, 0f)
                    close()
                }
                SPADES -> {
                    moveTo(0.5f, 0f)
                    cubicTo(0.32f, 0.24f, 0f, 0.38f, 0f, 0.62f)
                    cubicTo(0f, 0.86f, 0.3f, 0.9f, 0.46f, 0.72f)
                    quadTo(0.43f, 0.92f, 0.27f, 1f)
                    lineTo(0.73f, 1f)
                    quadTo(0.57f, 0.92f, 0.54f, 0.72f)
                    cubicTo(0.7f, 0.9f, 1f, 0.86f, 1f, 0.62f)
                    cubicTo(1f, 0.38f, 0.68f, 0.24f, 0.5f, 0f)
                    close()
                }
                else -> {
                    addCircle(0.5f, 0.27f, 0.215f, Path.Direction.CW)
                    addCircle(0.255f, 0.6f, 0.215f, Path.Direction.CW)
                    addCircle(0.745f, 0.6f, 0.215f, Path.Direction.CW)
                    addCircle(0.5f, 0.52f, 0.12f, Path.Direction.CW)
                    moveTo(0.46f, 0.6f)
                    quadTo(0.43f, 0.9f, 0.27f, 1f)
                    lineTo(0.73f, 1f)
                    quadTo(0.57f, 0.9f, 0.54f, 0.6f)
                    close()
                }
            }
        }
    }

    private val tmp = Path()
    private val m = Matrix()

    fun draw(canvas: Canvas, suit: Int, cx: Float, cy: Float, size: Float, paint: Paint, flipped: Boolean = false) {
        m.reset()
        m.setScale(size, size)
        m.postTranslate(cx - size / 2, cy - size / 2)
        if (flipped) m.postRotate(180f, cx, cy)
        path(suit).transform(m, tmp)
        canvas.drawPath(tmp, paint)
    }
}

class Theme(val name: String, val feltCenter: Int, val feltEdge: Int)
class CardBack(val base: Int, val light: Int, val pattern: Int)

val THEMES = listOf(
    Theme("emerald", 0xFF2C8C58.toInt(), 0xFF0C3F25.toInt()),
    Theme("ocean", 0xFF2D79A6.toInt(), 0xFF0A2B47.toInt()),
    Theme("plum", 0xFF7552A3.toInt(), 0xFF26173D.toInt()),
    Theme("ember", 0xFF9C4A2E.toInt(), 0xFF3A160C.toInt()),
)

val BACKS = listOf(
    CardBack(0xFF1E3A8A.toInt(), 0xFF3558B8.toInt(), 0),
    CardBack(0xFFA3172A.toInt(), 0xFFD0384A.toInt(), 1),
    CardBack(0xFF16613A.toInt(), 0xFF2E8C57.toInt(), 2),
    CardBack(0xFF3B2A63.toInt(), 0xFF6A51A8.toInt(), 3),
)

private val RANK_LABELS = arrayOf("", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
private const val RED = 0xFFD12B2B.toInt()
private const val BLACK = 0xFF1C1F24.toInt()

/** Pip layout for 2..10 in a normalized grid (x 0..1, y 0..1). */
private val PIPS: Map<Int, List<Pair<Float, Float>>> = mapOf(
    2 to listOf(0.5f to 0f, 0.5f to 1f),
    3 to listOf(0.5f to 0f, 0.5f to 0.5f, 0.5f to 1f),
    4 to listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f),
    5 to listOf(0f to 0f, 1f to 0f, 0.5f to 0.5f, 0f to 1f, 1f to 1f),
    6 to listOf(0f to 0f, 1f to 0f, 0f to 0.5f, 1f to 0.5f, 0f to 1f, 1f to 1f),
    7 to listOf(0f to 0f, 1f to 0f, 0.5f to 0.25f, 0f to 0.5f, 1f to 0.5f, 0f to 1f, 1f to 1f),
    8 to listOf(0f to 0f, 1f to 0f, 0.5f to 0.25f, 0f to 0.5f, 1f to 0.5f, 0.5f to 0.75f, 0f to 1f, 1f to 1f),
    9 to listOf(0f to 0f, 1f to 0f, 0f to 0.333f, 1f to 0.333f, 0.5f to 0.5f, 0f to 0.667f, 1f to 0.667f, 0f to 1f, 1f to 1f),
    10 to listOf(0f to 0f, 1f to 0f, 0.5f to 0.167f, 0f to 0.333f, 1f to 0.333f, 0f to 0.667f, 1f to 0.667f, 0.5f to 0.833f, 0f to 1f, 1f to 1f),
)

/** Renders card faces/backs into cached bitmaps sized for the current layout. */
class CardRenderer {
    var width = 0; private set
    var height = 0; private set
    var radius = 0f; private set
    private val faces = HashMap<Int, Bitmap>()
    private var back: Bitmap? = null
    private var backIndex = 0
    var shadow: Bitmap? = null; private set
    var shadowPad = 0f; private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }

    fun resize(w: Int, h: Int, back: Int) {
        if (w == width && h == height && back == backIndex && this.back != null) return
        if (w != width || h != height) {
            faces.values.forEach { it.recycle() }
            faces.clear()
            shadow?.recycle(); shadow = null
        }
        width = w; height = h
        radius = w * 0.075f
        backIndex = back
        this.back?.recycle(); this.back = null
    }

    fun face(card: Card): Bitmap = faces.getOrPut(card.suit * 16 + card.rank) { renderFace(card) }

    fun back(): Bitmap = back ?: renderBack(BACKS[backIndex]).also { back = it }

    fun shadowBitmap(): Bitmap {
        shadow?.let { return it }
        shadowPad = width * 0.12f
        val bmp = Bitmap.createBitmap((width + shadowPad * 2).toInt(), (height + shadowPad * 2).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 0, 0, 0)
            maskFilter = BlurMaskFilter(shadowPad * 0.6f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(shadowPad, shadowPad, shadowPad + width, shadowPad + height), radius, radius, p)
        shadow = bmp
        return bmp
    }

    fun renderBackPreview(index: Int, w: Int, h: Int): Bitmap {
        val saved = Triple(width, height, radius)
        width = w; height = h; radius = w * 0.075f
        val bmp = renderBack(BACKS[index])
        width = saved.first; height = saved.second; radius = saved.third
        return bmp
    }

    private fun renderFace(card: Card): Bitmap {
        val w = width.toFloat(); val h = height.toFloat()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xFFFFFFFF.toInt(), 0xFFF1F1EC.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, w * 0.008f)
        paint.color = 0xFF8D949C.toInt()
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL

        val color = if (card.isRed) RED else BLACK
        paint.color = color
        text.color = color

        // Top index strip: rank on the left, suit on the right — readable when the card is mostly covered.
        val label = RANK_LABELS[card.rank]
        text.textSize = w * 0.34f
        text.textScaleX = if (label.length > 1) 0.78f else 1f
        c.drawText(label, w * 0.07f, w * 0.31f, text)
        Suits.draw(c, card.suit, w * 0.80f, w * 0.18f, w * 0.24f, paint)
        text.textScaleX = 1f

        val top = h * 0.30f
        val bottom = h * 0.84f
        when {
            card.rank == 1 -> {
                val size = w * (if (card.suit == SPADES) 0.56f else 0.44f)
                Suits.draw(c, card.suit, w / 2, (top + bottom) / 2 + h * 0.02f, size, paint)
            }
            card.rank <= 10 -> {
                val pip = w * 0.19f
                val x0 = w * 0.31f; val x1 = w * 0.69f
                val y0 = top + pip * 0.45f; val y1 = bottom - pip * 0.2f
                for ((px, py) in PIPS.getValue(card.rank)) {
                    Suits.draw(c, card.suit, x0 + (x1 - x0) * px, y0 + (y1 - y0) * py, pip, paint, flipped = py > 0.55f)
                }
            }
            else -> drawCourt(c, card, w, h, top, color)
        }
        return bmp
    }

    private fun drawCourt(c: Canvas, card: Card, w: Float, h: Float, top: Float, color: Int) {
        val frame = RectF(w * 0.16f, top, w * 0.84f, h * 0.9f)
        val tint = when (card.rank) {
            13 -> 0xFFFFF1C9.toInt()
            12 -> 0xFFFDE3EA.toInt()
            else -> 0xFFE2EEFB.toInt()
        }
        paint.color = tint
        c.drawRoundRect(frame, w * 0.05f, w * 0.05f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.02f
        paint.color = color
        c.drawRoundRect(frame, w * 0.05f, w * 0.05f, paint)
        paint.strokeWidth = w * 0.008f
        val inset = w * 0.035f
        c.drawRoundRect(RectF(frame.left + inset, frame.top + inset, frame.right - inset, frame.bottom - inset), w * 0.03f, w * 0.03f, paint)
        paint.style = Paint.Style.FILL

        // Crown / ornament per rank
        val cx = frame.centerX()
        val ornamentY = frame.top + frame.height() * 0.22f
        paint.color = 0xFFE0A526.toInt()
        val o = Path()
        val ow = frame.width() * 0.42f
        val oh = frame.height() * 0.13f
        when (card.rank) {
            13 -> { // crown with three points
                o.moveTo(cx - ow / 2, ornamentY + oh / 2)
                o.lineTo(cx - ow / 2, ornamentY - oh / 2)
                o.lineTo(cx - ow / 4, ornamentY)
                o.lineTo(cx, ornamentY - oh / 1.4f)
                o.lineTo(cx + ow / 4, ornamentY)
                o.lineTo(cx + ow / 2, ornamentY - oh / 2)
                o.lineTo(cx + ow / 2, ornamentY + oh / 2)
                o.close()
            }
            12 -> { // tiara arc
                o.moveTo(cx - ow / 2, ornamentY + oh / 2)
                o.quadTo(cx, ornamentY - oh * 1.2f, cx + ow / 2, ornamentY + oh / 2)
                o.close()
            }
            else -> { // feather / diamond
                o.moveTo(cx, ornamentY - oh / 1.2f)
                o.lineTo(cx + ow / 3, ornamentY + oh / 3)
                o.lineTo(cx, ornamentY + oh / 1.5f)
                o.lineTo(cx - ow / 3, ornamentY + oh / 3)
                o.close()
            }
        }
        c.drawPath(o, paint)

        text.color = color
        text.textAlign = Paint.Align.CENTER
        text.textSize = frame.width() * 0.62f
        c.drawText(RANK_LABELS[card.rank], cx, frame.top + frame.height() * 0.70f, text)
        text.textAlign = Paint.Align.LEFT
        paint.color = color
        Suits.draw(c, card.suit, cx, frame.bottom - frame.height() * 0.13f, frame.width() * 0.22f, paint)
    }

    private fun renderBack(back: CardBack): Bitmap {
        val w = width.toFloat(); val h = height.toFloat()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        c.drawRoundRect(rect, radius, radius, paint)
        val inner = RectF(w * 0.07f, w * 0.07f, w * 0.93f, h - w * 0.07f)
        paint.shader = LinearGradient(0f, 0f, w, h, back.light, back.base, Shader.TileMode.CLAMP)
        c.drawRoundRect(inner, radius * 0.6f, radius * 0.6f, paint)
        paint.shader = null

        c.save()
        val clip = Path().apply { addRoundRect(inner, radius * 0.6f, radius * 0.6f, Path.Direction.CW) }
        c.clipPath(clip)
        paint.color = Color.argb(70, 255, 255, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.012f
        val step = w * 0.14f
        when (back.pattern) {
            0 -> { // lattice
                var x = -h
                while (x < w + h) {
                    c.drawLine(x, 0f, x + h, h, paint); c.drawLine(x + h, 0f, x, h, paint); x += step
                }
            }
            1 -> { // nested diamonds
                paint.style = Paint.Style.FILL
                var y = 0f; var row = 0
                while (y < h + step) {
                    var x = if (row % 2 == 0) 0f else step / 2
                    while (x < w + step) {
                        val d = Path(); d.moveTo(x, y - step * 0.3f); d.lineTo(x + step * 0.22f, y); d.lineTo(x, y + step * 0.3f); d.lineTo(x - step * 0.22f, y); d.close()
                        c.drawPath(d, paint); x += step
                    }
                    y += step * 0.5f; row++
                }
            }
            2 -> { // rings
                var y = 0f; var row = 0
                while (y < h + step) {
                    var x = if (row % 2 == 0) 0f else step / 2
                    while (x < w + step) { c.drawCircle(x, y, step * 0.38f, paint); x += step }
                    y += step * 0.6f; row++
                }
            }
            else -> { // waves
                var y = 0f
                while (y < h + step) {
                    val p = Path(); p.moveTo(0f, y)
                    var x = 0f
                    while (x < w) { p.quadTo(x + step / 4, y - step / 3, x + step / 2, y); p.quadTo(x + step * 3 / 4, y + step / 3, x + step, y); x += step }
                    c.drawPath(p, paint); y += step * 0.45f
                }
            }
        }
        c.restore()

        // Center medallion with a spider-web motif
        paint.style = Paint.Style.FILL
        val cx = w / 2; val cy = h / 2; val r = w * 0.2f
        paint.color = back.base
        c.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.argb(200, 255, 255, 255)
        paint.strokeWidth = w * 0.014f
        c.drawCircle(cx, cy, r, paint)
        paint.strokeWidth = w * 0.008f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            c.drawLine(cx, cy, cx + (r * Math.cos(a)).toFloat(), cy + (r * Math.sin(a)).toFloat(), paint)
        }
        for (k in 1..2) {
            val rr = r * k / 3f
            val web = Path()
            for (i in 0..8) {
                val a = Math.toRadians(i * 45.0)
                val x = cx + (rr * Math.cos(a)).toFloat(); val y = cy + (rr * Math.sin(a)).toFloat()
                if (i == 0) web.moveTo(x, y) else web.lineTo(x, y)
            }
            c.drawPath(web, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.01f
        paint.color = Color.argb(160, 255, 255, 255)
        c.drawRoundRect(inner, radius * 0.6f, radius * 0.6f, paint)
        paint.color = 0xFF8D949C.toInt()
        paint.strokeWidth = maxOf(1f, w * 0.008f)
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
        return bmp
    }
}
