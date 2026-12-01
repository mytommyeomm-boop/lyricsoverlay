package com.lyricsoverlay.overlay

import com.lyricsoverlay.lyrics.LyricsData
import com.lyricsoverlay.lyrics.LyricsLine
import com.lyricsoverlay.lyrics.LyricsState

internal class FakePrefs : PrefsBackend {
    val ints = mutableMapOf<String, Int>()
    val bools = mutableMapOf<String, Boolean>()
    var writes = 0

    override fun contains(key: String) = ints.containsKey(key) || bools.containsKey(key)
    override fun getInt(key: String, default: Int) = ints[key] ?: default
    override fun getBoolean(key: String, default: Boolean) = bools[key] ?: default
    override fun write(ints: Map<String, Int>, bools: Map<String, Boolean>, remove: Set<String>) {
        writes++
        this.ints.putAll(ints)
        this.bools.putAll(bools)
        remove.forEach { this.ints.remove(it); this.bools.remove(it) }
    }
}

internal fun lyricsData(
    lines: List<Pair<Long, String>> = emptyList(),
    plain: String? = null,
    instrumental: Boolean = false,
) = LyricsData(
    provider = "LRCLIB",
    matchedTitle = "Song",
    matchedArtist = "Artist",
    matchedDurationSec = 200.0,
    instrumental = instrumental,
    syncedRaw = if (lines.isEmpty()) null else "raw",
    syncedLines = lines.map { LyricsLine(it.first, it.second) },
    plain = plain,
)

internal fun ready(trackId: Long, data: LyricsData) = LyricsState.Ready(trackId, data, fromCache = false)

internal val threeLines = lyricsData(listOf(1_000L to "one", 2_000L to "two", 3_000L to "three"))

/** Records what the controller asked the window to do. It proves the controller logic, not Android behaviour. */
internal class FakeHost(var size: WindowSize = WindowSize(800, 300)) : OverlayWindowHost {
    override var interactions: OverlayInteractions? = null
    override var isAttached = false

    var attachResult = AttachResult.OK
    var prepareCalls = 0
    var attachCalls = 0
    var detachCalls = 0
    var attachedNow = 0
    var maxAttached = 0
    var lastAttach: IntPoint? = null
    var lastPrepareContent: OverlayContent? = null
    var failApply = false
    var failMove = false
    var failContent = false
    var failControls = false
    val controlsCalls = mutableListOf<Boolean>()
    val applied = mutableListOf<Pair<OverlaySettings, Boolean>>()
    val contents = mutableListOf<OverlayContent>()
    val moves = mutableListOf<IntPoint>()

    override fun prepare(settings: OverlaySettings, minimized: Boolean, content: OverlayContent): WindowSize {
        prepareCalls++
        lastPrepareContent = content
        return size
    }

    override fun attach(x: Int, y: Int): AttachResult {
        attachCalls++
        if (attachResult == AttachResult.OK) {
            isAttached = true
            attachedNow++
            maxAttached = maxOf(maxAttached, attachedNow)
            lastAttach = IntPoint(x, y)
        }
        return attachResult
    }

    override fun detach() {
        detachCalls++
        if (isAttached) {
            isAttached = false
            attachedNow--
        }
    }

    override fun apply(settings: OverlaySettings, minimized: Boolean): Boolean {
        applied += settings to minimized
        return !failApply
    }

    override fun showContent(content: OverlayContent): Boolean {
        contents += content
        return !failContent
    }

    override fun moveTo(x: Int, y: Int): Boolean {
        moves += IntPoint(x, y)
        return !failMove
    }

    override fun setControlsVisible(visible: Boolean): Boolean {
        controlsCalls += visible
        return !failControls
    }

    override fun windowSize() = size
}

internal class RecordingListener : OverlayController.Listener {
    var closed = 0
    var permissionLost = 0
    val failures = mutableListOf<String>()
    val notices = mutableListOf<String>()
    override fun onClosedByUser() { closed++ }
    override fun onPermissionLost() { permissionLost++ }
    override fun onFailure(message: String) { failures += message }
    override fun onNotice(message: String) { notices += message }
}

internal class ControllerRig(
    val prefs: FakePrefs = FakePrefs(),
    var granted: Boolean = true,
    val host: FakeHost = FakeHost(),
    var screen: ScreenBounds = ScreenBounds(1080, 2400),
) {
    val repo = OverlaySettingsRepository(prefs)
    val listener = RecordingListener()
    val controller = OverlayController(repo, { granted }, host, { screen }, listener)
}
