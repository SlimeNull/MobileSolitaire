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

/** Shared "classic table" palette: ivory cards, antique gold trim, deep felt. */
object Palette {
    const val GOLD = 0xFFD9B160.toInt()
    const val GOLD_LIGHT = 0xFFF6E3AE.toInt()
    const val GOLD_DARK = 0xFFA9823A.toInt()
    const val IVORY = 0xFFFAF5E8.toInt()
    const val IVORY_SHADE = 0xFFEEE4CC.toInt()
    /** Card faces: near-white with only a faint warm cast. */
    const val CARD_FACE = 0xFFFFFEFB.toInt()
    const val CARD_FACE_SHADE = 0xFFF3F1EC.toInt()
    const val CARD_EDGE = 0xFFCFC8B8.toInt()
    const val RED = 0xFFBE2338.toInt()
    const val INK = 0xFF19223A.toInt()
    const val MUTED = 0xB3E9DFC4.toInt()
}

/** Blend [a] towards [b] by [t] (0..1), keeping full opacity. */
fun mixColor(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** A table colour scheme; menus, tiles and toasts derive their tints from the felt so everything matches. */
class Theme(val name: String, val feltCenter: Int, val feltEdge: Int) {
    val panelTop = withAlpha(mixColor(feltCenter, 0xFF000000.toInt(), 0.45f), 0xF2)
    val panelBottom = withAlpha(mixColor(feltEdge, 0xFF000000.toInt(), 0.25f), 0xF2)
    val tileTop = withAlpha(mixColor(feltCenter, 0xFF000000.toInt(), 0.35f), 0xCC)
    val tileBottom = withAlpha(mixColor(feltEdge, 0xFF000000.toInt(), 0.2f), 0xCC)
    val toast = mixColor(feltEdge, 0xFF000000.toInt(), 0.3f)
}
class CardBack(val base: Int, val light: Int, val pattern: Int)

val THEMES = listOf(
    Theme("emerald", 0xFF1E5E4C.toInt(), 0xFF071E19.toInt()),
    Theme("ocean", 0xFF1D4D6E.toInt(), 0xFF06172A.toInt()),
    Theme("plum", 0xFF4B2E5E.toInt(), 0xFF170C21.toInt()),
    Theme("ember", 0xFF6B2C22.toInt(), 0xFF1E0905.toInt()),
)

val BACKS = listOf(
    CardBack(0xFF17254A.toInt(), 0xFF2B3F73.toInt(), 0),
    CardBack(0xFF5E1222.toInt(), 0xFF8C2238.toInt(), 1),
    CardBack(0xFF0F3B2F.toInt(), 0xFF1C5C49.toInt(), 2),
    CardBack(0xFF2C1C47.toInt(), 0xFF4A3373.toInt(), 3),
)

private val RANK_LABELS = arrayOf("", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")

fun rankLabel(rank: Int) = RANK_LABELS[rank]

/** Bottom of the full-size corner index, as a fraction of card width (rank baseline plus a small margin). */
const val INDEX_BOTTOM = 0.35f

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
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }

    fun resize(w: Int, h: Int, back: Int) {
        if (w == width && h == height && back == backIndex && this.back != null) return
        if (w != width || h != height) {
            faces.values.forEach { it.recycle() }
            faces.clear()
            blank?.recycle(); blank = null
            shadow?.recycle(); shadow = null
        }
        width = w; height = h
        radius = w * 0.08f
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
            color = Color.argb(120, 0, 0, 0)
            maskFilter = BlurMaskFilter(shadowPad * 0.6f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(shadowPad, shadowPad, shadowPad + width, shadowPad + height), radius, radius, p)
        shadow = bmp
        return bmp
    }

    /** Standalone face for decorative use (home screen fan). */
    fun renderFacePreview(card: Card, w: Int, h: Int): Bitmap {
        val saved = Triple(width, height, radius)
        width = w; height = h; radius = w * 0.08f
        val bmp = renderFace(card)
        width = saved.first; height = saved.second; radius = saved.third
        return bmp
    }

    fun renderBackPreview(index: Int, w: Int, h: Int): Bitmap {
        val saved = Triple(width, height, radius)
        width = w; height = h; radius = w * 0.08f
        val bmp = renderBack(BACKS[index])
        width = saved.first; height = saved.second; radius = saved.third
        return bmp
    }

    private var blank: Bitmap? = null

    /** Card face with no markings — used to repaint the index strip of covered cards pixel-identically. */
    fun blank(): Bitmap = blank?.takeIf { it.width == width && it.height == height } ?: run {
        blank?.recycle()
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { drawBase(Canvas(it)); blank = it }
    }

    private fun drawBase(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, w * 0.3f, h, Palette.CARD_FACE, Palette.CARD_FACE_SHADE, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, w * 0.01f)
        paint.color = Palette.CARD_EDGE
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    /** Height (from the card top) that the full-size corner index occupies. */
    val indexHeight get() = width * INDEX_BOTTOM

    /**
     * Corner index: rank on the left, suit on the right. [scale] 1 is the normal size; smaller values shrink it
     * in place (rank stays anchored to the left edge, suit to the right edge) so a covered card's index lines
     * up exactly with the uncovered one.
     */
    fun drawIndex(c: Canvas, card: Card, scale: Float) {
        val w = width.toFloat()
        val color = if (card.isRed) Palette.RED else Palette.INK
        val label = RANK_LABELS[card.rank]
        text.color = color
        text.textSize = w * 0.36f * scale
        text.textScaleX = if (label.length > 1) 0.8f else 1f
        c.drawText(label, w * 0.08f, w * 0.33f * scale, text)
        text.textScaleX = 1f
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = color
        val size = w * 0.22f * scale
        Suits.draw(c, card.suit, w * 0.91f - size / 2, w * 0.2f * scale, size, paint)
    }

    private fun renderFace(card: Card): Bitmap {
        val w = width.toFloat(); val h = height.toFloat()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawBase(c)
        drawIndex(c, card, 1f)
        val color = if (card.isRed) Palette.RED else Palette.INK
        paint.color = color
        text.color = color

        val top = h * 0.31f
        val bottom = h * 0.86f
        when {
            card.rank == 1 -> {
                val size = w * 0.5f
                val cy = (top + bottom) / 2 + h * 0.02f
                // Ace gets a fine gold ring like an engraved seal.
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.012f
                paint.color = Palette.GOLD
                c.drawCircle(w / 2, cy, size * 0.78f, paint)
                paint.style = Paint.Style.FILL
                paint.color = color
                Suits.draw(c, card.suit, w / 2, cy, size, paint)
            }
            card.rank <= 10 -> {
                val pip = w * 0.19f
                val x0 = w * 0.3f; val x1 = w * 0.7f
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
        val frame = RectF(w * 0.15f, top, w * 0.85f, h * 0.91f)
        val tint = when (card.rank) {
            13 -> 0xFFF8EBC8.toInt()
            12 -> 0xFFF7E2E0.toInt()
            else -> 0xFFE4EAF2.toInt()
        }
        val r = w * 0.04f
        paint.color = tint
        c.drawRoundRect(frame, r, r, paint)
        // Fine lattice inside the frame
        c.save()
        c.clipRect(frame)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.006f
        paint.color = Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))
        val step = w * 0.09f
        var x = frame.left - frame.height()
        while (x < frame.right) {
            c.drawLine(x, frame.bottom, x + frame.height(), frame.top, paint)
            c.drawLine(x, frame.top, x + frame.height(), frame.bottom, paint)
            x += step
        }
        c.restore()
        // Gold double frame
        paint.strokeWidth = w * 0.022f
        paint.color = Palette.GOLD
        c.drawRoundRect(frame, r, r, paint)
        paint.strokeWidth = w * 0.008f
        paint.color = Palette.GOLD_DARK
        val inset = w * 0.04f
        c.drawRoundRect(RectF(frame.left + inset, frame.top + inset, frame.right - inset, frame.bottom - inset), r * 0.7f, r * 0.7f, paint)
        paint.style = Paint.Style.FILL

        // Crown / ornament per rank, mirrored at the bottom like a double-headed court card.
        val cx = frame.centerX()
        fun ornament(y: Float, flip: Boolean) {
            val o = Path()
            val ow = frame.width() * 0.4f
            val oh = frame.height() * 0.1f * (if (flip) -1 else 1)
            when (card.rank) {
                13 -> {
                    o.moveTo(cx - ow / 2, y + oh / 2); o.lineTo(cx - ow / 2, y - oh / 2); o.lineTo(cx - ow / 4, y)
                    o.lineTo(cx, y - oh / 1.3f); o.lineTo(cx + ow / 4, y); o.lineTo(cx + ow / 2, y - oh / 2); o.lineTo(cx + ow / 2, y + oh / 2)
                }
                12 -> { o.moveTo(cx - ow / 2, y + oh / 2); o.quadTo(cx, y - oh * 1.3f, cx + ow / 2, y + oh / 2) }
                else -> { o.moveTo(cx, y - oh / 1.1f); o.lineTo(cx + ow / 3, y + oh / 3); o.lineTo(cx, y + oh / 1.5f); o.lineTo(cx - ow / 3, y + oh / 3) }
            }
            o.close()
            paint.color = Palette.GOLD
            c.drawPath(o, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = w * 0.006f
            paint.color = Palette.GOLD_DARK
            c.drawPath(o, paint)
            paint.style = Paint.Style.FILL
        }
        ornament(frame.top + frame.height() * 0.16f, false)
        ornament(frame.bottom - frame.height() * 0.16f, true)

        text.color = color
        text.textAlign = Paint.Align.CENTER
        text.textSize = frame.width() * 0.6f
        c.drawText(RANK_LABELS[card.rank], cx, frame.centerY() + frame.width() * 0.2f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun renderBack(back: CardBack): Bitmap {
        val w = width.toFloat(); val h = height.toFloat()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, w, h, back.light, back.base, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
        val inner = RectF(w * 0.08f, w * 0.08f, w * 0.92f, h - w * 0.08f)

        c.save()
        val clip = Path().apply { addRoundRect(inner, radius * 0.6f, radius * 0.6f, Path.Direction.CW) }
        c.clipPath(clip)
        paint.color = Color.argb(55, Color.red(Palette.GOLD), Color.green(Palette.GOLD), Color.blue(Palette.GOLD))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.01f
        val step = w * 0.13f
        when (back.pattern) {
            0 -> { // lattice
                var x = -h
                while (x < w + h) { c.drawLine(x, 0f, x + h, h, paint); c.drawLine(x + h, 0f, x, h, paint); x += step }
            }
            1 -> { // diamonds
                paint.style = Paint.Style.FILL
                var y = 0f; var row = 0
                while (y < h + step) {
                    var x = if (row % 2 == 0) 0f else step / 2
                    while (x < w + step) {
                        val d = Path(); d.moveTo(x, y - step * 0.3f); d.lineTo(x + step * 0.2f, y); d.lineTo(x, y + step * 0.3f); d.lineTo(x - step * 0.2f, y); d.close()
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

        // Gold frame lines
        paint.style = Paint.Style.STROKE
        paint.color = Palette.GOLD
        paint.strokeWidth = w * 0.016f
        c.drawRoundRect(inner, radius * 0.6f, radius * 0.6f, paint)
        paint.strokeWidth = w * 0.006f
        val inner2 = RectF(inner.left + w * 0.04f, inner.top + w * 0.04f, inner.right - w * 0.04f, inner.bottom - w * 0.04f)
        c.drawRoundRect(inner2, radius * 0.4f, radius * 0.4f, paint)

        // Centre medallion with a spade
        val cx = w / 2; val cy = h / 2; val r = w * 0.2f
        paint.style = Paint.Style.FILL
        paint.color = back.base
        c.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Palette.GOLD
        paint.strokeWidth = w * 0.014f
        c.drawCircle(cx, cy, r, paint)
        paint.strokeWidth = w * 0.006f
        c.drawCircle(cx, cy, r * 0.82f, paint)
        paint.style = Paint.Style.FILL
        Suits.draw(c, SPADES, cx, cy, r * 0.95f, paint)

        paint.style = Paint.Style.STROKE
        paint.color = Palette.GOLD_DARK
        paint.strokeWidth = maxOf(1f, w * 0.01f)
        c.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
        return bmp
    }
}
