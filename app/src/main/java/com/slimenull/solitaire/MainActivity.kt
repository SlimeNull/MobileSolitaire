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
            val rects = c?.boundingRects ?: emptyList()
            gameView.setCutouts(rects, c?.safeInsetTop ?: 0, c?.safeInsetBottom ?: 0)
            // The home backdrop runs edge to edge; only its content column keeps clear of a left-side hole.
            val w = resources.displayMetrics.widthPixels
            val holeLeft = rects.filter { !it.isEmpty && it.right < w / 2 }.maxOfOrNull { it.right } ?: 0
            hubContent.setPadding(maxOf(36.dp(), holeLeft + 12.dp()), hubContent.paddingTop, hubContent.paddingRight, hubContent.paddingBottom)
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
            intent.getBooleanExtra("spiderRun", false) -> SpiderGame.runTest()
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
        if (::backdrop.isInitialized) {
            backdrop.themeIndex = prefs.theme
            applyThemeToUi()
        }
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

    private fun gameSubtitle(g: CardGame) = when (g.type) {
        GameType.KLONDIKE, GameType.SPIDER -> "${variantSub(g.type, g.variant)} · ${variantName(g.type, g.variant)}"
        GameType.FREECELL -> getString(R.string.deal_no, g.seed.toInt())
        else -> getString(R.string.standard)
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
        gameView.title = gameName(g.type)
        gameView.subtitle = gameSubtitle(g)
        prefs.lastType = g.type.name
        gameView.startGame(g, animate)
        saveGame()
        updateTimer()
    }

    private fun startNewGame(t: GameType, variant: Int, seed: Long = DealBook.pick(this, prefs, t, variant)) {
        abandon(t)
        closeAllOverlays()
        hideHub()
        playGame(CardGame.create(t, variant, seed), animate = true)
    }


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

    private lateinit var backdrop: HubBackdrop
    private lateinit var hubContent: LinearLayout
    private lateinit var continueBtn: TextView

    /** Serif title filled with a vertical gold gradient over a pre-blurred gold glow. */
    private inner class GoldTitle(context: Context) : TextView(context) {
        private var glow: android.graphics.Bitmap? = null

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val top = totalPaddingTop.toFloat(); val bottom = (h - totalPaddingBottom).toFloat()
            paint.shader = android.graphics.LinearGradient(0f, top, 0f, bottom,
                intArrayOf(0xFFFFF4CC.toInt(), 0xFFF0CB6A.toInt(), 0xFFB98230.toInt()), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
            glow?.recycle()
            if (w <= 0 || h <= 0) return
            // Blur on a software bitmap so the glow fades to full transparency (no box edges).
            glow = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
                val p = android.text.TextPaint(paint).apply {
                    shader = null
                    color = withAlpha(Palette.GOLD, 150)
                    maskFilter = android.graphics.BlurMaskFilter(16 * dp, android.graphics.BlurMaskFilter.Blur.NORMAL)
                }
                post {
                    val l = layout ?: return@post
                    android.graphics.Canvas(bmp).drawText(text.toString(), totalPaddingLeft + l.getLineLeft(0), totalPaddingTop + l.getLineBaseline(0).toFloat(), p)
                    invalidate()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            glow?.let { canvas.drawBitmap(it, 0f, 0f, null) }
            super.onDraw(canvas)
        }
    }

    private fun smallCaps(s: String, sizeSp: Float, color: Int = Palette.GOLD, spacing: Float = 0.28f) =
        text(s.uppercase(), sizeSp, bold = true, color = color).apply { letterSpacing = spacing }

    private fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    private fun buildHub(): FrameLayout {
        val root = FrameLayout(this)
        root.isClickable = true
        backdrop = HubBackdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36.dp(), 16.dp(), 0, 14.dp()); clipToPadding = false; clipChildren = false }
        hubContent = col
        col.addView(smallCaps("♠  " + getString(R.string.brand), 10f, spacing = 0.32f))
        col.addView(GoldTitle(this).apply {
            text = getString(R.string.hub_title)
            textSize = 50f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            includeFontPadding = false
            setPadding(28.dp(), 26.dp(), 28.dp(), 22.dp())
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (-28).dp(); topMargin = (-22).dp(); bottomMargin = (-20).dp() })
        col.addView(smallCaps(getString(R.string.hub_collection), 12f, spacing = 0.6f))
        col.addSpaced(text(getString(R.string.hub_tagline), 13f, color = Palette.MUTED), 6, -2)
        col.addSpaced(smallCaps(getString(R.string.select_game), 10f), 14, -2)
        hubTiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        col.addView(hubTiles, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 8.dp() })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        continueBtn = button("", primary = true) {
            prefs.lastType?.let { name -> GameType.entries.firstOrNull { it.name == name }?.let { openGame(it) } }
        }.apply { setPadding(26.dp(), 8.dp(), 26.dp(), 8.dp()) }
        actions.addView(continueBtn, LinearLayout.LayoutParams(-2, 46.dp()).apply { marginEnd = 10.dp() })
        // Secondary buttons share whatever width is left; their labels shrink rather than get cut off.
        fun secondary(label: Int, action: () -> Unit) = button(getString(label), onClick = action).apply {
            setPadding(10.dp(), 6.dp(), 10.dp(), 6.dp())
            setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        actions.addView(secondary(R.string.statistics) { showStats(lastPlayedType()) }, LinearLayout.LayoutParams(0, 42.dp(), 1f).apply { marginEnd = 8.dp() })
        actions.addView(secondary(R.string.settings) { showSettings() }, LinearLayout.LayoutParams(0, 42.dp(), 1f).apply { marginEnd = 8.dp() })
        actions.addView(secondary(R.string.how_to_play) { showRules(lastPlayedType()) }, LinearLayout.LayoutParams(0, 42.dp(), 1f))
        col.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14.dp() })
        root.addView(col, FrameLayout.LayoutParams(-2, -1))
        // Content takes the left ~62% so it never runs into the card fan on narrower screens.
        root.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val target = ((r - l - v.paddingLeft - v.paddingRight) * 0.62f).toInt()
            val lp = col.layoutParams
            if (lp.width != target) { lp.width = target; col.post { col.layoutParams = lp } }
        }
        return root
    }

    private fun lastPlayedType() = prefs.lastType?.let { n -> GameType.entries.firstOrNull { it.name == n } } ?: GameType.KLONDIKE

    private fun suitsFor(t: GameType) = when (t) {
        GameType.KLONDIKE -> listOf(HEARTS, SPADES)
        GameType.SPIDER -> listOf(SPADES)
        GameType.FREECELL -> listOf(DIAMONDS, CLUBS)
        GameType.PYRAMID -> listOf(SPADES, HEARTS, CLUBS)
        GameType.TRIPEAKS -> listOf(CLUBS, DIAMONDS)
    }

    private val theme get() = THEMES[prefs.theme]

    private fun glassTile(highlight: Boolean) = GradientDrawable().apply {
        cornerRadius = 14 * dp
        colors = intArrayOf(theme.tileTop, theme.tileBottom)
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        if (highlight) setStroke((1.5f * dp).toInt(), Palette.GOLD) else setStroke(1.dp(), withAlpha(Palette.GOLD, 70))
    }

    private fun glass(v: View, highlight: Boolean) {
        v.tag = if (highlight) TAG_GLASS_ON else TAG_GLASS
        v.background = RippleDrawable(ColorStateList.valueOf(withAlpha(Palette.GOLD, 60)), glassTile(highlight), null)
    }

    /** Re-tints every themed surface currently on screen after the background colour changes. */
    private fun applyThemeToUi() {
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(theme.feltEdge))
        fun walk(v: View) {
            when (v.tag) {
                TAG_PANEL -> v.background = panelBackground()
                TAG_GLASS -> glass(v, false)
                TAG_GLASS_ON -> glass(v, true)
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(overlayHost)
        walk(hub)
    }

    private fun refreshHub() {
        hubTiles.removeAllViews()
        for ((i, t) in GameType.entries.withIndex()) {
            val saved = loadSaved(t)
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(10.dp(), 10.dp(), 10.dp(), 10.dp())
                glass(this, saved != null)
                addView(SuitIcons(this@MainActivity, suitsFor(t), alignEnd = true, sizeDp = 14), LinearLayout.LayoutParams(-1, -2))
                addView(text(gameName(t), 17f, bold = true, color = Palette.IVORY).apply {
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }, LinearLayout.LayoutParams(-1, 24.dp()).apply { topMargin = 2.dp() })
                val sub = if (saved != null) {
                    if (t.variants.size > 1) variantName(t, saved.variant) else getString(R.string.in_progress)
                } else {
                    val st = t.variants.map { prefs.stats(t.statsKey(it)) }
                    val played = st.sumOf { it.played }; val won = st.sumOf { it.won }
                    if (played == 0) getString(R.string.no_record) else getString(R.string.win_rate_short, "${won * 100 / played}%")
                }
                addView(smallCaps(sub, 8.5f, spacing = 0.16f).apply { maxLines = 1 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 2.dp() })
                addView(View(this@MainActivity), LinearLayout.LayoutParams(1, 0, 1f))
                addView(if (saved != null) smallCaps("● " + getString(R.string.saved), 8.5f, color = Palette.GOLD_LIGHT, spacing = 0.2f)
                    else text(gameDesc(t), 10.5f, color = Palette.MUTED).apply { maxLines = 4; setLineSpacing(0f, 1.08f) }, LinearLayout.LayoutParams(-1, -2))
                isClickable = true
                setOnClickListener { sound.play(Sfx.CLICK); openGame(t) }
            }
            pressable(tile)
            hubTiles.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = 8.dp() })
        }
        val last = prefs.lastType?.let { n -> GameType.entries.firstOrNull { it.name == n } }
        if (last != null && loadSaved(last) != null) {
            continueBtn.visibility = View.VISIBLE
            continueBtn.text = "›  " + getString(R.string.continue_game).uppercase() + " · " + gameName(last)
        } else continueBtn.visibility = View.GONE
        silence(hub)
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
        hub.animate().alpha(1f).setDuration(220).start()
        backdrop.invalidate()
        // Staggered entrance: header first, then each tile slides up.
        for (i in 0 until hubContent.childCount) {
            val v = hubContent.getChildAt(i)
            v.alpha = 0f; v.translationY = 14 * dp
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(380).setInterpolator(DecelerateInterpolator()).start()
        }
        for (i in 0 until hubTiles.childCount) {
            val v = hubTiles.getChildAt(i)
            v.alpha = 0f; v.translationY = 26 * dp
            v.animate().alpha(1f).translationY(0f).setStartDelay(300L + 70L * i).setDuration(420).setInterpolator(DecelerateInterpolator()).start()
        }
        updateTimer()
    }

    private fun hideHub() {
        if (!hubVisible) return
        hubVisible = false
        hub.animate().alpha(0f).setDuration(200).withEndAction { if (!hubVisible) hub.visibility = View.GONE }.start()
        updateTimer()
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
        silence(root)
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(180).start()
        panel.scaleX = 0.9f; panel.scaleY = 0.9f
        // Once measured, shrink panels that would not fit (small or zoomed displays) instead of filling the screen.
        panel.post {
            val maxW = root.width * 0.94f; val maxH = root.height * 0.92f
            val fit = minOf(1f, maxW / panel.width.coerceAtLeast(1), maxH / panel.height.coerceAtLeast(1))
            panel.animate().scaleX(fit).scaleY(fit).setDuration(320).setInterpolator(OvershootInterpolator(1.4f)).start()
        }
        updateTimer()
    }

    /** Turns off the framework click sound on every view; the game plays its own sounds. */
    private fun silence(v: View) {
        v.isSoundEffectsEnabled = false
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) silence(v.getChildAt(i))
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
        cornerRadius = 20 * dp
        colors = intArrayOf(theme.panelTop, theme.panelBottom)
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        setStroke(1.dp(), withAlpha(Palette.GOLD, 120))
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
        tag = TAG_PANEL
        setPadding(24.dp(), 20.dp(), 24.dp(), 20.dp())
        elevation = 16 * dp
    }

    /** Large bold text is set in serif for the classic look; body text stays sans. */
    private fun text(s: CharSequence, sizeSp: Float, bold: Boolean = false, color: Int = Palette.IVORY): TextView =
        TextView(this).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            typeface = when {
                bold && sizeSp >= 16f -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
                bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        text(label, 13f, bold = true, color = if (primary) 0xFF2A2010.toInt() else Palette.IVORY).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            minHeight = 42.dp()
            letterSpacing = 0.06f
            setPadding(18.dp(), 8.dp(), 18.dp(), 8.dp())
            val shape = GradientDrawable().apply {
                cornerRadius = 24 * dp
                if (primary) {
                    colors = intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD)
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                } else { setColor(0x26000000); setStroke(1.dp(), withAlpha(Palette.GOLD, 140)) }
            }
            background = RippleDrawable(ColorStateList.valueOf(withAlpha(Palette.GOLD_LIGHT, 80)), shape, null)
            setOnClickListener { sound.play(Sfx.CLICK); onClick() }
        }

    private fun LinearLayout.addSpaced(v: View, topDp: Int = 10, width: Int = -1) {
        addView(v, LinearLayout.LayoutParams(width, -2).apply { topMargin = topDp.dp() })
    }

    private fun buttonRow(vararg buttons: TextView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = 10.dp() }) }
    }

    /** Row of suit symbols. */
    private inner class SuitIcons(context: Context, val list: List<Int>, val alignEnd: Boolean = false, val sizeDp: Int = 22) : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((sizeDp + 6) * dp).toInt())
        override fun onDraw(canvas: Canvas) {
            val size = sizeDp * dp * (if (list.size > 2) 0.85f else 1f)
            val step = size * 1.12f
            var x = if (alignEnd) width - size / 2 - step * (list.size - 1) else width / 2f - step * (list.size - 1) / 2
            for (s in list) {
                paint.color = if (s == HEARTS || s == DIAMONDS) 0xFFE0566A.toInt() else Palette.GOLD_LIGHT
                Suits.draw(canvas, s, x, height / 2f, size, paint)
                x += step
            }
        }
    }

    private fun modeTiles(t: GameType): LinearLayout {
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val current = game?.takeIf { it.type == t }?.variant ?: loadSaved(t)?.variant
        t.variants.forEachIndexed { i, v ->
            val st = prefs.stats(t.statsKey(v))
            val icons = when (t) {
                GameType.SPIDER -> when (v) { 1 -> listOf(SPADES); 2 -> listOf(SPADES, HEARTS); else -> listOf(SPADES, HEARTS, CLUBS, DIAMONDS) }
                GameType.KLONDIKE -> if (v == 1) listOf(HEARTS) else listOf(SPADES, HEARTS, CLUBS)
                else -> suitsFor(t)
            }
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
                glass(this, v == current)
                addView(SuitIcons(this@MainActivity, icons, alignEnd = true, sizeDp = 16), LinearLayout.LayoutParams(-1, -2))
                val sub = variantSub(t, v)
                addView(text(if (t.variants.size > 1 && t == GameType.SPIDER) sub else variantName(t, v), 20f, bold = true), LinearLayout.LayoutParams(-1, -2))
                addView(smallCaps(if (t == GameType.SPIDER) variantName(t, v) else sub.ifEmpty { gameName(t) }, 9f, spacing = 0.18f).apply { maxLines = 2 }, LinearLayout.LayoutParams(-1, -2))
                addSpaced(text(if (st.played == 0) getString(R.string.no_record) else getString(R.string.win_rate_short, "${st.winRate}%"), 11f, color = Palette.MUTED), 10)
                val best = if (st.bestTimeMs > 0) GameView.formatTime(st.bestTimeMs) else "—"
                addView(text(getString(R.string.best, best), 11f, color = Palette.MUTED), LinearLayout.LayoutParams(-1, -2))
                if (v == current) addSpaced(smallCaps("● " + getString(R.string.saved), 8.5f, color = Palette.GOLD_LIGHT, spacing = 0.2f), 6)
                isClickable = true
                setOnClickListener {
                    sound.play(Sfx.CLICK)
                    confirmNew(t, R.string.abandon_title) { startNewGame(t, v) }
                }
            }
            pressable(tile)
            tiles.addView(tile, LinearLayout.LayoutParams(136.dp(), -2).apply { marginStart = if (i == 0) 0 else 10.dp() })
        }
        return tiles
    }

    // =====================================================================================
    // Screens
    // =====================================================================================

    private fun showModePicker(t: GameType) {
        val p = panel()
        p.addView(text(gameName(t), 22f, bold = true))
        p.addView(text(getString(R.string.choose_mode), 13f, color = Palette.MUTED))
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
        if (sub.isNotEmpty()) left.addView(text(sub, 13f, color = Palette.MUTED))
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
        right.addView(text(getString(R.string.choose_mode), 13f, color = Palette.MUTED))
        right.addSpaced(modeTiles(g.type), 12, -2)
        content.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 28.dp() })
        showOverlay(p)
    }

    private fun showConfirm(title: String, message: String, onOk: () -> Unit) {
        val p = panel(380)
        p.addView(text(title, 20f, bold = true))
        p.addSpaced(text(message, 14f, color = Palette.MUTED))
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
                    if (t == current) setColor(Palette.GOLD) else { setColor(0x1FFFFFFF); setStroke(1.dp(), 0x40FFFFFF) }
                }
                v.setTextColor(if (t == current) 0xFF1D1A10.toInt() else Color.WHITE)
            }
            table.removeAllViews()
            val variants = current.variants.toList()
            val stats = variants.map { prefs.stats(current.statsKey(it)) }
            val colW = if (variants.size == 1) 110 else 96
            fun row(label: String, values: List<String>, header: Boolean = false) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 4.dp(), 0, 4.dp()) }
                r.addView(text(label, 14f, color = if (header) Palette.GOLD else Palette.MUTED, bold = header), LinearLayout.LayoutParams(170.dp(), -2))
                for (v in values) r.addView(text(v, 14f, bold = true, color = if (header) Palette.GOLD else Color.WHITE).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(colW.dp(), -2))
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
            width = 560.dp(); height = (resources.displayMetrics.heightPixels * 0.86f).toInt().coerceAtMost(430.dp())
        }
    }

    /** Compact two-column settings: switches on the left, table appearance on the right. */
    private fun showSettings() {
        val p = panel()
        p.setPadding(22.dp(), 16.dp(), 22.dp(), 16.dp())
        p.addView(text(getString(R.string.settings), 20f, bold = true))
        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun toggle(label: Int, value: Boolean, set: (Boolean) -> Unit) {
            val sw = Switch(this).apply {
                text = getString(label)
                textSize = 14f
                setTextColor(Palette.IVORY)
                isChecked = value
                minHeight = 40.dp()
                thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Palette.GOLD, 0xFFBBBBBB.toInt()))
                trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(withAlpha(Palette.GOLD, 0x88), 0x55FFFFFF))
                setOnCheckedChangeListener { _, v -> set(v); applySettings(); sound.play(Sfx.CLICK) }
            }
            left.addView(sw, LinearLayout.LayoutParams(-1, -2))
        }
        toggle(R.string.sound_effects, prefs.sound) { prefs.sound = it }
        toggle(R.string.vibration, prefs.vibration) { prefs.vibration = it }
        toggle(R.string.show_timer, prefs.showHud) { prefs.showHud = it }
        toggle(R.string.winnable_only, prefs.winnableOnly) { prefs.winnableOnly = it }
        cols.addView(left, LinearLayout.LayoutParams(220.dp(), -2))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(smallCaps(getString(R.string.background), 10f))
        val themes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val themeViews = ArrayList<View>()
        THEMES.forEachIndexed { i, t ->
            val v = View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.feltCenter, t.feltEdge)).apply {
                    cornerRadius = 8 * dp
                    setStroke(if (i == prefs.theme) 2.dp() else 1.dp(), if (i == prefs.theme) Palette.GOLD else 0x55FFFFFF)
                }
                setOnClickListener {
                    prefs.theme = i; applySettings(); sound.play(Sfx.CLICK)
                    themeViews.forEachIndexed { k, tv -> (tv.background as GradientDrawable).setStroke(if (k == i) 2.dp() else 1.dp(), if (k == i) Palette.GOLD else 0x55FFFFFF) }
                }
            }
            themeViews.add(v)
            themes.addView(v, LinearLayout.LayoutParams(48.dp(), 32.dp()).apply { marginEnd = 8.dp() })
        }
        right.addSpaced(themes, 6, -2)

        right.addSpaced(smallCaps(getString(R.string.card_back), 10f), 12)
        val backs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val backViews = ArrayList<ImageView>()
        val previewRenderer = CardRenderer()
        BACKS.indices.forEach { i ->
            val iv = ImageView(this).apply {
                setImageBitmap(previewRenderer.renderBackPreview(i, 34.dp(), 48.dp()))
                setPadding(2.dp(), 2.dp(), 2.dp(), 2.dp())
                background = GradientDrawable().apply { cornerRadius = 6 * dp; setStroke(2.dp(), if (i == prefs.back) Palette.GOLD else Color.TRANSPARENT) }
                setOnClickListener {
                    prefs.back = i; applySettings(); sound.play(Sfx.FLIP)
                    backViews.forEachIndexed { k, bv -> (bv.background as GradientDrawable).setStroke(2.dp(), if (k == i) Palette.GOLD else Color.TRANSPARENT) }
                    if (hubVisible) refreshHub()
                }
            }
            backViews.add(iv)
            backs.addView(iv, LinearLayout.LayoutParams(38.dp(), 52.dp()).apply { marginEnd = 8.dp() })
        }
        right.addSpaced(backs, 6, -2)
        cols.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 24.dp() })

        p.addSpaced(cols, 8, -2)
        val close = button(getString(R.string.close), primary = true) { closeOverlay() }
        p.addView(close, LinearLayout.LayoutParams(140.dp(), 40.dp()).apply { topMargin = 14.dp(); gravity = Gravity.END })
        showOverlay(p)
    }

    private fun chipRow(initial: GameType, onSelect: (GameType) -> Unit): HorizontalScrollView {
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val views = HashMap<GameType, TextView>()
        fun paint(current: GameType) {
            for ((t, v) in views) {
                v.background = GradientDrawable().apply {
                    cornerRadius = 16 * dp
                    if (t == current) { colors = intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD); orientation = GradientDrawable.Orientation.TOP_BOTTOM }
                    else { setColor(0x26000000); setStroke(1.dp(), withAlpha(Palette.GOLD, 110)) }
                }
                v.setTextColor(if (t == current) 0xFF2A2010.toInt() else Palette.IVORY)
            }
        }
        for (t in GameType.entries) {
            val chip = text(gameName(t), 13f, bold = true).apply {
                setPadding(14.dp(), 6.dp(), 14.dp(), 6.dp())
                setOnClickListener { sound.play(Sfx.CLICK); paint(t); onSelect(t) }
            }
            views[t] = chip
            chips.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 8.dp() })
        }
        paint(initial)
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
    }

    private fun showRules(initial: GameType) {
        val p = panel()
        p.addView(text(getString(R.string.how_to_play), 22f, bold = true))
        val rules = text(rulesText(initial), 14f, color = Palette.IVORY).apply { setLineSpacing(0f, 1.25f) }
        p.addSpaced(chipRow(initial) { rules.text = rulesText(it) }, 10)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(rules)
        body.addSpaced(text(getString(R.string.controls_text), 13f, color = Palette.GOLD).apply { setLineSpacing(0f, 1.2f) }, 14)
        p.addSpaced(ScrollView(this).apply { addView(body) }, 10)
        (p.getChildAt(2).layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
        p.addSpaced(buttonRow(button(getString(R.string.close), primary = true) { closeOverlay() }), 14)
        showOverlay(p)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply {
            width = 620.dp(); height = (resources.displayMetrics.heightPixels * 0.86f).toInt().coerceAtMost(420.dp())
        }
    }

    private fun showNoMoves() {
        if (overlays.isNotEmpty() || hubVisible) return
        val g = game ?: return
        val p = panel(440)
        p.addView(text(getString(R.string.no_moves_title), 20f, bold = true))
        p.addSpaced(text(getString(R.string.no_moves_msg), 14f, color = Palette.MUTED))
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
        p.addView(text(getString(R.string.you_win), 30f, bold = true, color = Palette.GOLD).apply { gravity = Gravity.CENTER })
        val mode = if (info.type.variants.size > 1) "${gameName(info.type)} · ${variantName(info.type, info.variant)}" else gameName(info.type)
        p.addView(text(mode, 13f, color = Palette.MUTED).apply { gravity = Gravity.CENTER })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(label: Int, value: String, record: Boolean) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(text(getString(label), 12f, color = Palette.MUTED))
            col.addView(text(value, 24f, bold = true))
            col.addView(text(if (record) getString(R.string.new_record) else " ", 11f, bold = true, color = Palette.GOLD))
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        stat(R.string.time, GameView.formatTime(info.time), info.bestTime)
        stat(R.string.score, info.score.toString(), info.bestScore)
        stat(R.string.moves, info.moves.toString(), false)
        p.addSpaced(row, 16)
        if (info.bonus > 0) p.addView(text(getString(R.string.time_bonus, info.bonus), 13f, color = Palette.MUTED).apply { gravity = Gravity.CENTER })
        p.addSpaced(buttonRow(
            button(getString(R.string.home)) { showHub() },
            button(getString(R.string.new_game), primary = true) { startNewGame(info.type, info.variant) },
        ), 20)
        showOverlay(p, cancellable = false, dim = 0x55000000)
        p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply { width = 440.dp() }
    }

    companion object {
        private const val TAG_PANEL = "panel"
        private const val TAG_GLASS = "glass"
        private const val TAG_GLASS_ON = "glass-on"
    }
}
