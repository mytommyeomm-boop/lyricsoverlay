package com.lyricsoverlay.overlay

import kotlin.math.roundToInt

data class ScreenBounds(val width: Int, val height: Int)
data class WindowSize(val width: Int, val height: Int)
data class IntPoint(val x: Int, val y: Int)

object OverlayGeometry {
    /** The expanded window never grows wider than this, however wide the screen is (tablets, landscape). */
    const val MAX_WIDTH_DP = 560
    private const val DEFAULT_TOP_PERCENT = 12

    /** Keeps the whole window on screen, so it can never be dragged (or resized) out of reach. */
    fun clamp(p: IntPoint, size: WindowSize, bounds: ScreenBounds): IntPoint {
        val maxX = (bounds.width - size.width).coerceAtLeast(0)
        val maxY = (bounds.height - size.height).coerceAtLeast(0)
        return IntPoint(p.x.coerceIn(0, maxX), p.y.coerceIn(0, maxY))
    }

    /** Horizontally centred, a little below the top edge. */
    fun defaultPosition(size: WindowSize, bounds: ScreenBounds): IntPoint =
        clamp(IntPoint((bounds.width - size.width) / 2, bounds.height * DEFAULT_TOP_PERCENT / 100), size, bounds)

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
