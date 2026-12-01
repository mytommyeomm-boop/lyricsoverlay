package com.lyricsoverlay

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyricsoverlay.lyrics.LyricsLine
import com.lyricsoverlay.lyrics.LyricsState
import com.lyricsoverlay.lyrics.LyricsSync
import com.lyricsoverlay.lyrics.trackIdOrNull
import com.lyricsoverlay.media.TrackState

private val Warn = Color(0xFFFFB300)
private val Bad = Color(0xFFFF5252)
private val LyricsHeight = 280.dp

@Composable
internal fun LyricsCard(track: TrackState?, state: LyricsState, now: Long, onRetry: () -> Unit) {
    if (track == null) return
    // Never show lyrics that belong to another song.
    val shown = if (state.trackIdOrNull == track.trackId) state else LyricsState.Loading(track.trackId)

    Card {
        Text("Lyrics", color = Cyan, fontWeight = FontWeight.SemiBold)
        when (shown) {
            LyricsState.Idle, is LyricsState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Cyan, strokeWidth = 2.dp)
                    Spacer(Modifier.size(10.dp))
                    Text("Searching for lyrics...", color = Muted, fontSize = 13.sp)
                }
            }
            is LyricsState.NotFound -> {
                Text("Lyrics not found", color = Warn, fontWeight = FontWeight.SemiBold)
                Text(
                    "No lyrics matched \"${track.title}\"" +
                        (if (track.hasArtist) " by ${track.artist}" else "") + ".",
                    color = Muted, fontSize = 12.sp,
                )
                RetryButton(onRetry)
            }
            is LyricsState.Failed -> {
                Text(shown.message, color = Bad, fontSize = 13.sp)
                RetryButton(onRetry)
            }
            is LyricsState.Ready -> ReadyBody(track, shown, now)
        }
    }
}

@Composable
private fun RetryButton(onRetry: () -> Unit) {
    Button(
        onClick = onRetry,
        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
    ) { Text("Retry") }
}

@Composable
private fun ReadyBody(track: TrackState, s: LyricsState.Ready, now: Long) {
    val d = s.data
    when {
        d.hasSynced -> {
            val position = track.positionAt(now)
            if (position == null) {
                Note("This player does not report the playback position, so the lyrics cannot be synced. Showing them without highlighting.")
                PlainText(d.syncedLines.map { it.text }.filter { it.isNotBlank() }.joinToString("\n"))
            } else {
                val active = LyricsSync.activeIndex(d.syncedLines, position)
                key(s.trackId) { SyncedLyrics(d.syncedLines, active) }
            }
        }
        d.plain != null -> {
            Note("Not synced: no timestamps are available for this song, so nothing is highlighted.")
            PlainText(d.plain)
        }
        d.instrumental -> Text("Instrumental track: no lyrics.", color = Muted, fontSize = 13.sp)
        else -> Text("A match was found but it contains no lyrics.", color = Muted, fontSize = 13.sp)
    }
    Text(
        "Source: ${d.provider} · matched \u201C${d.matchedTitle}\u201D by ${d.matchedArtist}" +
            (if (s.fromCache) " · from cache" else ""),
        color = Muted, fontSize = 11.sp,
    )
}

@Composable
private fun Note(text: String) {
    Text(text, color = Warn, fontSize = 12.sp)
}

@Composable
private fun PlainText(text: String) {
    Column(Modifier.fillMaxWidth().height(LyricsHeight).verticalScroll(rememberScrollState())) {
        Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun SyncedLyrics(lines: List<LyricsLine>, activeIndex: Int) {
    val listState = rememberLazyListState()
    // Keep the active line near the top; do not fight the user while they scroll by hand.
    LaunchedEffect(activeIndex) {
        // activeIndex == -1 (seek to before the first line) scrolls back to the top.
        if (!listState.isScrollInProgress) {
            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().height(LyricsHeight),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(lines) { index, line ->
            val active = index == activeIndex
            val color by animateColorAsState(if (active) Cyan else Muted, label = "lyricColor")
            Text(
                text = line.text.ifBlank { "\u266A" },
                color = color,
                fontSize = if (active) 20.sp else 16.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}
