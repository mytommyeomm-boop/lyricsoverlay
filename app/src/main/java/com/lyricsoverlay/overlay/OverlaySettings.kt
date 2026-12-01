package com.lyricsoverlay.overlay

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Phase 3.1 display modes. MINIMAL is the recommended one for games. */
enum class OverlayMode(val code: Int) {
    /** Current lyric line only, smallest window and background. */
    MINIMAL(0),
    /** Previous, current (highlighted) and next line plus one small song line. */
    COMPACT(1),
    /** Title, artist, several lyric lines and the controls. */
    FULL(2);

    companion object {
        val DEFAULT = MINIMAL
        fun fromCode(code: Int): OverlayMode = entries.firstOrNull { it.code == code } ?: DEFAULT
    }
}

/** One-shot position presets. A pending anchor is resolved to coordinates by the controller, then cleared. */
enum class OverlayAnchor(val code: Int) {
    TOP(0), BOTTOM(1), LEFT(2), RIGHT(3);

    companion object {
        fun fromCode(code: Int): OverlayAnchor? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Everything the user can configure for the floating window. Plain data; [sanitized] keeps every value in its
 * allowed range, so a corrupt preference file can never produce an unusable window.
 *
 * "Enabled" is deliberately NOT stored here: the overlay only starts after an explicit user action and is never
 * restored automatically (no start after boot or after the app restarts).
 */
data class OverlaySettings(
    /** Requested opacity of the dark panel. Click-through can limit what is actually possible (OverlayOpacity). */
    val opacityPercent: Int = DEFAULT_OPACITY,
    val textSizeSp: Int = DEFAULT_TEXT_SIZE,
    /** Width of the expanded window as a percentage of the screen width (also capped, see OverlayGeometry). */
    val widthPercent: Int = DEFAULT_WIDTH,
    val mode: OverlayMode = OverlayMode.DEFAULT,
    val showPrevious: Boolean = true,
    val showNext: Boolean = true,
    val locked: Boolean = false,
    val clickThrough: Boolean = false,
    val posX: Int? = null,
    val posY: Int? = null,
    /** A preset the user asked for that has not been turned into coordinates yet. */
    val anchor: OverlayAnchor? = null,
) {
    val position: IntPoint? get() = if (posX != null && posY != null) IntPoint(posX, posY) else null

    fun withoutPosition(): OverlaySettings = copy(posX = null, posY = null, anchor = null)

    fun sanitized(): OverlaySettings {
        val hasBoth = posX != null && posY != null
        return copy(
            opacityPercent = opacityPercent.coerceIn(MIN_OPACITY, MAX_OPACITY),
            textSizeSp = textSizeSp.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE),
            widthPercent = widthPercent.coerceIn(MIN_WIDTH, MAX_WIDTH),
            posX = if (hasBoth) posX?.coerceIn(0, MAX_POSITION) else null,
            posY = if (hasBoth) posY?.coerceIn(0, MAX_POSITION) else null,
        )
    }

    companion object {
        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 100
        const val DEFAULT_OPACITY = 85
        const val MIN_TEXT_SIZE = 12
        const val MAX_TEXT_SIZE = 28
        const val DEFAULT_TEXT_SIZE = 16
        const val MIN_WIDTH = 50
        const val MAX_WIDTH = 100
        const val DEFAULT_WIDTH = 85
        const val MAX_POSITION = 20_000
        val DEFAULT = OverlaySettings()
    }
}

/** Minimal key-value storage so the load/save logic can be tested without Android. */
interface PrefsBackend {
    fun contains(key: String): Boolean
    fun getInt(key: String, default: Int): Int
    fun getBoolean(key: String, default: Boolean): Boolean
    fun write(ints: Map<String, Int>, bools: Map<String, Boolean>, remove: Set<String>)
}

class SharedPrefsBackend(private val prefs: SharedPreferences) : PrefsBackend {
    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun getInt(key: String, default: Int): Int =
        try {
            prefs.getInt(key, default)
        } catch (e: ClassCastException) {
            default
        }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        try {
            prefs.getBoolean(key, default)
        } catch (e: ClassCastException) {
            default
        }

    override fun write(ints: Map<String, Int>, bools: Map<String, Boolean>, remove: Set<String>) {
        val editor = prefs.edit()
        for ((k, v) in ints) editor.putInt(k, v)
        for ((k, v) in bools) editor.putBoolean(k, v)
        for (k in remove) editor.remove(k)
        editor.apply()
    }
}

object OverlaySettingsCodec {
    const val K_OPACITY = "opacity"
    const val K_TEXT_SIZE = "text_size"
    const val K_WIDTH = "width"
    /** Phase 3 key, read once for migration and removed on the next save. */
    const val K_COMPACT = "compact"
    const val K_MODE = "mode"
    const val K_ANCHOR = "anchor"
    const val K_SHOW_PREV = "show_prev"
    const val K_SHOW_NEXT = "show_next"
    const val K_LOCKED = "locked"
    const val K_CLICK_THROUGH = "click_through"
    const val K_HAS_POS = "has_pos"
    const val K_POS_X = "pos_x"
    const val K_POS_Y = "pos_y"

    fun load(b: PrefsBackend): OverlaySettings {
        val d = OverlaySettings.DEFAULT
        val hasPos = b.getBoolean(K_HAS_POS, false)
        return OverlaySettings(
            opacityPercent = b.getInt(K_OPACITY, d.opacityPercent),
            textSizeSp = b.getInt(K_TEXT_SIZE, d.textSizeSp),
            widthPercent = b.getInt(K_WIDTH, d.widthPercent),
            mode = loadMode(b),
            showPrevious = b.getBoolean(K_SHOW_PREV, d.showPrevious),
            showNext = b.getBoolean(K_SHOW_NEXT, d.showNext),
            locked = b.getBoolean(K_LOCKED, d.locked),
            clickThrough = b.getBoolean(K_CLICK_THROUGH, d.clickThrough),
            posX = if (hasPos) b.getInt(K_POS_X, 0) else null,
            posY = if (hasPos) b.getInt(K_POS_Y, 0) else null,
            anchor = OverlayAnchor.fromCode(b.getInt(K_ANCHOR, -1)),
        ).sanitized()
    }

    /**
     * Phase 3 stored a "compact" flag (header + current line) and defaulted to the full layout. Anyone who saved
     * settings in Phase 3 keeps the closest equivalent (compact -> MINIMAL, otherwise FULL). A fresh install, or an
     * install that never saved anything, gets MINIMAL, the recommended mode for games.
     */
    private fun loadMode(b: PrefsBackend): OverlayMode {
        if (b.contains(K_MODE)) return OverlayMode.fromCode(b.getInt(K_MODE, OverlayMode.DEFAULT.code))
        val savedBefore = b.contains(K_OPACITY) || b.contains(K_COMPACT) || b.contains(K_HAS_POS)
        if (!savedBefore) return OverlayMode.DEFAULT
        return if (b.getBoolean(K_COMPACT, false)) OverlayMode.MINIMAL else OverlayMode.FULL
    }

    fun save(b: PrefsBackend, s: OverlaySettings) {
        val ints = mutableMapOf(
            K_OPACITY to s.opacityPercent,
            K_TEXT_SIZE to s.textSizeSp,
            K_WIDTH to s.widthPercent,
            K_MODE to s.mode.code,
            K_ANCHOR to (s.anchor?.code ?: -1),
        )
        val bools = mutableMapOf(
            K_SHOW_PREV to s.showPrevious,
            K_SHOW_NEXT to s.showNext,
            K_LOCKED to s.locked,
            K_CLICK_THROUGH to s.clickThrough,
        )
        val remove = mutableSetOf(K_COMPACT)
        val p = s.position
        if (p != null) {
            ints[K_POS_X] = p.x
            ints[K_POS_Y] = p.y
            bools[K_HAS_POS] = true
        } else {
            bools[K_HAS_POS] = false
            remove += K_POS_X
            remove += K_POS_Y
        }
        b.write(ints, bools, remove)
    }
}

/** Single source of truth for the overlay settings; the service, the window and the settings screen all use it. */
class OverlaySettingsRepository(private val backend: PrefsBackend) {
    private val _settings = MutableStateFlow(OverlaySettingsCodec.load(backend))
    val settings: StateFlow<OverlaySettings> = _settings.asStateFlow()

    @Synchronized
    fun update(block: (OverlaySettings) -> OverlaySettings) {
        val next = block(_settings.value).sanitized()
        if (next == _settings.value) return
        _settings.value = next
        OverlaySettingsCodec.save(backend, next)
    }

    fun resetPosition() = update { it.withoutPosition() }

    /** Restores every setting, including the window position. */
    fun restoreDefaults() = update { OverlaySettings.DEFAULT }
}
