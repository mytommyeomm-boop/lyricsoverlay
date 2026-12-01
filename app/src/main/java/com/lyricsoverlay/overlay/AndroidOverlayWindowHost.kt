package com.lyricsoverlay.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.lyricsoverlay.R
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val CYAN = 0xFF00E5FF.toInt()
private const val MUTED = 0xFF8A96A3.toInt()
private const val PANEL_R = 11
private const val PANEL_G = 15
private const val PANEL_B = 20
private const val CONTROLS_AUTO_HIDE_MS = 5_000L

/**
 * The real floating window: one view added to WindowManager with TYPE_APPLICATION_OVERLAY.
 * Plain Android views (no Compose) keep it light. All WindowManager calls are guarded, so a revoked permission or a
 * dying window produces a `false`/[AttachResult] instead of a crash.
 *
 * Touch pass-through (click-through): FLAG_NOT_TOUCHABLE plus a WINDOW alpha (LayoutParams.alpha) that respects the
 * system's maximum obscuring opacity ([systemMaxOpacity], see [OverlayOpacity]). The window only covers its content
 * and has FLAG_NOT_TOUCH_MODAL, so touches outside it always reach the app below.
 *
 * Performance: the layout is pushed to WindowManager only when width, position, flags or alpha really changed; a
 * lyric-line change only updates the text views that changed; line heights are constant (min = max lines) so the
 * window does not resize while lyrics advance.
 */
class AndroidOverlayWindowHost(
    context: Context,
    private val screen: () -> ScreenBounds,
    private val systemMaxOpacity: () -> Float = { OverlayOpacity.DEFAULT_SYSTEM_MAX },
) : OverlayWindowHost {

    private val ctx: Context = context.applicationContext
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())

    override var interactions: OverlayInteractions? = null
    override var isAttached: Boolean = false
        private set

    private var views: Views? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastPushed: LayoutKey? = null
    private var settings: OverlaySettings = OverlaySettings.DEFAULT
    private var minimized = false
    private var controlsVisible = false
    private var content: OverlayContent = OverlayContent.IDLE
    private var lastSize = WindowSize(1, 1)
    private var animationsEnabled = true

    private data class LayoutKey(val x: Int, val y: Int, val width: Int, val flags: Int, val alpha: Float)

    private val hideControls = Runnable { interactions?.onControlsTimeout() }

    private fun dp(v: Int): Int = (v * density).roundToInt()

    /** Called by the service on low-memory signals: the window keeps working, only the animations stop. */
    fun setAnimationsEnabled(enabled: Boolean) {
        animationsEnabled = enabled
        if (!enabled) views?.lyricColumn?.animate()?.cancel()
    }

    // ---------- OverlayWindowHost ----------

    override fun prepare(settings: OverlaySettings, minimized: Boolean, content: OverlayContent): WindowSize {
        detach()
        this.settings = settings
        this.minimized = minimized
        this.content = content
        controlsVisible = false
        val v = Views()
        views = v
        v.refresh()
        val lp = WindowManager.LayoutParams().apply {
            type = OverlayWindowParams.WINDOW_TYPE
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
            height = WindowManager.LayoutParams.WRAP_CONTENT
            title = "LyricsOverlay"
        }
        params = lp
        applyParams(lp)
        lastSize = measure(v, lp)
        return lastSize
    }

    override fun attach(x: Int, y: Int): AttachResult {
        val v = views ?: return AttachResult.FAILED
        val lp = params ?: return AttachResult.FAILED
        lp.x = x
        lp.y = y
        return try {
            wm.addView(v.root, lp)
            isAttached = true
            lastPushed = keyOf(lp)
            v.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (r - l != oldR - oldL || b - t != oldB - oldT) {
                    // Posted: the controller may move the window, which must not happen inside a layout pass.
                    v.root.post { interactions?.onWindowSizeChanged() }
                }
            }
            AttachResult.OK
        } catch (e: WindowManager.BadTokenException) {
            AttachResult.NO_PERMISSION
        } catch (e: SecurityException) {
            AttachResult.NO_PERMISSION
        } catch (e: RuntimeException) {
            AttachResult.FAILED
        }
    }

    override fun detach() {
        handler.removeCallbacks(hideControls)
        val v = views
        if (isAttached && v != null) {
            try {
                wm.removeViewImmediate(v.root)
            } catch (e: RuntimeException) {
                // already gone (for example the system removed it): nothing left to do
            }
        }
        isAttached = false
        v?.release()
        views = null
        params = null
        lastPushed = null
    }

    override fun apply(settings: OverlaySettings, minimized: Boolean): Boolean {
        val v = views ?: return false
        val lp = params ?: return false
        this.settings = settings
        this.minimized = minimized
        v.refresh()
        applyParams(lp)
        return pushLayout(v, lp)
    }

    override fun showContent(content: OverlayContent): Boolean {
        val v = views ?: return false
        val old = this.content
        this.content = content
        v.bindContent(old)
        val advanced = old.isLyrics && content.isLyrics && old.title == content.title && old.current != content.current
        if (advanced && animationsEnabled && !minimized) v.animateAdvance()
        return true
    }

    override fun moveTo(x: Int, y: Int): Boolean {
        val v = views ?: return false
        val lp = params ?: return false
        lp.x = x
        lp.y = y
        return pushLayout(v, lp)
    }

    override fun setControlsVisible(visible: Boolean): Boolean {
        val v = views ?: return false
        controlsVisible = visible
        handler.removeCallbacks(hideControls)
        if (visible) handler.postDelayed(hideControls, CONTROLS_AUTO_HIDE_MS)
        v.applyVisibility()
        return true
    }

    override fun windowSize(): WindowSize {
        val v = views
        if (isAttached && v != null && v.root.width > 0 && v.root.height > 0) {
            return WindowSize(v.root.width, v.root.height)
        }
        return lastSize
    }

    // ---------- helpers ----------

    private fun opacity(): OverlayOpacity.Result =
        OverlayOpacity.compute(
            settings.opacityPercent, settings.clickThrough, systemMaxOpacity(), OverlayWindowParams.OVERLAY_WINDOWS_PER_APP,
        )

    private fun applyParams(lp: WindowManager.LayoutParams) {
        lp.width = if (minimized) WindowManager.LayoutParams.WRAP_CONTENT
        else OverlayGeometry.modeWidthPx(settings.mode, screen().safeWidth, settings.widthPercent, density)
        lp.flags = OverlayWindowParams.flags(settings.clickThrough)
        // The WINDOW alpha is what Android's untrusted-touch check uses; view alpha would not count.
        lp.alpha = opacity().windowAlpha
    }

    private fun keyOf(lp: WindowManager.LayoutParams) = LayoutKey(lp.x, lp.y, lp.width, lp.flags, lp.alpha)

    /** Talks to WindowManager only if something that matters changed since the last push. */
    private fun pushLayout(v: Views, lp: WindowManager.LayoutParams): Boolean {
        if (!isAttached) return true
        val key = keyOf(lp)
        if (key == lastPushed) return true
        return try {
            wm.updateViewLayout(v.root, lp)
            lastPushed = key
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    private fun measure(v: Views, lp: WindowManager.LayoutParams): WindowSize {
        val b = screen()
        val wSpec = if (lp.width == WindowManager.LayoutParams.WRAP_CONTENT) {
            View.MeasureSpec.makeMeasureSpec(b.safeWidth, View.MeasureSpec.AT_MOST)
        } else {
            View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
        }
        v.root.measure(wSpec, View.MeasureSpec.makeMeasureSpec(b.safeHeight, View.MeasureSpec.AT_MOST))
        return WindowSize(v.root.measuredWidth.coerceAtLeast(1), v.root.measuredHeight.coerceAtLeast(1))
    }

    // ---------- the views ----------

    private inner class Views {
        val root = FrameLayout(ctx)
        val panel = LinearLayout(ctx)
        val pill = LinearLayout(ctx)
        private val header = LinearLayout(ctx)
        private val titles = LinearLayout(ctx)
        private val buttonRow = LinearLayout(ctx)

        private val titleView = text(MUTED, Typeface.DEFAULT_BOLD)
        private val artistView = text(CYAN, Typeface.DEFAULT)
        private val prev2View = text(MUTED, Typeface.DEFAULT)
        private val prevView = text(MUTED, Typeface.DEFAULT)
        private val currentView = text(CYAN, Typeface.DEFAULT_BOLD)
        private val nextView = text(MUTED, Typeface.DEFAULT)
        private val next2View = text(MUTED, Typeface.DEFAULT)
        val lyricColumn = LinearLayout(ctx)
        private val pillText = text(Color.WHITE, Typeface.DEFAULT_BOLD)
        private val allTexts = listOf(titleView, artistView, prev2View, prevView, currentView, nextView, next2View, pillText)

        private val btnMinimize = icon(R.drawable.ic_minimize, "Minimize") { interactions?.onMinimizeClicked() }
        private val btnLock = icon(R.drawable.ic_lock_open, "Lock position") { interactions?.onLockClicked() }
        private val btnPass = icon(R.drawable.ic_touch, "Click-through mode") { interactions?.onClickThroughClicked() }
        private val btnClose = icon(R.drawable.ic_close, "Close") { interactions?.onCloseClicked() }

        private val drag = DragTouch()
        private val panelBg = GradientDrawable()
        private val pillBg = GradientDrawable()

        init {
            titles.orientation = LinearLayout.VERTICAL
            titles.addView(titleView)
            titles.addView(artistView)
            buttonRow.orientation = LinearLayout.HORIZONTAL
            listOf(btnPass, btnLock, btnMinimize, btnClose).forEach { buttonRow.addView(it) }
            header.orientation = LinearLayout.HORIZONTAL
            header.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            header.addView(buttonRow)

            lyricColumn.orientation = LinearLayout.VERTICAL
            listOf(prev2View, prevView, currentView, nextView, next2View).forEach { lyricColumn.addView(it) }
            val pad = dp(2)
            currentView.setPadding(0, dp(4), 0, dp(4))
            listOf(prev2View, prevView, nextView, next2View).forEach { it.setPadding(0, pad, 0, pad) }

            panel.orientation = LinearLayout.VERTICAL
            panel.addView(header)
            panel.addView(lyricColumn)

            val note = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_note)
                setColorFilter(CYAN)
            }
            pill.orientation = LinearLayout.HORIZONTAL
            pill.gravity = Gravity.CENTER_VERTICAL
            pill.setPadding(dp(12), dp(8), dp(14), dp(8))
            pill.addView(note, LinearLayout.LayoutParams(dp(18), dp(18)))
            pillText.maxWidth = dp(180)
            pillText.setPadding(dp(8), 0, 0, 0)
            pill.addView(pillText)

            panel.background = panelBg
            pill.background = pillBg
            panel.setOnTouchListener(drag)
            pill.setOnTouchListener(drag)
            root.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            root.addView(pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }

        private fun text(color: Int, face: Typeface): TextView = TextView(ctx).apply {
            setTextColor(color)
            typeface = face
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 1
        }

        private fun icon(res: Int, description: String, onClick: () -> Unit): ImageView = ImageView(ctx).apply {
            setImageResource(res)
            contentDescription = description
            setColorFilter(MUTED)
            val p = dp(7)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onClick() }
        }

        private fun setIfChanged(tv: TextView, value: String) {
            if (tv.text.toString() != value) tv.text = value
        }

        /** Full restyle: only called when the settings (or minimized state) change, never per lyric line. */
        fun refresh() {
            val s = settings
            val sizes = OverlayTextSizes.from(s.textSizeSp)
            val mode = s.mode
            val op = opacity()

            panel.visibility = if (minimized) View.GONE else View.VISIBLE
            pill.visibility = if (minimized) View.VISIBLE else View.GONE

            val argb = Color.argb((op.backgroundAlpha * 255f).roundToInt().coerceIn(0, 255), PANEL_R, PANEL_G, PANEL_B)
            panelBg.setColor(argb)
            pillBg.setColor(argb)
            val (radius, strokeDp) = when (mode) {
                OverlayMode.MINIMAL -> 12 to 0
                OverlayMode.COMPACT -> 16 to 1
                OverlayMode.FULL -> 18 to 1
            }
            panelBg.cornerRadius = dp(radius).toFloat()
            pillBg.cornerRadius = dp(24).toFloat()
            panelBg.setStroke(dp(strokeDp), if (strokeDp == 0) Color.TRANSPARENT else 0x4400E5FF)
            pillBg.setStroke(dp(1), 0x4400E5FF)
            when (mode) {
                OverlayMode.MINIMAL -> panel.setPadding(dp(10), dp(6), dp(10), dp(6))
                OverlayMode.COMPACT -> panel.setPadding(dp(12), dp(8), dp(10), dp(10))
                OverlayMode.FULL -> panel.setPadding(dp(14), dp(10), dp(8), dp(12))
            }

            // Readability: a darker, wider shadow in click-through mode, where the window alpha is capped.
            val shadow = if (s.clickThrough) dp(4) else dp(3)
            allTexts.forEach { it.setShadowLayer(shadow.toFloat(), 0f, dp(1).toFloat(), 0xE6000000.toInt()) }

            titleView.textSize = if (mode == OverlayMode.COMPACT) sizes.artist else sizes.title
            artistView.textSize = sizes.artist
            prevView.textSize = sizes.side
            nextView.textSize = sizes.side
            prev2View.textSize = sizes.side
            next2View.textSize = sizes.side
            currentView.textSize = sizes.current
            pillText.textSize = sizes.title

            // Constant line counts: the window height does not change while lyrics advance.
            val lines = if (mode == OverlayMode.FULL) 3 else 2
            currentView.maxLines = lines
            currentView.minLines = if (mode == OverlayMode.FULL) 2 else lines

            btnLock.setImageResource(if (s.locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
            btnLock.setColorFilter(if (s.locked) CYAN else MUTED)
            btnPass.setColorFilter(if (s.clickThrough) CYAN else MUTED)

            bindTexts()
            applyVisibility()
        }

        private fun bindTexts() {
            val c = content
            val titleText = when {
                settings.mode == OverlayMode.COMPACT && c.artist.isNotBlank() -> "${c.title} \u00B7 ${c.artist}"
                else -> c.title
            }
            setIfChanged(titleView, titleText)
            setIfChanged(artistView, c.artist)
            setIfChanged(prev2View, c.previous2.orEmpty())
            setIfChanged(prevView, c.previous.orEmpty())
            setIfChanged(currentView, c.current)
            setIfChanged(nextView, c.next.orEmpty())
            setIfChanged(next2View, c.next2.orEmpty())
            setIfChanged(pillText, c.title)
            currentView.setTextColor(if (c.isLyrics) CYAN else Color.WHITE)
        }

        /** A new lyric line: only the text views whose text changed are touched. */
        fun bindContent(old: OverlayContent) {
            val c = content
            bindTexts()
            if (old.isLyrics != c.isLyrics || old.artist.isBlank() != c.artist.isBlank()) applyVisibility()
        }

        /** Which parts are visible for the current mode, controls state and content. */
        fun applyVisibility() {
            val s = settings
            val c = content
            val full = s.mode == OverlayMode.FULL
            val minimal = s.mode == OverlayMode.MINIMAL
            val showTitles = !minimal
            val showButtons = !s.clickThrough && (full || controlsVisible)
            titles.visibility = if (showTitles) View.VISIBLE else View.GONE
            artistView.visibility = if (full && c.artist.isNotBlank()) View.VISIBLE else View.GONE
            buttonRow.visibility = if (showButtons) View.VISIBLE else View.GONE
            header.visibility = if (showTitles || showButtons) View.VISIBLE else View.GONE
            // While lyrics are shown the side lines keep their space (even when empty), so the window does not jump.
            val lyrics = c.isLyrics
            prevView.visibility = if (lyrics && !minimal && s.showPrevious) View.VISIBLE else View.GONE
            nextView.visibility = if (lyrics && !minimal && s.showNext) View.VISIBLE else View.GONE
            prev2View.visibility = if (lyrics && full && s.showPrevious) View.VISIBLE else View.GONE
            next2View.visibility = if (lyrics && full && s.showNext) View.VISIBLE else View.GONE
        }

        /** Short slide + fade on a hardware layer: cheap, and skipped entirely under memory pressure. */
        fun animateAdvance() {
            val distance = if (settings.mode == OverlayMode.MINIMAL) dp(6) else dp(10)
            lyricColumn.animate().cancel()
            lyricColumn.translationY = distance.toFloat()
            lyricColumn.alpha = 0.35f
            lyricColumn.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(if (settings.mode == OverlayMode.MINIMAL) 150 else 220)
                .setInterpolator(DecelerateInterpolator())
                .withLayer()
                .start()
        }

        fun release() {
            lyricColumn.animate().cancel()
            panel.setOnTouchListener(null)
            pill.setOnTouchListener(null)
            listOf(btnMinimize, btnLock, btnPass, btnClose).forEach { it.setOnClickListener(null) }
            root.removeAllViews()
        }

        private inner class DragTouch : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false
            private var active = false

            override fun onTouch(view: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        startX = params?.x ?: 0
                        startY = params?.y ?: 0
                        moved = false
                        active = interactions?.onDragStart() ?: false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (!moved && hypot(dx, dy) >= touchSlop) moved = true
                        if (moved && active) interactions?.onDragTo(startX + dx.roundToInt(), startY + dy.roundToInt())
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (active) interactions?.onDragEnd()
                        if (!moved) {
                            view.performClick()
                            if (view === pill) interactions?.onExpandClicked() else interactions?.onTapped()
                        }
                        active = false
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (active) interactions?.onDragEnd()
                        active = false
                        return true
                    }
                }
                return false
            }
        }
    }
}
