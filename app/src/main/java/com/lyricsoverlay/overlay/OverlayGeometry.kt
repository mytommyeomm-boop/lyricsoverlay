package com.lyricsoverlay.overlay

import kotlin.math.roundToInt

/**
 * Screen size plus the areas the window must stay out of: system bars / cutout [insetLeft].. and a [margin] on every
 * side. All values are pixels; the defaults (0) mean "the whole screen", which keeps older callers unchanged.
 */
data class ScreenBounds(
    val width: Int,
    val height: Int,
    val insetLeft: Int = 0,
    val insetTop: Int = 0,
    val insetRight: Int = 0,
    val insetBottom: Int = 0,
    val margin: Int = 0,
) {
    val safeLeft: Int get() = insetLeft + margin
    val safeTop: Int get() = insetTop + margin
    val safeRight: Int get() = width - insetRight - margin
    val safeBottom: Int get() = height - insetBottom - margin
    val safeWidth: Int get() = (safeRight - safeLeft).coerceAtLeast(1)
    val safeHeight: Int get() = (safeBottom - safeTop).coerceAtLeast(1)
}
data class WindowSize(val width: Int, val height: Int)
data class IntPoint(val x: Int, val y: Int)

object OverlayGeometry {
    /** The expanded window never grows wider than this, however wide the screen is (tablets, landscape). */
    const val MAX_WIDTH_DP = 560
    private const val DEFAULT_TOP_PERCENT = 12

    /** Distance kept from every screen edge (and from the system bars on top of that). */
    const val SAFE_MARGIN_DP = 8

    /** Keeps the whole window inside the safe area (screen minus system bars, cutout and margin). */
    fun clamp(p: IntPoint, size: WindowSize, bounds: ScreenBounds): IntPoint {
        val maxX = (bounds.safeRight - size.width).coerceAtLeast(bounds.safeLeft)
        val maxY = (bounds.safeBottom - size.height).coerceAtLeast(bounds.safeTop)
        return IntPoint(p.x.coerceIn(bounds.safeLeft, maxX), p.y.coerceIn(bounds.safeTop, maxY))
    }

    /** Horizontally centred, a little below the top of the safe area. */
    fun defaultPosition(size: WindowSize, bounds: ScreenBounds): IntPoint =
        clamp(
            IntPoint(
                bounds.safeLeft + (bounds.safeWidth - size.width) / 2,
                bounds.safeTop + bounds.safeHeight * DEFAULT_TOP_PERCENT / 100,
            ),
            size, bounds,
        )

    /** Position for a preset: against the named edge of the safe area, centred along the other axis. */
    fun presetPosition(anchor: OverlayAnchor, size: WindowSize, bounds: ScreenBounds): IntPoint {
        val centeredX = bounds.safeLeft + (bounds.safeWidth - size.width) / 2
        val centeredY = bounds.safeTop + (bounds.safeHeight - size.height) / 2
        val p = when (anchor) {
            OverlayAnchor.TOP -> IntPoint(centeredX, bounds.safeTop)
            OverlayAnchor.BOTTOM -> IntPoint(centeredX, bounds.safeBottom - size.height)
            OverlayAnchor.LEFT -> IntPoint(bounds.safeLeft, centeredY)
            OverlayAnchor.RIGHT -> IntPoint(bounds.safeRight - size.width, centeredY)
        }
        return clamp(p, size, bounds)
    }

    /** Window width for a mode: MINIMAL is the smallest, FULL uses the whole configured width. */
    fun modeWidthPx(mode: OverlayMode, safeWidthPx: Int, widthPercent: Int, density: Float): Int {
        val base = expandedWidthPx(safeWidthPx, widthPercent, density)
        val factorPercent: Int
        val capDp: Int
        when (mode) {
            OverlayMode.FULL -> { factorPercent = 100; capDp = MAX_WIDTH_DP }
            OverlayMode.COMPACT -> { factorPercent = 85; capDp = 460 }
            OverlayMode.MINIMAL -> { factorPercent = 70; capDp = 360 }
        }
        return minOf(base * factorPercent / 100, (capDp * density).roundToInt()).coerceAtLeast(1)
    }

    fun expandedWidthPx(screenWidthPx: Int, widthPercent: Int, density: Float): Int {
        val wanted = screenWidthPx * widthPercent.coerceIn(OverlaySettings.MIN_WIDTH, OverlaySettings.MAX_WIDTH) / 100
        val cap = (MAX_WIDTH_DP * density).roundToInt()
        return minOf(wanted, cap).coerceAtLeast(1)
    }
}

data class OverlayTextSizes(val title: Float, val artist: Float, val side: Float, val current: Float) {
    companion object {
        fun from(baseSp: Int): OverlayTextSizes {
            val base = baseSp.coerceIn(OverlaySettings.MIN_TEXT_SIZE, OverlaySettings.MAX_TEXT_SIZE)
            return OverlayTextSizes(
                title = (base - 2).coerceAtLeast(10).toFloat(),
                artist = (base - 3).coerceAtLeast(9).toFloat(),
                side = (base - 2).coerceAtLeast(10).toFloat(),
                current = (base + 4).toFloat(),
            )
        }
    }
}
