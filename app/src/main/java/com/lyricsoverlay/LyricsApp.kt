package com.lyricsoverlay

import android.app.Application
import com.lyricsoverlay.lyrics.LyricsEngine
import com.lyricsoverlay.overlay.OverlayRuntime

class LyricsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LyricsEngine.init(this)
        OverlayRuntime.init(this)
    }
}
