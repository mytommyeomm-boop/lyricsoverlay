package com.lyricsoverlay

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricsoverlay.lyrics.LyricsEngine
import com.lyricsoverlay.media.MediaListenerService
import com.lyricsoverlay.media.MediaTracker
import com.lyricsoverlay.media.TrackState
import com.lyricsoverlay.overlay.OverlayCard
import kotlinx.coroutines.delay

internal val Cyan = Color(0xFF00E5FF)
private val Bg = Color(0xFF0B0F14)
private val CardBg = Color(0xFF151B22)
internal val Muted = Color(0xFF8A96A3)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Cyan, background = Bg, surface = CardBg)
            ) { Phase1Screen() }
        }
    }
}

private fun hasListenerAccess(ctx: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun Phase1Screen() {
    val ctx = LocalContext.current
    val status by MediaTracker.status.collectAsStateWithLifecycle()
    val lyrics by LyricsEngine.state.collectAsStateWithLifecycle()
    var hasAccess by remember { mutableStateOf(hasListenerAccess(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { hasAccess = hasListenerAccess(ctx) }

    // Real reconnect: permission granted but service not bound -> ask the system to rebind.
    LaunchedEffect(hasAccess, status.listenerConnected) {
        if (hasAccess && !status.listenerConnected) MediaListenerService.requestReconnect(ctx)
    }

    val track = status.track
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // Ticks only while a song is actually playing.
    // ...and only while the screen is visible, so a game running with the overlay never wakes this loop.
    var visible by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { visible = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { visible = false }
    LaunchedEffect(track?.isPlaying, track?.trackId, visible) {
        now = SystemClock.elapsedRealtime()
        while (visible && track?.isPlaying == true) {
            delay(250) // fine enough for line highlighting; ticks only while a song plays
            now = SystemClock.elapsedRealtime()
        }
    }

    // Centered with a maximum width so tablets and landscape phones do not get stretched cards.
    Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.TopCenter) {
    Column(
        Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Lyrics Overlay", color = Cyan, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Song detection · synced lyrics · floating window", color = Muted, fontSize = 13.sp)

        ConnectionCard(hasAccess, status.listenerConnected, track != null, status.pendingApps) {
            ctx.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        NowPlayingCard(track, now)

        LyricsCard(track, lyrics, now) { LyricsEngine.retry() }

        OverlayCard()

        if (status.otherSessions.isNotEmpty()) {
            Card {
                Text("Other active players (not supported):", color = Muted, fontSize = 12.sp)
                Text(status.otherSessions.joinToString(), color = Color.White, fontSize = 13.sp)
            }
        }

        Card {
            Text("Notes", color = Cyan, fontWeight = FontWeight.SemiBold)
            Text(
                "YouTube (not Music) only exposes a media session while it plays in the background " +
                    "or Picture-in-Picture. Background playback needs YouTube Premium or a region/app " +
                    "setting that allows it. Some players do not report playback position; this app " +
                    "shows \"unavailable\" instead of guessing.",
                color = Muted, fontSize = 12.sp,
            )
        }

        Card {
            Text("Event log (real events)", color = Cyan, fontWeight = FontWeight.SemiBold)
            if (status.log.isEmpty()) Text("No events yet", color = Muted, fontSize = 12.sp)
            status.log.forEach { Text(it, color = Color.White, fontSize = 12.sp) }
        }

        Text("Lyrics Overlay v${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 11.sp)
    }
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun ConnectionCard(
    hasAccess: Boolean,
    connected: Boolean,
    hasTrack: Boolean,
    pendingApps: List<String>,
    onOpenSettings: () -> Unit,
) {
    val (color, text) = when {
        !hasAccess -> Color(0xFFFF5252) to "Disconnected: Notification Access not granted"
        !connected -> Color(0xFFFFB300) to "Access granted, but the listener is not bound yet. Reconnecting..."
        !hasTrack && pendingApps.isNotEmpty() ->
            Color(0xFFFFB300) to "Connected: ${pendingApps.joinToString()} has a session but gives no song info yet"
        !hasTrack -> Color(0xFF00E676) to "Connected: no supported player is active (play Spotify / YouTube / YouTube Music)"
        else -> Color(0xFF00E676) to "Connected: reading media session"
    }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.size(8.dp))
            Text(text, color = Color.White, fontSize = 14.sp)
        }
        if (!hasAccess || !connected) {
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
            ) { Text("Open Notification Access settings") }
        }
    }
}

@Composable
private fun NowPlayingCard(track: TrackState?, now: Long) {
    val artBitmap = remember(track?.artwork) { track?.artwork?.asImageBitmap() }
    Card {
        if (track == null) {
            Text("Nothing detected", color = Muted)
            return@Card
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (artBitmap != null) {
                Image(
                    bitmap = artBitmap,
                    contentDescription = "Album artwork",
                    modifier = Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(track.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(track.artist.ifBlank { "Unknown artist" }, color = Cyan, fontSize = 14.sp)
                track.album?.let { Text(it, color = Muted, fontSize = 12.sp) }
                Text(
                    "${track.appName} · ${track.stateLabel}",
                    color = Muted, fontSize = 12.sp,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val pos = track.positionAt(now)
        val dur = track.durationMs
        when {
            pos == null -> Text("Position unavailable from this player", color = Color(0xFFFFB300), fontSize = 12.sp)
            dur != null -> {
                LinearProgressIndicator(
                    progress = { (pos.toFloat() / dur).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = Cyan,
                )
                Text("${fmt(pos)} / ${fmt(dur)}", color = Muted, fontSize = 12.sp)
            }
            else -> Text("${fmt(pos)} (duration unavailable)", color = Muted, fontSize = 12.sp)
        }
    }
}
