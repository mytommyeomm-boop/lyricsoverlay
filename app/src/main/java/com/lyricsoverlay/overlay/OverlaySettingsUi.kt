package com.lyricsoverlay.overlay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricsoverlay.Card
import com.lyricsoverlay.Cyan
import com.lyricsoverlay.Muted
import kotlin.math.roundToInt

private val Warn = Color(0xFFFFB300)
private val Bad = Color(0xFFFF5252)

/** The "Floating lyrics" section of the main screen. Starting the overlay is always an explicit tap here. */
@Composable
fun OverlayCard() {
    val ctx = LocalContext.current
    val repo = OverlayRuntime.settings
    val s by repo.settings.collectAsStateWithLifecycle()
    val status by OverlayRuntime.status.collectAsStateWithLifecycle()
    val checker = remember { OverlayPermission.system(ctx) }

    var canDraw by remember { mutableStateOf(OverlayPermission.isGranted(checker)) }
    var needsPermission by remember { mutableStateOf(false) }
    var notificationsGranted by remember { mutableStateOf(notificationPermissionGranted(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canDraw = OverlayPermission.isGranted(checker)
        notificationsGranted = notificationPermissionGranted(ctx)
        if (canDraw) needsPermission = false // the user must still tap the switch: nothing starts by itself
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsGranted = it
    }

    Card {
        Text("Floating lyrics", color = Cyan, fontWeight = FontWeight.SemiBold)
        Text(
            "Shows the current lyric line in a small window above other apps and games. " +
                "It only reads the lyrics this app already loaded.",
            color = Muted, fontSize = 12.sp,
        )

        SwitchRow("Show floating lyrics", status.running) { on ->
            if (on) {
                when (OverlayLauncher.start(ctx)) {
                    OverlayStartCoordinator.Result.NEEDS_PERMISSION -> needsPermission = true
                    OverlayStartCoordinator.Result.STARTED -> needsPermission = false
                    OverlayStartCoordinator.Result.START_FAILED -> Unit // the reason is in status.error
                }
            } else {
                OverlayLauncher.stop(ctx)
            }
        }

        if (needsPermission || !canDraw) {
            Text(
                if (needsPermission) "Android needs your permission to draw over other apps."
                else "Permission \"Display over other apps\" is not granted yet.",
                color = Warn, fontSize = 13.sp,
            )
            Text(
                "Tap the button, find Lyrics Overlay in the list, switch it on, then come back and turn the switch above on again.",
                color = Muted, fontSize = 12.sp,
            )
            Button(
                onClick = { openOverlayPermission(ctx) },
                colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Color.Black),
            ) { Text("Open overlay permission settings") }
        }

        if (!status.running) {
            when (status.lastStopReason) {
                OverlayStopReason.PERMISSION ->
                    Text("The overlay stopped because the overlay permission is missing or was revoked.", color = Bad, fontSize = 13.sp)
                OverlayStopReason.ERROR ->
                    Text(status.error ?: "The overlay stopped because of an error.", color = Bad, fontSize = 13.sp)
                else -> Unit
            }
        }

        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            Text(
                "Optional: allow notifications to get \"Close\" and \"Click-through\" buttons in the notification shade. " +
                    "The overlay works without it.",
                color = Muted, fontSize = 12.sp,
            )
            OutlinedButton(onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Allow notifications", color = Cyan)
            }
        }

        Text("Appearance", color = Cyan, fontWeight = FontWeight.SemiBold)
        SliderRow("Window opacity", "${s.opacityPercent}%", s.opacityPercent.toFloat(),
            OverlaySettings.MIN_OPACITY.toFloat()..OverlaySettings.MAX_OPACITY.toFloat()) { v ->
            repo.update { it.copy(opacityPercent = v.roundToInt()) }
        }
        SliderRow("Text size", "${s.textSizeSp} sp", s.textSizeSp.toFloat(),
            OverlaySettings.MIN_TEXT_SIZE.toFloat()..OverlaySettings.MAX_TEXT_SIZE.toFloat()) { v ->
            repo.update { it.copy(textSizeSp = v.roundToInt()) }
        }
        SliderRow("Window width", "${s.widthPercent}% of screen", s.widthPercent.toFloat(),
            OverlaySettings.MIN_WIDTH.toFloat()..OverlaySettings.MAX_WIDTH.toFloat()) { v ->
            repo.update { it.copy(widthPercent = v.roundToInt()) }
        }
        SwitchRow("Compact mode (current line only)", s.compact) { v -> repo.update { it.copy(compact = v) } }
        SwitchRow("Show previous line", s.showPrevious) { v -> repo.update { it.copy(showPrevious = v) } }
        SwitchRow("Show next line", s.showNext) { v -> repo.update { it.copy(showNext = v) } }

        Text("Behaviour", color = Cyan, fontWeight = FontWeight.SemiBold)
        SwitchRow("Lock window position", s.locked) { v -> repo.update { it.copy(locked = v) } }
        SwitchRow("Click-through (touches pass to the app below)", s.clickThrough) { v ->
            repo.update { it.copy(clickThrough = v) }
        }
        if (s.clickThrough) {
            Text(
                "While click-through is on the window cannot be touched. Turn it off here, or with the " +
                    "\"Make interactive\" button in the notification. Window opacity is also limited to 80% " +
                    "so Android lets touches through.",
                color = Warn, fontSize = 12.sp,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { repo.resetPosition() }) { Text("Reset position", color = Cyan) }
            OutlinedButton(onClick = { repo.restoreDefaults() }) { Text("Restore defaults", color = Cyan) }
        }
    }
}

private fun notificationPermissionGranted(ctx: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun openOverlayPermission(ctx: android.content.Context) {
    try {
        ctx.startActivity(OverlayPermission.settingsIntent(ctx.packageName))
    } catch (e: ActivityNotFoundException) {
        try {
            ctx.startActivity(OverlayPermission.appDetailsIntent(ctx.packageName))
        } catch (e2: ActivityNotFoundException) {
            Toast.makeText(ctx, "Open Settings > Apps > Lyrics Overlay > Display over other apps", Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Cyan),
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.White, fontSize = 14.sp)
        Text(valueText, color = Muted, fontSize = 13.sp)
    }
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Cyan),
    )
}
