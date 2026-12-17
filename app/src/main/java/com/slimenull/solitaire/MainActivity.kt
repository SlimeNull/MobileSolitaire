package com.slimenull.solitaire

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.slimenull.solitaire.game.CLUBS
import com.slimenull.solitaire.game.CardGame
import com.slimenull.solitaire.game.DIAMONDS
import com.slimenull.solitaire.game.GameType
import com.slimenull.solitaire.game.HEARTS
import com.slimenull.solitaire.game.KlondikeGame
import com.slimenull.solitaire.game.SPADES
import com.slimenull.solitaire.game.SpiderGame
import kotlin.random.Random

class MainActivity : Activity(), GameView.Listener {
    private lateinit var prefs: Prefs
    private lateinit var sound: SoundManager
    private lateinit var gameView: GameView
    private lateinit var hub: FrameLayout
    private lateinit var hubTiles: LinearLayout
    private lateinit var overlayHost: FrameLayout
    private val overlays = ArrayList<Overlay>()
    private val handler = Handler(Looper.getMainLooper())

    private var game: CardGame? = null
    private var hubVisible = true
    private var resumed = false
    private var focused = true
    private var timerArmed = false
    private var runStart = -1L
    private var lastWin: WinInfo? = null

    private class Overlay(val root: View, val panel: View, val cancellable: Boolean)
    private class WinInfo(val type: GameType, val variant: Int, val time: Long, val score: Int, val moves: Int, val bonus: Int, val bestTime: Boolean, val bestScore: Boolean)

    private val dp get() = resources.displayMetrics.density
    private fun Int.dp() = (this * dp).toInt()

    private val ticker = object : Runnable {
        override fun run() {
            if (runStart >= 0) gameView.invalidate()
            handler.postDelayed(this, 500)
        }
    }

    // =====================================================================================
    // Lifecycle
    // =====================================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        sound = SoundManager(this)
        gameView = GameView(this, sound)
        gameView.listener = this
        overlayHost = FrameLayout(this)
        hub = buildHub()
        val root = FrameLayout(this)
        root.addView(gameView, FrameLayout.LayoutParams(-1, -1))
        root.addView(hub, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlayHost, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applySettings()
        enterImmersive()

        root.setOnApplyWindowInsetsListener { _, insets ->
            val c = insets.displayCutout
            val l = c?.safeInsetLeft ?: 0; val t = c?.safeInsetTop ?: 0; val r = c?.safeInsetRight ?: 0; val b = c?.safeInsetBottom ?: 0
            gameView.setSafeInsets(l, t, r, b)
            hub.setPadding(l, t, r, b)
            insets
        }

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val debugGame = when {
            !debuggable -> null
            intent.getBooleanExtra("nearWin", false) -> SpiderGame.nearWin()
            intent.getBooleanExtra("klondikeAuto", false) -> KlondikeGame.debugSolved()
            else -> null
        }
        if (debugGame != null) {
            hub.visibility = View.GONE
            hubVisible = false
            playGame(debugGame, animate = false)
        } else {
            showHub()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        enterImmersive()
        handler.post(ticker)
        updateTimer()
    }

    override fun onPause() {
        resumed = false
        updateTimer()
        handler.removeCallbacks(ticker)
        saveGame()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
        if (hasFocus) enterImmersive()
        updateTimer()
    }

    override fun onDestroy() {
        sound.release()
        super.onDestroy()
    }

    @Deprecated("Pre-API 33 back handling")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        val top = overlays.lastOrNull()
        when {
            top != null && top.cancellable -> closeOverlay()
            top != null -> {}
            !hubVisible -> showHub()
            else -> moveTaskToBack(true)
        }
    }

    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    private fun applySettings() {
        sound.enabled = prefs.sound
        gameView.vibrate = prefs.vibration
        gameView.showHud = prefs.showHud
        gameView.themeIndex = prefs.theme
        gameView.backIndex = prefs.back
        if (::hub.isInitialized) hub.background = hubBackground()
    }

    // =====================================================================================
    // Timer: runs only while a game is on screen, the app is in the foreground and no menu is open.
    // =====================================================================================

    private fun updateTimer() {
        val g = game
        val shouldRun = g != null && !hubVisible && resumed && focused && overlays.isEmpty() && timerArmed && !g.isWon
        val now = SystemClock.elapsedRealtime()
        if (shouldRun && runStart < 0) runStart = now
        if (!shouldRun && runStart >= 0) {
            g?.let { it.elapsedMs += now - runStart }
            runStart = -1
        }
        gameView.invalidate()
    }

    override fun elapsedMs(): Long {
        val g = game ?: return 0
        return g.elapsedMs + if (runStart >= 0) SystemClock.elapsedRealtime() - runStart else 0
    }

    private fun saveGame() {
        val g = game ?: return
        if (g.isWon) { prefs.setSavedGame(g.type, null); return }
        if (runStart >= 0) {
            val now = SystemClock.elapsedRealtime()
            g.elapsedMs += now - runStart
            runStart = now
        }
        prefs.setSavedGame(g.type, g.serialize())
    }

    // =====================================================================================
    // Games
    // =====================================================================================

    private fun gameName(t: GameType) = getString(when (t) {
        GameType.KLONDIKE -> R.string.klondike
        GameType.SPIDER -> R.string.spider
        GameType.FREECELL -> R.string.freecell
        GameType.PYRAMID -> R.string.pyramid
        GameType.TRIPEAKS -> R.string.tripeaks
    })

    private fun gameDesc(t: GameType) = getString(when (t) {
        GameType.KLONDIKE -> R.string.klondike_desc
        GameType.SPIDER -> R.string.spider_desc
        GameType.FREECELL -> R.string.freecell_desc
        GameType.PYRAMID -> R.string.pyramid_desc
        GameType.TRIPEAKS -> R.string.tripeaks_desc
    })

    private fun rulesText(t: GameType) = getString(when (t) {
        GameType.KLONDIKE -> R.string.rules_klondike
        GameType.SPIDER -> R.string.rules_spider
        GameType.FREECELL -> R.string.rules_freecell
        GameType.PYRAMID -> R.string.rules_pyramid
        GameType.TRIPEAKS -> R.string.rules_tripeaks
    })

    private fun variantName(t: GameType, v: Int) = when (t) {
        GameType.KLONDIKE -> getString(if (v == 1) R.string.draw_one else R.string.draw_three)
        GameType.SPIDER -> getString(when (v) { 1 -> R.string.easy; 2 -> R.string.medium; else -> R.string.hard })
        else -> getString(R.string.standard)
    }

    private fun variantSub(t: GameType, v: Int) = when (t) {
        GameType.KLONDIKE -> getString(if (v == 1) R.string.draw_one_sub else R.string.draw_three_sub)
        GameType.SPIDER -> getString(when (v) { 1 -> R.string.one_suit; 2 -> R.string.two_suits; else -> R.string.four_suits })
        else -> ""
    }

    private fun gameTitle(g: CardGame) = when (g.type) {
        GameType.KLONDIKE, GameType.SPIDER -> "${gameName(g.type)} · ${variantName(g.type, g.variant)}"
        GameType.FREECELL -> "${gameName(g.type)} #${g.seed}"
        else -> gameName(g.type)
    }

    private fun loadSaved(t: GameType): CardGame? =
        prefs.savedGame(t)?.let { CardGame.deserialize(it) }?.takeIf { !it.isWon && it.type == t }

    /** Opens a game from the hub: resume the saved one, otherwise pick a mode or start straight away. */
    private fun openGame(t: GameType) {
        val saved = loadSaved(t)
        when {
            saved != null -> { hideHub(); playGame(saved, animate = false) }
            t.variants.size > 1 -> showModePicker(t)
            else -> startNewGame(t, t.variants[0])
        }
    }

    private fun playGame(g: CardGame, animate: Boolean) {
        game = g
        lastWin = null
        timerArmed = false
        runStart = -1
        gameView.title = gameTitle(g)
        gameView.startGame(g, animate)
        saveGame()
        updateTimer()
    }

    private fun startNewGame(t: GameType, variant: Int, seed: Long = randomSeed(t)) {
        abandon(t)
        closeAllOverlays()
        hideHub()
        playGame(CardGame.create(t, variant, seed), animate = true)
    }

    private fun randomSeed(t: GameType) = if (t == GameType.FREECELL) Random.nextLong(1, 1_000_000) else Random.nextLong(1, 1_000_000_000)

    /** A started-but-unfinished game of this type that gets replaced breaks the winning streak. */
    private fun abandon(t: GameType) {
        val current = if (game?.type == t) game else loadSaved(t)
        if (current != null && current.counted && !current.isWon) {
            val key = t.statsKey(current.variant)
            val s = prefs.stats(key)
            s.streak = 0
            prefs.saveStats(key, s)
        }
        prefs.setSavedGame(t, null)
    }

    private fun inProgress(t: GameType): Boolean {
        val g = if (game?.type == t) game else loadSaved(t)
        return g != null && g.counted && !g.isWon
    }

    private fun confirmNew(t: GameType, title: Int, action: () -> Unit) {
        if (!inProgress(t)) { action(); return }
        showConfirm(getString(title), getString(R.string.abandon_msg), action)
    }

    // =====================================================================================
    // GameView callbacks
    // =====================================================================================

    override fun onMenuPressed() = showGameMenu()
    override fun onHomePressed() = showHub()

    override fun onFirstMove() {
        val g = game ?: return
        g.counted = true
        val key = g.type.statsKey(g.variant)
        val s = prefs.stats(key)
        s.played++
        prefs.saveStats(key, s)
    }

    override fun onGameChanged() {
        val g = game ?: return
        if (g.isWon && lastWin == null) recordWin(g)
        saveGame()
    }

    override fun onDealAnimationFinished() {
        timerArmed = true
        updateTimer()
    }

    override fun onGameWon() {
        val info = lastWin ?: return
        showWin(info)
    }

    override fun onNoMoves() = showNoMoves()

    private fun recordWin(g: CardGame) {
        updateTimer()
        val time = elapsedMs()
        val bonus = g.applyWinBonus(time / 1000)
        val key = g.type.statsKey(g.variant)
        val s = prefs.stats(key)
        if (!g.counted) { s.played++; g.counted = true }
        s.won++
        s.streak++
        s.longestStreak = maxOf(s.longestStreak, s.streak)
        s.totalWinTimeMs += time
        val bestTime = s.bestTimeMs == 0L || time < s.bestTimeMs
        val bestScore = g.score > s.bestScore
        if (bestTime) s.bestTimeMs = time
        if (bestScore) s.bestScore = g.score
        prefs.saveStats(key, s)
        lastWin = WinInfo(g.type, g.variant, time, g.score, g.moves, bonus, bestTime, bestScore)
        prefs.setSavedGame(g.type, null)
    }

    // =====================================================================================
    // Hub
    // =====================================================================================

    private fun hubBackground() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(THEMES[prefs.theme].feltCenter, THEMES[prefs.theme].feltEdge))

    private fun buildHub(): FrameLayout {
        val root = FrameLayout(this)
        root.background = hubBackground()
        root.isClickable = true
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(24.dp(), 14.dp(), 24.dp(), 0) }
        header.addView(text(getString(R.string.app_name), 26f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button(getString(R.string.statistics)) { showStats(game?.type ?: GameType.KLONDIKE) }, LinearLayout.LayoutParams(-2, -2))
        header.addView(button(getString(R.string.settings)) { showSettings() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 10.dp() })
        col.addView(header, LinearLayout.LayoutParams(-1, -2))
        col.addView(text(getString(R.string.choose_game), 14f, color = 0xB3FFFFFF.toInt()).apply { setPadding(24.dp(), 2.dp(), 24.dp(), 0) }, LinearLayout.LayoutParams(-1, -2))
        hubTiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(16.dp(), 0, 16.dp(), 0) }
        col.addView(hubTiles, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 10.dp(); bottomMargin = 18.dp() })
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        return root
    }

    private fun refreshHub() {
        hubTiles.removeAllViews()
        for (t in GameType.entries) {
            val saved = loadSaved(t)
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14.dp(), 14.dp(), 14.dp(), 14.dp())
                val shape = GradientDrawable().apply {
                    cornerRadius = 18 * dp
                    colors = intArrayOf(0xE6262E3D.toInt(), 0xE6171C27.toInt())
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    setStroke(1.dp(), 0x40FFFFFF)
                }
                background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
                elevation = 6 * dp
                addView(GameArt(this@MainActivity, t), LinearLayout.LayoutParams(-1, 0, 1f))
                addSpaced(text(gameName(t), 19f, bold = true), 10)
                addView(text(gameDesc(t), 12f, color = 0xB3FFFFFF.toInt()).apply { maxLines = 2 }, LinearLayout.LayoutParams(-1, -2))
                val footer = if (saved != null) "● ${getString(R.string.in_progress)} · ${variantName(t, saved.variant)}" else {
                    val st = t.variants.map { prefs.stats(t.statsKey(it)) }
                    val played = st.sumOf { it.played }; val won = st.sumOf { it.won }
                    getString(R.string.win_rate_short, "${if (played == 0) 0 else won * 100 / played}%")
                }
                addSpaced(text(footer, 12f, bold = saved != null, color = if (saved != null) 0xFFFFC83D.toInt() else 0x99FFFFFF.toInt()), 8)
                isClickable = true
                setOnClickListener { sound.play(Sfx.CLICK); openGame(t) }
            }
            hubTiles.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = 7.dp(); marginEnd = 7.dp() })
        }
    }

    private fun showHub() {
        saveGame()
        closeAllOverlays()
        refreshHub()
        hubVisible = true
        game = null
        timerArmed = false
        runStart = -1
        hub.visibility = View.VISIBLE
        hub.alpha = 0f
        hub.animate().alpha(1f).setDuration(200).start()
        updateTimer()
    }

    private fun hideHub() {
        if (!hubVisible) return
        hubVisible = false
        hub.animate().alpha(0f).setDuration(200).withEndAction { if (!hubVisible) hub.visibility = View.GONE }.start()
        updateTimer()
    }

    /** Small illustration for each game's tile, drawn with simple card shapes. */
    private inner class GameArt(context: Context, val type: GameType) : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val back = BACKS[prefs.back]

        fun card(c: Canvas, x: Float, y: Float, w: Float, faceUp: Boolean, suit: Int = SPADES) {
            val h = w * 1.4f
            val r = w * 0.1f
            paint.style = Paint.Style.FILL
            paint.color = 0x55000000
            c.drawRoundRect(x + w * 0.04f, y + w * 0.06f, x + w * 1.04f, y + h + w * 0.06f, r, r, paint)
            paint.color = if (faceUp) Color.WHITE else back.base
            c.drawRoundRect(x, y, x + w, y + h, r, r, paint)
            if (faceUp) {
                paint.color = if (suit == HEARTS || suit == DIAMONDS) 0xFFD12B2B.toInt() else 0xFF1C1F24.toInt()
                Suits.draw(c, suit, x + w * 0.5f, y + h * 0.27f, w * 0.36f, paint)
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.05f
                paint.color = 0x88FFFFFF.toInt()
                c.drawRoundRect(x + w * 0.1f, y + w * 0.1f, x + w * 0.9f, y + h - w * 0.1f, r * 0.6f, r * 0.6f, paint)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = minOf(height.toFloat(), w * 0.78f)
            canvas.translate(0f, (height - h) / 2)
            val suits = intArrayOf(SPADES, HEARTS, CLUBS, DIAMONDS)
            when (type) {
                GameType.KLONDIKE -> {
                    val cw = minOf(w / 5.2f, h / 2.6f)
                    val x0 = (w - cw * 4.6f) / 2
                    for (i in 0 until 4) {
                        for (k in 0..i) card(canvas, x0 + i * cw * 1.2f, h * 0.08f + k * cw * 0.28f, cw, k == i, suits[(i + k) % 4])
                    }
                }
                GameType.SPIDER -> {
                    val cw = minOf(w / 3.2f, h / 2.3f)
                    for (k in 0 until 5) card(canvas, w / 2 - cw / 2 + (k - 2) * cw * 0.32f, h * 0.06f + k * cw * 0.12f, cw, true, SPADES)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * dp; paint.color = 0x66FFFFFF
                    val cx = w * 0.84f; val cy = h * 0.2f; val rr = h * 0.18f
                    for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); canvas.drawLine(cx, cy, cx + (rr * Math.cos(a)).toFloat(), cy + (rr * Math.sin(a)).toFloat(), paint) }
                    canvas.drawCircle(cx, cy, rr * 0.45f, paint); canvas.drawCircle(cx, cy, rr * 0.8f, paint)
                }
                GameType.FREECELL -> {
                    val cw = minOf(w / 5.2f, h / 2.8f)
                    val x0 = (w - cw * 4.6f) / 2
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * dp; paint.color = 0x88FFFFFF.toInt()
                    for (i in 0 until 4) canvas.drawRoundRect(RectF(x0 + i * cw * 1.2f, h * 0.04f, x0 + i * cw * 1.2f + cw, h * 0.04f + cw * 1.4f), cw * 0.1f, cw * 0.1f, paint)
                    card(canvas, x0 + cw * 1.2f, h * 0.04f, cw, true, HEARTS)
                    for (i in 0 until 4) for (k in 0 until 2) card(canvas, x0 + i * cw * 1.2f, h * 0.04f + cw * 1.6f + k * cw * 0.3f, cw, true, suits[(i + k + 1) % 4])
                }
                GameType.PYRAMID -> {
                    val cw = minOf(w / 5f, h / 2.9f)
                    for (r in 0 until 4) for (c in 0..r) card(canvas, w / 2 - cw / 2 + (c - r / 2f) * cw * 1.08f, h * 0.04f + r * cw * 0.5f, cw, true, suits[(r + c) % 4])
                }
                GameType.TRIPEAKS -> {
                    val cw = minOf(w / 7f, h / 2.4f)
                    val step = cw * 1.06f
                    val x0 = (w - step * 6 - cw) / 2
                    for (p in 0 until 3) {
                        card(canvas, x0 + (2 * p + 0.5f) * step, h * 0.06f, cw, false)
                    }
                    for (i in 0 until 7) card(canvas, x0 + i * step, h * 0.06f + cw * 0.6f, cw, true, suits[i % 4])
                }
            }
        }
    }

    // =====================================================================================
    // Overlay infrastructure
    // =====================================================================================

    private fun showOverlay(panel: View, cancellable: Boolean = true, dim: Int = 0x99000000.toInt()) {
        overlays.lastOrNull()?.root?.visibility = View.GONE
        val root = FrameLayout(this)
        root.setBackgroundColor(dim)
        root.isClickable = true
        root.setOnClickListener { if (cancellable && overlays.lastOrNull()?.root === root) { sound.play(Sfx.CLICK); closeOverlay() } }
        panel.isClickable = true
        root.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        overlayHost.addView(root, FrameLayout.LayoutParams(-1, -1))
        overlays.add(Overlay(root, panel, cancellable))
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(180).start()
        panel.scaleX = 0.9f; panel.scaleY = 0.9f
        panel.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(1.4f)).start()
        updateTimer()
    }

    private fun closeOverlay() {
        val o = overlays.removeLastOrNull() ?: return
        o.root.isClickable = false
        o.root.animate().alpha(0f).setDuration(150).withEndAction { overlayHost.removeView(o.root) }.start()
        o.panel.animate().scaleX(0.94f).scaleY(0.94f).setDuration(150).setInterpolator(DecelerateInterpolator()).start()
        overlays.lastOrNull()?.root?.let { it.visibility = View.VISIBLE; it.alpha = 0f; it.animate().alpha(1f).setDuration(150).start() }
        updateTimer()
    }

    private fun closeAllOverlays() {
        while (overlays.isNotEmpty()) overlayHost.removeView(overlays.removeAt(overlays.size - 1).root)
        updateTimer()
    }

    private fun panelBackground() = GradientDrawable().apply {
        cornerRadius = 22 * dp
        colors = intArrayOf(0xF2283040.toInt(), 0xF21A1F2B.toInt())
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        setStroke(1.dp(), 0x33FFFFFF)
    }

    private fun panel(maxWidthDp: Int? = null): LinearLayout = object : LinearLayout(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            var ws = widthMeasureSpec
            if (maxWidthDp != null) {
                val max = maxWidthDp.dp()
                val mode = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST
                ws = MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(widthMeasureSpec), max), mode)
            }
            super.onMeasure(ws, heightMeasureSpec)
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        background = panelBackground()
        setPadding(24.dp(), 20.dp(), 24.dp(), 20.dp())
        elevation = 16 * dp
    }

    private fun text(s: CharSequence, sizeSp: Float, bold: Boolean = false, color: Int = Color.WHITE): TextView =
        TextView(this).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView = text(label, 15f, bold = true, color = if (primary) 0xFF1D1A10.toInt() else Color.WHITE).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = 44.dp()
        setPadding(18.dp(), 8.dp(), 18.dp(), 8.dp())
        val shape = GradientDrawable().apply {
            cornerRadius = 22 * dp
            if (primary) setColor(0xFFFFC83D.toInt()) else { setColor(0x1FFFFFFF); setStroke(1.dp(), 0x40FFFFFF) }
        }
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
        setOnClickListener { sound.play(Sfx.CLICK); onClick() }
    }

    private fun LinearLayout.addSpaced(v: View, topDp: Int = 10, width: Int = -1) {
        addView(v, LinearLayout.LayoutParams(width, -2).apply { topMargin = topDp.dp() })
    }

    private fun buttonRow(vararg buttons: TextView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = 10.dp() }) }
    }

    /** Row of suit symbols for the mode tiles. */
    private inner class SuitIcons(context: Context, val list: List<Int>) : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 30.dp())
        override fun onDraw(canvas: Canvas) {
            val size = (if (list.size > 2) 20 else 24) * dp
            val step = size * 1.12f
            var x = width / 2f - step * (list.size - 1) / 2
            for (s in list) {
                paint.color = if (s == HEARTS || s == DIAMONDS) 0xFFFF6B6B.toInt() else Color.WHITE
                Suits.draw(canvas, s, x, height / 2f, size, paint)
                x += step
            }
        }
    }

    private fun modeTiles(t: GameType): LinearLayout {
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        t.variants.forEachIndexed { i, v ->
            val st = prefs.stats(t.statsKey(v))
            val icons = when (t) {
                GameType.SPIDER -> when (v) { 1 -> listOf(SPADES); 2 -> listOf(SPADES, HEARTS); else -> listOf(SPADES, HEARTS, CLUBS, DIAMONDS) }
                GameType.KLONDIKE -> if (v == 1) listOf(HEARTS) else listOf(SPADES, HEARTS, CLUBS)
                else -> listOf(SPADES, HEARTS, CLUBS, DIAMONDS)
            }
            val colors = when (i) {
                0 -> intArrayOf(0xFF2E8B57.toInt(), 0xFF1B5E3A.toInt())
                1 -> intArrayOf(0xFF2F6FA8.toInt(), 0xFF1B4170.toInt())
                else -> intArrayOf(0xFF9A3A4A.toInt(), 0xFF5E1F2B.toInt())
            }
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(10.dp(), 14.dp(), 10.dp(), 14.dp())
                val shape = GradientDrawable().apply { cornerRadius = 16 * dp; this.colors = colors; setStroke(1.dp(), 0x40FFFFFF) }
                background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
                addView(SuitIcons(this@MainActivity, icons), LinearLayout.LayoutParams(-1, -2))
                addSpaced(text(variantName(t, v), 17f, bold = true).apply { gravity = Gravity.CENTER }, 8)
                val sub = variantSub(t, v)
                if (sub.isNotEmpty()) addView(text(sub, 12f, color = 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
                addSpaced(text(getString(R.string.win_rate_short, "${st.winRate}%"), 11f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER }, 8)
                val best = if (st.bestTimeMs > 0) GameView.formatTime(st.bestTimeMs) else "—"
                addView(text(getString(R.string.best, best), 11f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
                isClickable = true
                setOnClickListener {
                    sound.play(Sfx.CLICK)
                    confirmNew(t, R.string.abandon_title) { startNewGame(t, v) }
                }
            }
            tiles.addView(tile, LinearLayout.LayoutParams(124.dp(), -2).apply { marginStart = if (i == 0) 0 else 10.dp() })
        }
        return tiles
    }

    // =====================================================================================
    // Screens
    // =====================================================================================

    private fun showModePicker(t: GameType) {
        val p = panel()
        p.addView(text(gameName(t), 22f, bold = true))
        p.addView(text(getString(R.string.choose_mode), 13f, color = 0xB3FFFFFF.toInt()))
        p.addSpaced(modeTiles(t), 14, -2)
        showOverlay(p)
    }

    private fun showGameMenu() {
        if (overlays.isNotEmpty()) return
        val g = game ?: return
        val content = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val p = panel().apply { addView(content) }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(gameName(g.type), 24f, bold = true))
        val sub = listOfNotNull(
            if (g.type.variants.size > 1) "${variantName(g.type, g.variant)} · ${variantSub(g.type, g.variant)}" else null,
            if (g.type == GameType.FREECELL) getString(R.string.deal_no, g.seed.toInt()) else null,
        ).joinToString(" · ")
        if (sub.isNotEmpty()) left.addView(text(sub, 13f, color = 0xB3FFFFFF.toInt()))
        left.addSpaced(button(getString(R.string.resume), primary = true) { closeOverlay() }, 14)
        left.addSpaced(button(getString(R.string.restart)) {
            confirmNew(g.type, R.string.restart_title) { startNewGame(g.type, g.variant, g.seed) }
        }, 8)
        left.addSpaced(button(getString(R.string.how_to_play)) { showRules(g.type) }, 8)
        left.addSpaced(button(getString(R.string.statistics)) { showStats(g.type) }, 8)
        left.addSpaced(button(getString(R.string.settings)) { showSettings() }, 8)
        left.addSpaced(button(getString(R.string.back_home)) { showHub() }, 8)
        content.addView(left, LinearLayout.LayoutParams(210.dp(), -2))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(text(getString(R.string.new_game), 18f, bold = true))
        right.addView(text(getString(R.string.choose_mode), 13f, color = 0xB3FFFFFF.toInt()))
        right.addSpaced(modeTiles(g.type), 12, -2)
        content.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 28.dp() })
        showOverlay(p)
    }

    private fun showConfirm(title: String, message: String, onOk: () -> Unit) {
        val p = panel(380)
        p.addView(text(title, 20f, bold = true))
        p.addSpaced(text(message, 14f, color = 0xCCFFFFFF.toInt()))
        p.addSpaced(buttonRow(
            button(getString(R.string.cancel)) { closeOverlay() },
            button(getString(R.string.ok), primary = true) { closeOverlay(); onOk() },
        ), 20)
        showOverlay(p)
    }

    private fun showStats(initial: GameType) {
        val p = panel()
        var current = initial
        val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title.addView(text(getString(R.string.statistics), 20f, bold = true), LinearLayout.LayoutParams(-2, -2))
        p.addView(title)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val chipViews = HashMap<GameType, TextView>()

        fun render() {
            for ((t, v) in chipViews) {
                v.background = GradientDrawable().apply {
                    cornerRadius = 16 * dp
                    if (t == current) setColor(0xFFFFC83D.toInt()) else { setColor(0x1FFFFFFF); setStroke(1.dp(), 0x40FFFFFF) }
                }
                v.setTextColor(if (t == current) 0xFF1D1A10.toInt() else Color.WHITE)
            }
            table.removeAllViews()
            val variants = current.variants.toList()
            val stats = variants.map { prefs.stats(current.statsKey(it)) }
            val colW = if (variants.size == 1) 110 else 96
            fun row(label: String, values: List<String>, header: Boolean = false) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 4.dp(), 0, 4.dp()) }
                r.addView(text(label, 14f, color = if (header) 0xFFFFC83D.toInt() else 0xCCFFFFFF.toInt(), bold = header), LinearLayout.LayoutParams(170.dp(), -2))
                for (v in values) r.addView(text(v, 14f, bold = true, color = if (header) 0xFFFFC83D.toInt() else Color.WHITE).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(colW.dp(), -2))
                table.addView(r)
            }
            fun t(ms: Long) = if (ms > 0) GameView.formatTime(ms) else "—"
            row("", variants.map { variantName(current, it) }, header = true)
            row(getString(R.string.games_played), stats.map { it.played.toString() })
            row(getString(R.string.games_won), stats.map { it.won.toString() })
            row(getString(R.string.win_rate), stats.map { "${it.winRate}%" })
            row(getString(R.string.best_time), stats.map { t(it.bestTimeMs) })
            row(getString(R.string.average_time), stats.map { t(it.averageWinMs) })
            row(getString(R.string.best_score), stats.map { if (it.bestScore > 0) it.bestScore.toString() else "—" })
            row(getString(R.string.current_streak), stats.map { it.streak.toString() })
            row(getString(R.string.longest_streak), stats.map { it.longestStreak.toString() })
        }

        for (t in GameType.entries) {
            val chip = text(gameName(t), 13f, bold = true).apply {
                setPadding(14.dp(), 6.dp(), 14.dp(), 6.dp())
                setOnClickListener { sound.play(Sfx.CLICK); current = t; render() }
            }
            chipViews[t] = chip
            chips.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 8.dp() })
        }
        p.addSpaced(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, 10)
        p.addSpaced(ScrollView(this).apply { addView(table); isVerticalScrollBarEnabled = false }, 8)
        (p.getChildAt(2).layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        p.addSpaced(buttonRow(
            button(getString(R.string.reset_stats)) {
                showConfirm(getString(R.string.reset_stats), getString(R.string.reset_stats_confirm)) { prefs.resetStats(current); render() }
            },
            button(getString(R.string.close), primary = true) { closeOverlay() },
        ), 12)
        render()
        showOverlay(p)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply {
            width = 560.dp(); height = minOf(resources.displayMetrics.heightPixels - 24.dp(), 430.dp())
        }
    }

    private fun showSettings() {
        val p = panel(560)
        p.addView(text(getString(R.string.settings), 20f, bold = true))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun toggle(label: Int, value: Boolean, set: (Boolean) -> Unit) {
            val sw = Switch(this).apply {
                text = getString(label)
                textSize = 15f
                setTextColor(Color.WHITE)
                isChecked = value
                thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFFFFC83D.toInt(), 0xFFBBBBBB.toInt()))
                trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0x88FFC83D.toInt(), 0x55FFFFFF))
                setOnCheckedChangeListener { _, v -> set(v); applySettings(); sound.play(Sfx.CLICK) }
            }
            body.addSpaced(sw, 6)
        }
        toggle(R.string.sound_effects, prefs.sound) { prefs.sound = it }
        toggle(R.string.vibration, prefs.vibration) { prefs.vibration = it }
        toggle(R.string.show_timer, prefs.showHud) { prefs.showHud = it }

        body.addSpaced(text(getString(R.string.background), 15f, bold = true), 16)
        val themes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val themeViews = ArrayList<View>()
        THEMES.forEachIndexed { i, t ->
            val v = View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.feltCenter, t.feltEdge)).apply {
                    cornerRadius = 10 * dp
                    setStroke(if (i == prefs.theme) 3.dp() else 1.dp(), if (i == prefs.theme) 0xFFFFC83D.toInt() else 0x55FFFFFF)
                }
                setOnClickListener {
                    prefs.theme = i; applySettings(); sound.play(Sfx.CLICK)
                    themeViews.forEachIndexed { k, tv -> (tv.background as GradientDrawable).setStroke(if (k == i) 3.dp() else 1.dp(), if (k == i) 0xFFFFC83D.toInt() else 0x55FFFFFF) }
                }
            }
            themeViews.add(v)
            themes.addView(v, LinearLayout.LayoutParams(64.dp(), 44.dp()).apply { marginEnd = 10.dp() })
        }
        body.addSpaced(themes, 8, -2)

        body.addSpaced(text(getString(R.string.card_back), 15f, bold = true), 16)
        val backs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val backViews = ArrayList<ImageView>()
        val previewRenderer = CardRenderer()
        BACKS.indices.forEach { i ->
            val iv = ImageView(this).apply {
                setImageBitmap(previewRenderer.renderBackPreview(i, 46.dp(), 64.dp()))
                setPadding(3.dp(), 3.dp(), 3.dp(), 3.dp())
                background = GradientDrawable().apply { cornerRadius = 8 * dp; setStroke(3.dp(), if (i == prefs.back) 0xFFFFC83D.toInt() else Color.TRANSPARENT) }
                setOnClickListener {
                    prefs.back = i; applySettings(); sound.play(Sfx.FLIP)
                    backViews.forEachIndexed { k, bv -> (bv.background as GradientDrawable).setStroke(3.dp(), if (k == i) 0xFFFFC83D.toInt() else Color.TRANSPARENT) }
                    if (hubVisible) refreshHub()
                }
            }
            backViews.add(iv)
            backs.addView(iv, LinearLayout.LayoutParams(52.dp(), 70.dp()).apply { marginEnd = 10.dp() })
        }
        body.addSpaced(backs, 8, -2)

        p.addSpaced(ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false }, 8)
        (p.getChildAt(1).layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        p.addSpaced(buttonRow(button(getString(R.string.close), primary = true) { closeOverlay() }), 14)
        showOverlay(p)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply {
            width = 460.dp(); height = minOf(resources.displayMetrics.heightPixels - 40.dp(), 520.dp())
        }
    }

    private fun showRules(t: GameType) {
        val p = panel()
        p.addView(text("${gameName(t)} · ${getString(R.string.how_to_play)}", 20f, bold = true))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(text(rulesText(t), 14f, color = 0xDDFFFFFF.toInt()).apply { setLineSpacing(0f, 1.25f) })
        body.addSpaced(text(getString(R.string.controls_text), 13f, color = 0xFFFFC83D.toInt()).apply { setLineSpacing(0f, 1.2f) }, 14)
        p.addSpaced(ScrollView(this).apply { addView(body) }, 10)
        (p.getChildAt(1).layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        p.addSpaced(buttonRow(button(getString(R.string.close), primary = true) { closeOverlay() }), 14)
        showOverlay(p)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply {
            width = 600.dp(); height = resources.displayMetrics.heightPixels - 40.dp()
        }
    }

    private fun showNoMoves() {
        if (overlays.isNotEmpty() || hubVisible) return
        val g = game ?: return
        val p = panel(440)
        p.addView(text(getString(R.string.no_moves_title), 20f, bold = true))
        p.addSpaced(text(getString(R.string.no_moves_msg), 14f, color = 0xCCFFFFFF.toInt()))
        val undoBtn = button(getString(R.string.undo)) { closeOverlay(); gameView.undo() }
        p.addSpaced(buttonRow(
            button(getString(R.string.keep_playing)) { closeOverlay() },
            undoBtn,
            button(getString(R.string.new_game), primary = true) {
                closeOverlay()
                if (g.type.variants.size > 1) showGameMenu() else startNewGame(g.type, g.variant)
            },
        ), 20)
        if (!g.canUndo) undoBtn.visibility = View.GONE
        showOverlay(p)
    }

    private fun showWin(info: WinInfo) {
        if (overlays.isNotEmpty() || hubVisible) return
        val p = panel(480)
        p.gravity = Gravity.CENTER_HORIZONTAL
        p.addView(text(getString(R.string.you_win), 30f, bold = true, color = 0xFFFFC83D.toInt()).apply { gravity = Gravity.CENTER })
        val mode = if (info.type.variants.size > 1) "${gameName(info.type)} · ${variantName(info.type, info.variant)}" else gameName(info.type)
        p.addView(text(mode, 13f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(label: Int, value: String, record: Boolean) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(text(getString(label), 12f, color = 0xB3FFFFFF.toInt()))
            col.addView(text(value, 24f, bold = true))
            col.addView(text(if (record) getString(R.string.new_record) else " ", 11f, bold = true, color = 0xFFFFC83D.toInt()))
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        stat(R.string.time, GameView.formatTime(info.time), info.bestTime)
        stat(R.string.score, info.score.toString(), info.bestScore)
        stat(R.string.moves, info.moves.toString(), false)
        p.addSpaced(row, 16)
        if (info.bonus > 0) p.addView(text(getString(R.string.time_bonus, info.bonus), 13f, color = 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER })
        p.addSpaced(buttonRow(
            button(getString(R.string.home)) { showHub() },
            button(getString(R.string.new_game), primary = true) { startNewGame(info.type, info.variant) },
        ), 20)
        showOverlay(p, cancellable = false, dim = 0x55000000)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply { width = 440.dp() }
    }
}
