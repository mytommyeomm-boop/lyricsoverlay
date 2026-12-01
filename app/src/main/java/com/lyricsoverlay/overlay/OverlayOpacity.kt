package com.lyricsoverlay.overlay

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Untrusted-touch protection (Android 12+). Touches only pass through a TYPE_APPLICATION_OVERLAY window flagged
 * FLAG_NOT_TOUCHABLE if the combined obscuring opacity of this app's overlay windows in the touch path is at most
 * [InputManager.getMaximumObscuringOpacityForTouch] (0.8 by default). The opacity that counts is the WINDOW alpha
 * (WindowManager.LayoutParams.alpha); view/drawable alpha does not count. For windows W1..Wn the system combines
 *     opacity = 1 - (1 - a1) * (1 - a2) * ... * (1 - an)
 * (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE documentation). This object only computes safe values; it never
 * changes or bypasses the system limit.
 */
object OverlayOpacity {
    /** Android's documented default; used when the real value cannot be read. */
    const val DEFAULT_SYSTEM_MAX = 0.8f

    /** Below this window alpha the lyrics would be too faint to read, so click-through is refused. */
    const val MIN_READABLE_ALPHA = 0.35f

    private const val SAFETY_MARGIN = 0.01

    fun sanitizeSystemMax(raw: Float): Float = if (raw.isNaN()) DEFAULT_SYSTEM_MAX else raw.coerceIn(0f, 1f)

    /** The system's combination rule for a set of overlapping windows. */
    fun combined(alphas: List<Float>): Float {
        var transparent = 1.0
        for (a in alphas) transparent *= 1.0 - a.coerceIn(0f, 1f)
        return (1.0 - transparent).toFloat()
    }

    /**
     * The highest window alpha one of [windows] equal overlapping windows may have so that their combined opacity
     * stays at or below [systemMax]. Rounded DOWN to two decimals and then reduced by 0.01 as a safety margin, so
     * rounding can never put the result above the limit. A limit of 1 (no protection, Android 11 and older) gives 1.
     */
    fun perWindowCap(systemMax: Float, windows: Int): Float {
        val max = sanitizeSystemMax(systemMax)
        if (max >= 1f) return 1f
        val n = windows.coerceAtLeast(1)
        val raw = 1.0 - (1.0 - max).pow(1.0 / n)
        val floored = floor(raw * 100 + 1e-6) / 100
        return (floored - SAFETY_MARGIN).coerceAtLeast(0.0).toFloat()
    }

    fun passThroughPossible(systemMax: Float, windows: Int = 1): Boolean =
        perWindowCap(systemMax, windows) >= MIN_READABLE_ALPHA

    /**
     * @property windowAlpha value for WindowManager.LayoutParams.alpha (affects everything drawn in the window)
     * @property backgroundAlpha alpha of the dark panel drawable, raised to compensate for [windowAlpha]
     * @property effectiveBackgroundPercent what the user actually sees for the panel (background * window alpha)
     * @property limited true when click-through prevents the opacity the user asked for
     */
    data class Result(
        val windowAlpha: Float,
        val backgroundAlpha: Float,
        val effectiveBackgroundPercent: Int,
        val limited: Boolean,
        val passThroughPossible: Boolean,
    )

    fun compute(userBackgroundPercent: Int, clickThrough: Boolean, systemMax: Float, windows: Int = 1): Result {
        val user = userBackgroundPercent.coerceIn(0, 100)
        if (!clickThrough) return Result(1f, user / 100f, user, limited = false, passThroughPossible = true)
        val cap = perWindowCap(systemMax, windows)
        val bg = if (cap > 0f) minOf(1f, user / 100f / cap) else 0f
        val effective = (bg * cap * 100f).roundToInt()
        return Result(
            windowAlpha = cap,
            backgroundAlpha = bg,
            effectiveBackgroundPercent = effective,
            limited = effective < user,
            passThroughPossible = cap >= MIN_READABLE_ALPHA,
        )
    }
}

/** Reads the real system limit. Android 11 and older have no untrusted-touch protection, so there is no limit. */
object SystemObscuringOpacity {
    fun current(context: Context): Float {
        if (Build.VERSION.SDK_INT < 31) return 1f
        return try {
            val im = context.getSystemService(InputManager::class.java)
            OverlayOpacity.sanitizeSystemMax(im.maximumObscuringOpacityForTouch)
        } catch (e: Exception) {
            OverlayOpacity.DEFAULT_SYSTEM_MAX
        }
    }
}
