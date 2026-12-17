package com.slimenull.solitaire

import android.graphics.RectF
import com.slimenull.solitaire.game.BoardGame
import com.slimenull.solitaire.game.CardGame
import com.slimenull.solitaire.game.FreeCellGame
import com.slimenull.solitaire.game.KlondikeGame
import com.slimenull.solitaire.game.PyramidGame
import com.slimenull.solitaire.game.SpiderGame
import com.slimenull.solitaire.game.TriPeaksGame
import kotlin.math.min

/** How the cards of a pile are spread out. */
enum class Fan {
    /** All cards on the same spot. */
    STACK,
    /** Cascading downwards, compressing to fit above [PileGeom.limitBottom]. */
    DOWN,
    /** Only the last [PileGeom.visible] cards are spread by (dx, dy). */
    WASTE,
    /** Every [PileGeom.group] cards step by (dx, dy) — Spider's deal stacks, TriPeaks' stock. */
    ROW,
}

enum class SlotStyle { NONE, PLAIN, FOUNDATION, STOCK, CELL, FIRST_EMPTY }

class PileGeom(
    var x: Float = 0f,
    var y: Float = 0f,
    var fan: Fan = Fan.STACK,
    var slot: SlotStyle = SlotStyle.PLAIN,
    var dx: Float = 0f,
    var dy: Float = 0f,
    var visible: Int = 1,
    var group: Int = 1,
    var limitBottom: Float = 0f,
)

class Layout(val cw: Float, val ch: Float, val geoms: List<PileGeom>)

/** Landscape table layouts for each game, filling [area] (the space below the top bar). */
object Layouts {
    private const val GAP = 0.09f

    fun compute(g: CardGame, area: RectF): Layout = when (g) {
        is SpiderGame -> spider(g, area)
        is KlondikeGame -> klondike(g, area)
        is FreeCellGame -> freeCell(g, area)
        is PyramidGame -> board(g, area)
        is TriPeaksGame -> board(g, area)
        else -> error("unknown game")
    }

    private fun geoms(g: CardGame) = List(g.piles.size) { PileGeom() }

    private fun spider(g: SpiderGame, a: RectF): Layout {
        val cw = min(a.width() / (10 + 11 * GAP), a.height() / (1.4f * 3.4f))
        val ch = cw * 1.4f; val gap = cw * GAP
        val x0 = a.left + (a.width() - (10 * cw + 9 * gap)) / 2
        val out = geoms(g)
        val bottomY = a.bottom - ch
        // Completed runs overlap along the bottom-left; the stock sits in the bottom-right corner.
        val foundStep = cw * 0.28f
        g.foundations.forEachIndexed { k, p -> out[p.id].apply { x = x0 + k * foundStep; y = bottomY; slot = SlotStyle.FIRST_EMPTY } }
        val stockX = x0 + 9 * (cw + gap)
        out[g.stockPile.id].apply { x = stockX; y = bottomY; fan = Fan.ROW; dx = -cw * 0.2f; group = 10; slot = SlotStyle.NONE }
        val foundRight = x0 + 7 * foundStep + cw
        val stockLeft = stockX - 4 * cw * 0.2f
        g.tableau.forEachIndexed { i, p ->
            val px = x0 + i * (cw + gap)
            val overlaps = px < foundRight || px + cw > stockLeft
            out[p.id].apply { x = px; y = a.top; fan = Fan.DOWN; limitBottom = if (overlaps) bottomY - gap else a.bottom }
        }
        return Layout(cw, ch, out)
    }

    private fun klondike(g: KlondikeGame, a: RectF): Layout {
        // [foundations 2x2] [7 columns] [stock over waste]
        val cw = min(a.width() / (10 + 11 * GAP), a.height() / (1.4f * 3.3f))
        val ch = cw * 1.4f; val gap = cw * GAP
        val width = 10 * cw + 11 * gap
        val x0 = a.left + (a.width() - width) / 2
        val out = geoms(g)
        g.foundations.forEachIndexed { k, p ->
            out[p.id].apply { x = x0 + (k % 2) * (cw + gap); y = a.top + (k / 2) * (ch + gap); slot = SlotStyle.FOUNDATION }
        }
        val tx = x0 + 2 * (cw + gap) + gap
        g.tableau.forEachIndexed { i, p -> out[p.id].apply { x = tx + i * (cw + gap); y = a.top; fan = Fan.DOWN; limitBottom = a.bottom } }
        val sx = tx + 7 * (cw + gap) + gap
        out[g.stockPile.id].apply { x = sx; y = a.top; slot = SlotStyle.STOCK }
        out[g.waste.id].apply { x = sx; y = a.top + ch + gap; fan = Fan.WASTE; visible = g.variant; dy = ch * 0.19f; slot = SlotStyle.NONE }
        return Layout(cw, ch, out)
    }

    private fun freeCell(g: FreeCellGame, a: RectF): Layout {
        // [cells 2x2] [8 columns] [foundations 2x2]
        val cw = min(a.width() / (12 + 13 * GAP), a.height() / (1.4f * 3.3f))
        val ch = cw * 1.4f; val gap = cw * GAP
        val width = 12 * cw + 13 * gap
        val x0 = a.left + (a.width() - width) / 2
        val out = geoms(g)
        g.cells.forEachIndexed { k, p -> out[p.id].apply { x = x0 + (k % 2) * (cw + gap); y = a.top + (k / 2) * (ch + gap); slot = SlotStyle.CELL } }
        val tx = x0 + 2 * (cw + gap) + gap
        g.tableau.forEachIndexed { i, p -> out[p.id].apply { x = tx + i * (cw + gap); y = a.top; fan = Fan.DOWN; limitBottom = a.bottom } }
        val fx = tx + 8 * (cw + gap) + gap
        g.foundations.forEachIndexed { k, p -> out[p.id].apply { x = fx + (k % 2) * (cw + gap); y = a.top + (k / 2) * (ch + gap); slot = SlotStyle.FOUNDATION } }
        return Layout(cw, ch, out)
    }

    private fun board(g: BoardGame, a: RectF): Layout {
        val shape = g.shape
        val cols = shape.xs.max() + 1f
        val rows = shape.rows.max() + 1
        val boardH = 1f + (rows - 1) * 0.5f // in card heights
        val out = geoms(g)
        if (g is PyramidGame) {
            // [discard] [pyramid] [stock / waste]
            val cw = min(a.width() / (cols + 2 + (cols + 3) * GAP + 2 * GAP), a.height() / (1.4f * boardH + 0.15f))
            val ch = cw * 1.4f; val gap = cw * GAP
            val step = cw + gap
            val width = (cols + 2) * step + 2 * gap
            val x0 = a.left + (a.width() - width) / 2
            val top = a.top + (a.height() - boardH * ch) / 2
            val bx = x0 + step + gap
            g.board.forEachIndexed { i, p -> out[p.id].apply { x = bx + shape.xs[i] * step; y = top + shape.rows[i] * ch * 0.5f; slot = SlotStyle.NONE } }
            out[g.discard.id].apply { x = x0; y = top; slot = SlotStyle.PLAIN }
            val sx = bx + cols * step + gap
            out[g.stockPile.id].apply { x = sx; y = top; slot = SlotStyle.STOCK }
            out[g.waste.id].apply { x = sx; y = top + ch + gap; slot = SlotStyle.PLAIN }
            return Layout(cw, ch, out)
        }
        // TriPeaks: peaks on top, stock and waste centred underneath.
        val totalH = boardH + 0.25f + 1f
        val cw = min(a.width() / (cols + (cols + 1) * GAP), a.height() / (1.4f * totalH))
        val ch = cw * 1.4f; val gap = cw * GAP
        val step = cw + gap
        val x0 = a.left + (a.width() - cols * step + gap) / 2
        val top = a.top + (a.height() - totalH * ch) / 2
        g.board.forEachIndexed { i, p -> out[p.id].apply { x = x0 + shape.xs[i] * step; y = top + shape.rows[i] * ch * 0.5f; slot = SlotStyle.NONE } }
        val rowY = top + (boardH + 0.25f) * ch
        val cx = a.centerX()
        val stockDx = cw * 0.11f
        out[g.stockPile.id].apply { x = cx - gap - cw - 22 * stockDx; y = rowY; fan = Fan.ROW; dx = stockDx; group = 1; slot = SlotStyle.NONE }
        out[g.waste.id].apply { x = cx + gap; y = rowY; slot = SlotStyle.PLAIN }
        return Layout(cw, ch, out)
    }
}
