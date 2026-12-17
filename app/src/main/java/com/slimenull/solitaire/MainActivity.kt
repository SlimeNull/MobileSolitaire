package com.slimenull.solitaire

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.slimenull.solitaire.game.CLUBS
import com.slimenull.solitaire.game.DIAMONDS
import com.slimenull.solitaire.game.HEARTS
import com.slimenull.solitaire.game.SPADES
import com.slimenull.solitaire.game.SpiderGame
import kotlin.random.Random

class MainActivity : Activity(), GameView.Listener {
    private lateinit var prefs: Prefs
    private lateinit var sound: SoundManager
    private lateinit var gameView: GameView
    private lateinit var overlayHost: FrameLayout
    private val overlays = ArrayList<Overlay>()
    private val handler = Handler(Looper.getMainLooper())

    private var game: SpiderGame? = null
    private var resumed = false
    private var focused = true
    private var timerArmed = false
    private var runStart = -1L
    private var lastWin: WinInfo? = null

    private class Overlay(val root: View, val panel: View, val cancellable: Boolean)
    private class WinInfo(val time: Long, val score: Int, val moves: Int, val bestTime: Boolean, val bestScore: Boolean, val suits: Int)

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
        val root = FrameLayout(this)
        root.addView(gameView, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlayHost, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applySettings()
        enterImmersive()

        root.setOnApplyWindowInsetsListener { _, insets ->
            val c = insets.displayCutout
            gameView.setSafeInsets(c?.safeInsetLeft ?: 0, c?.safeInsetTop ?: 0, c?.safeInsetRight ?: 0, c?.safeInsetBottom ?: 0)
            insets
        }

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val saved = if (debuggable && intent.getBooleanExtra("nearWin", false)) SpiderGame.nearWin()
        else prefs.savedGame?.let { SpiderGame.deserialize(it) }
        if (saved != null && !saved.isWon) {
            game = saved
            gameView.startGame(saved, animateDeal = false)
        } else {
            showMenu(cancellable = false)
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
            top == null -> showMenu(cancellable = true)
            top.cancellable -> closeOverlay()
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
        gameView.tapToMove = prefs.tapToMove
        gameView.showHud = prefs.showHud
        gameView.themeIndex = prefs.theme
        gameView.backIndex = prefs.back
    }

    // =====================================================================================
    // Timer: runs only while the activity is in the foreground, focused, with no menu open.
    // =====================================================================================

    private fun updateTimer() {
        val g = game
        val shouldRun = g != null && resumed && focused && overlays.isEmpty() && timerArmed && !g.isWon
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
        if (g.isWon) { prefs.savedGame = null; return }
        val running = runStart
        if (running >= 0) { g.elapsedMs += SystemClock.elapsedRealtime() - running; runStart = SystemClock.elapsedRealtime() }
        prefs.savedGame = g.serialize()
    }

    // =====================================================================================
    // GameView callbacks
    // =====================================================================================

    override fun onMenuPressed() = showMenu(cancellable = true)

    override fun onFirstMove() {
        val g = game ?: return
        g.counted = true
        val s = prefs.stats(g.suits)
        s.played++
        prefs.saveStats(g.suits, s)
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

    private fun recordWin(g: SpiderGame) {
        updateTimer()
        val time = elapsedMs()
        val s = prefs.stats(g.suits)
        if (!g.counted) { s.played++; g.counted = true }
        s.won++
        s.streak++
        s.longestStreak = maxOf(s.longestStreak, s.streak)
        s.totalWinTimeMs += time
        val bestTime = s.bestTimeMs == 0L || time < s.bestTimeMs
        val bestScore = g.score > s.bestScore
        if (bestTime) s.bestTimeMs = time
        if (bestScore) s.bestScore = g.score
        prefs.saveStats(g.suits, s)
        lastWin = WinInfo(time, g.score, g.moves, bestTime, bestScore, g.suits)
        prefs.savedGame = null
    }

    private fun abandonCurrent() {
        val g = game ?: return
        if (g.counted && !g.isWon) {
            val s = prefs.stats(g.suits)
            s.streak = 0
            prefs.saveStats(g.suits, s)
        }
    }

    private fun startNewGame(suits: Int, seed: Long = Random.nextLong(1, 1_000_000)) {
        abandonCurrent()
        closeAllOverlays()
        val g = SpiderGame.newGame(suits, seed)
        game = g
        lastWin = null
        timerArmed = false
        runStart = -1
        gameView.startGame(g, animateDeal = true)
        saveGame()
        updateTimer()
    }

    private val inProgress get() = game?.let { it.counted && !it.isWon } == true

    private fun confirmThen(title: Int, action: () -> Unit) {
        if (!inProgress) { action(); return }
        showConfirm(getString(title), getString(R.string.abandon_msg), action)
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
        while (overlays.isNotEmpty()) {
            val o = overlays.removeAt(overlays.size - 1)
            overlayHost.removeView(o.root)
        }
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
        gravity = Gravity.END
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = 10.dp() })
        }
    }

    private fun difficultyName(suits: Int) = getString(when (suits) { 1 -> R.string.easy; 2 -> R.string.medium; else -> R.string.hard })
    private fun suitsName(suits: Int) = getString(when (suits) { 1 -> R.string.one_suit; 2 -> R.string.two_suits; else -> R.string.four_suits })

    /** Little row of suit symbols for the difficulty tiles. */
    private inner class SuitIcons(context: Context, val suits: Int) : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 30.dp())
        override fun onDraw(canvas: Canvas) {
            val list = when (suits) { 1 -> listOf(SPADES); 2 -> listOf(SPADES, HEARTS); else -> listOf(SPADES, HEARTS, CLUBS, DIAMONDS) }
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

    // =====================================================================================
    // Screens
    // =====================================================================================

    private fun showMenu(cancellable: Boolean) {
        if (overlays.isNotEmpty() && cancellable) return
        val g = game
        val content = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val p = panel().apply { addView(content) }

        // Left column: title + actions
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(getString(R.string.app_name), 24f, bold = true))
        if (g != null && !g.isWon) {
            left.addView(text("${difficultyName(g.suits)} · ${suitsName(g.suits)} · ${getString(R.string.deal_no, g.seed.toInt())}", 13f, color = 0xB3FFFFFF.toInt()))
        }
        if (g != null && !g.isWon && cancellable) {
            left.addSpaced(button(getString(R.string.resume), primary = true) { closeOverlay() }, 16)
            left.addSpaced(button(getString(R.string.restart)) {
                confirmThen(R.string.restart_title) { startNewGame(g.suits, g.seed) }
            })
        }
        left.addSpaced(button(getString(R.string.statistics)) { showStats() }, if (g != null && !g.isWon && cancellable) 10 else 16)
        left.addSpaced(button(getString(R.string.settings)) { showSettings() })
        left.addSpaced(button(getString(R.string.how_to_play)) { showRules() })
        content.addView(left, LinearLayout.LayoutParams(200.dp(), -2))

        // Right column: new game difficulty tiles
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(text(getString(R.string.new_game), 18f, bold = true))
        right.addView(text(getString(R.string.choose_difficulty), 13f, color = 0xB3FFFFFF.toInt()))
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (suits in listOf(1, 2, 4)) {
            val st = prefs.stats(suits)
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(10.dp(), 14.dp(), 10.dp(), 14.dp())
                val shape = GradientDrawable().apply {
                    cornerRadius = 16 * dp
                    colors = when (suits) {
                        1 -> intArrayOf(0xFF2E8B57.toInt(), 0xFF1B5E3A.toInt())
                        2 -> intArrayOf(0xFF2F6FA8.toInt(), 0xFF1B4170.toInt())
                        else -> intArrayOf(0xFF9A3A4A.toInt(), 0xFF5E1F2B.toInt())
                    }
                    setStroke(1.dp(), 0x40FFFFFF)
                }
                background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
                addView(SuitIcons(this@MainActivity, suits), LinearLayout.LayoutParams(-1, -2))
                addSpaced(text(difficultyName(suits), 17f, bold = true).apply { gravity = Gravity.CENTER }, 8)
                addView(text(suitsName(suits), 12f, color = 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
                addSpaced(text(getString(R.string.win_rate_short, "${st.winRate}%"), 11f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER }, 8)
                val best = if (st.bestTimeMs > 0) GameView.formatTime(st.bestTimeMs) else "—"
                addView(text(getString(R.string.best, best), 11f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
                isClickable = true
                setOnClickListener {
                    sound.play(Sfx.CLICK)
                    confirmThen(R.string.abandon_title) { startNewGame(suits) }
                }
            }
            tiles.addView(tile, LinearLayout.LayoutParams(118.dp(), -2).apply { marginStart = if (suits == 1) 0 else 10.dp() })
        }
        right.addSpaced(tiles, 12, -2)
        content.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 28.dp() })
        showOverlay(p, cancellable)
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

    private fun showStats() {
        val p = panel()
        p.addView(text(getString(R.string.statistics), 20f, bold = true))
        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val stats = listOf(1, 2, 4).map { prefs.stats(it) }
        fun row(label: String, values: List<String>, header: Boolean = false) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 5.dp(), 0, 5.dp()) }
            r.addView(text(label, 14f, color = if (header) 0xFFFFC83D.toInt() else 0xCCFFFFFF.toInt(), bold = header), LinearLayout.LayoutParams(170.dp(), -2))
            for (v in values) r.addView(text(v, 14f, bold = true, color = if (header) 0xFFFFC83D.toInt() else Color.WHITE).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(90.dp(), -2))
            table.addView(r)
        }
        fun t(ms: Long) = if (ms > 0) GameView.formatTime(ms) else "—"
        row("", listOf(1, 2, 4).map { difficultyName(it) }, header = true)
        row(getString(R.string.games_played), stats.map { it.played.toString() })
        row(getString(R.string.games_won), stats.map { it.won.toString() })
        row(getString(R.string.win_rate), stats.map { "${it.winRate}%" })
        row(getString(R.string.best_time), stats.map { t(it.bestTimeMs) })
        row(getString(R.string.average_time), stats.map { t(it.averageWinMs) })
        row(getString(R.string.best_score), stats.map { if (it.bestScore > 0) it.bestScore.toString() else "—" })
        row(getString(R.string.current_streak), stats.map { it.streak.toString() })
        row(getString(R.string.longest_streak), stats.map { it.longestStreak.toString() })
        p.addSpaced(ScrollView(this).apply { addView(table); isVerticalScrollBarEnabled = false }, 8)
        p.addSpaced(buttonRow(
            button(getString(R.string.reset_stats)) {
                showConfirm(getString(R.string.reset_stats), getString(R.string.reset_stats_confirm)) {
                    prefs.resetStats(); closeOverlay(); showStats()
                }
            },
            button(getString(R.string.close), primary = true) { closeOverlay() },
        ), 14)
        showOverlay(p)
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
        toggle(R.string.tap_to_move, prefs.tapToMove) { prefs.tapToMove = it }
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

    private fun showRules() {
        val p = panel()
        p.addView(text(getString(R.string.how_to_play), 20f, bold = true))
        p.addSpaced(ScrollView(this).apply {
            addView(text(getString(R.string.rules_text), 14f, color = 0xDDFFFFFF.toInt()).apply { setLineSpacing(0f, 1.25f) })
        }, 10)
        (p.getChildAt(1).layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        p.addSpaced(buttonRow(button(getString(R.string.close), primary = true) { closeOverlay() }), 14)
        showOverlay(p)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply {
            width = 560.dp(); height = resources.displayMetrics.heightPixels - 40.dp()
        }
    }

    private fun showNoMoves() {
        if (overlays.isNotEmpty()) return
        val g = game ?: return
        val p = panel(420)
        p.addView(text(getString(R.string.no_moves_title), 20f, bold = true))
        p.addSpaced(text(getString(R.string.no_moves_msg), 14f, color = 0xCCFFFFFF.toInt()))
        p.addSpaced(buttonRow(
            button(getString(R.string.keep_playing)) { closeOverlay() },
            button(getString(R.string.undo)) { closeOverlay(); gameView.undo() },
            button(getString(R.string.new_game), primary = true) { closeOverlay(); showMenu(cancellable = true) },
        ), 20)
        if (!g.canUndo) (p.getChildAt(2) as LinearLayout).getChildAt(1).visibility = View.GONE
        showOverlay(p)
    }

    private fun showWin(info: WinInfo) {
        if (overlays.isNotEmpty()) return
        val p = panel(460)
        p.gravity = Gravity.CENTER_HORIZONTAL
        p.addView(text(getString(R.string.you_win), 30f, bold = true, color = 0xFFFFC83D.toInt()).apply { gravity = Gravity.CENTER })
        p.addView(text("${difficultyName(info.suits)} · ${suitsName(info.suits)}", 13f, color = 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER })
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
        p.addSpaced(buttonRow(
            button(getString(R.string.menu)) { closeOverlay(); showMenu(cancellable = false) },
            button(getString(R.string.new_game), primary = true) { startNewGame(info.suits) },
        ), 20)
        showOverlay(p, cancellable = false, dim = 0x55000000)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply { width = 440.dp() }
    }
}
