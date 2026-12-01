package com.lyricsoverlay.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
private const val PANEL_RGB_R = 11
private const val PANEL_RGB_G = 15
private const val PANEL_RGB_B = 20

/**
 * The real floating window: one view added to WindowManager with TYPE_APPLICATION_OVERLAY.
 * Plain Android views (no Compose) keep it light. All WindowManager calls are guarded, so a revoked permission or a
 * dying window produces a `false`/[AttachResult] instead of a crash.
 */
class AndroidOverlayWindowHost(
    context: Context,
    private val screen: () -> ScreenBounds,
) : OverlayWindowHost {

    private val ctx: Context = context.applicationContext
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    override var interactions: OverlayInteractions? = null
    override var isAttached: Boolean = false
        private set

    private var views: Views? = null
    private var params: WindowManager.LayoutParams? = null
    private var settings: OverlaySettings = OverlaySettings.DEFAULT
    private var minimized = false
    private var content: OverlayContent = OverlayContent.IDLE
    private var lastSize = WindowSize(1, 1)
    private var animationsEnabled = true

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
        v.refresh()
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

    override fun windowSize(): WindowSize {
        val v = views
        if (isAttached && v != null && v.root.width > 0 && v.root.height > 0) {
            return WindowSize(v.root.width, v.root.height)
        }
        return lastSize
    }

    // ---------- helpers ----------

    private fun applyParams(lp: WindowManager.LayoutParams) {
        lp.width = if (minimized) WindowManager.LayoutParams.WRAP_CONTENT
        else OverlayGeometry.expandedWidthPx(screen().width, settings.widthPercent, density)
        lp.flags = OverlayWindowParams.flags(settings.clickThrough)
        lp.alpha = OverlayWindowParams.windowAlpha(settings.clickThrough)
    }

    private fun pushLayout(v: Views, lp: WindowManager.LayoutParams): Boolean {
        if (!isAttached) return true
        return try {
            wm.updateViewLayout(v.root, lp)
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    private fun measure(v: Views, lp: WindowManager.LayoutParams): WindowSize {
        val b = screen()
        val wSpec = if (lp.width == WindowManager.LayoutParams.WRAP_CONTENT) {
            View.MeasureSpec.makeMeasureSpec(b.width, View.MeasureSpec.AT_MOST)
        } else {
            View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
        }
        v.root.measure(wSpec, View.MeasureSpec.makeMeasureSpec(b.height, View.MeasureSpec.AT_MOST))
        return WindowSize(v.root.measuredWidth.coerceAtLeast(1), v.root.measuredHeight.coerceAtLeast(1))
    }

    // ---------- the views ----------

    private inner class Views {
        val root = FrameLayout(ctx)
        val panel = LinearLayout(ctx)
        val pill = LinearLayout(ctx)

        private val titleView = text(MUTED, Typeface.DEFAULT_BOLD)
        private val artistView = text(CYAN, Typeface.DEFAULT)
        private val prevView = text(MUTED, Typeface.DEFAULT)
        private val currentView = text(CYAN, Typeface.DEFAULT_BOLD)
        private val nextView = text(MUTED, Typeface.DEFAULT)
        val lyricColumn = LinearLayout(ctx)
        private val pillText = text(Color.WHITE, Typeface.DEFAULT_BOLD)

        private val btnMinimize = icon(R.drawable.ic_minimize, "Minimize") { interactions?.onMinimizeClicked() }
        private val btnLock = icon(R.drawable.ic_lock_open, "Lock position") { interactions?.onLockClicked() }
        private val btnPass = icon(R.drawable.ic_touch, "Click-through mode") { interactions?.onClickThroughClicked() }
        private val btnClose = icon(R.drawable.ic_close, "Close") { interactions?.onCloseClicked() }

        private val drag = DragTouch()
        private val panelBg = GradientDrawable()
        private val pillBg = GradientDrawable()

        init {
            val titles = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleView)
                addView(artistView)
            }
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(btnPass)
                addView(btnLock)
                addView(btnMinimize)
                addView(btnClose)
            }
            lyricColumn.orientation = LinearLayout.VERTICAL
            lyricColumn.addView(prevView)
            lyricColumn.addView(currentView)
            lyricColumn.addView(nextView)
            panel.orientation = LinearLayout.VERTICAL
            panel.setPadding(dp(14), dp(10), dp(8), dp(12))
            panel.addView(header)
            panel.addView(lyricColumn)
            val pad = dp(2)
            currentView.setPadding(0, dp(6), 0, dp(6))
            prevView.setPadding(0, pad, 0, pad)
            nextView.setPadding(0, pad, 0, pad)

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

            panelBg.cornerRadius = dp(18).toFloat()
            panelBg.setStroke(dp(1), 0x4400E5FF)
            pillBg.cornerRadius = dp(24).toFloat()
            pillBg.setStroke(dp(1), 0x4400E5FF)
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
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0xCC000000.toInt()) // readable over bright backgrounds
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

        fun refresh() {
            val s = settings
            val c = content
            val sizes = OverlayTextSizes.from(s.textSizeSp)

            panel.visibility = if (minimized) View.GONE else View.VISIBLE
            pill.visibility = if (minimized) View.VISIBLE else View.GONE

            val panelAlpha = (s.opacityPercent * 255 / 100).coerceIn(0, 255)
            panelBg.setColor(Color.argb(panelAlpha, PANEL_RGB_R, PANEL_RGB_G, PANEL_RGB_B))
            pillBg.setColor(Color.argb(panelAlpha, PANEL_RGB_R, PANEL_RGB_G, PANEL_RGB_B))

            titleView.textSize = sizes.title
            artistView.textSize = sizes.artist
            prevView.textSize = sizes.side
            nextView.textSize = sizes.side
            currentView.textSize = sizes.current
            pillText.textSize = sizes.title

            titleView.text = c.title
            artistView.text = c.artist
            artistView.visibility = if (s.compact || c.artist.isBlank()) View.GONE else View.VISIBLE
            currentView.text = c.current
            currentView.maxLines = if (s.compact) 2 else 3
            currentView.setTextColor(if (c.isLyrics) CYAN else Color.WHITE)
            // While lyrics are shown the side lines keep their space (even when empty), so the window does not jump.
            prevView.text = c.previous.orEmpty()
            nextView.text = c.next.orEmpty()
            prevView.visibility = if (c.isLyrics && s.showPrevious && !s.compact) View.VISIBLE else View.GONE
            nextView.visibility = if (c.isLyrics && s.showNext && !s.compact) View.VISIBLE else View.GONE
            pillText.text = c.title

            btnLock.setImageResource(if (s.locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
            btnLock.setColorFilter(if (s.locked) CYAN else MUTED)
            btnPass.setColorFilter(if (s.clickThrough) CYAN else MUTED)
        }

        fun animateAdvance() {
            lyricColumn.animate().cancel()
            lyricColumn.translationY = dp(10).toFloat()
            lyricColumn.alpha = 0.35f
            lyricColumn.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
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
                        if (!moved && view === pill) {
                            view.performClick()
                            interactions?.onExpandClicked()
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
