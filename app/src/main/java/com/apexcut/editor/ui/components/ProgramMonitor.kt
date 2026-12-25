package com.apexcut.editor.ui.components

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.apexcut.editor.model.PlaybackQuality
import com.apexcut.editor.model.SequenceSettings
import com.apexcut.editor.ui.theme.PremiereColors
import com.apexcut.editor.ui.theme.formatTimecode

@Composable
fun ProgramMonitor(
    modifier: Modifier = Modifier,
    sequence: SequenceSettings,
    playheadUs: Long,
    totalDurationUs: Long,
    isPlaying: Boolean,
    shuttleRate: Float,
    quality: PlaybackQuality,
    loopEnabled: Boolean,
    safeMarginsVisible: Boolean,
    onSurfaceReady: (Surface?, Int, Int) -> Unit,
    onTogglePlay: () -> Unit,
    onStepFrame: (Int) -> Unit,
    onShuttleReverse: () -> Unit,
    onShuttleForward: () -> Unit,
    onJumpStart: () -> Unit,
    onJumpEnd: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleSafeMargins: () -> Unit,
    onCycleQuality: () -> Unit,
    onAddMarker: () -> Unit,
    onMarkIn: () -> Unit,
    onMarkOut: () -> Unit
) {
    val aspect = (sequence.width.toFloat() / sequence.height.coerceAtLeast(1)).coerceIn(0.45f, 2.6f)
    val surfaceHolder = remember { object { var surface: Surface? = null } }

    DisposableEffect(Unit) {
        onDispose {
            onSurfaceReady(null, 0, 0)
            surfaceHolder.surface?.release()
            surfaceHolder.surface = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(PremiereColors.BgRoot)
            .border(1.dp, PremiereColors.Border)
    ) {
        // Header strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(PremiereColors.BgPanelAlt)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Program: ${sequence.name}",
                color = PremiereColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            if (isPlaying && shuttleRate != 1f) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(PremiereColors.AccentAmber.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text("${shuttleRate}×", color = PremiereColors.AccentAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(6.dp))
            }
            Text(
                "${sequence.width}×${sequence.height} • ${sequence.frameRate.toInt()}fps",
                color = PremiereColors.TextMuted,
                fontSize = 10.sp
            )
        }

        // OpenGL ES Live Composited Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0A0A0C))
                .padding(6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                    .fillMaxSize()
                    .border(1.dp, Color(0xFF282830))
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    surfaceHolder.surface?.release()
                                    val s = Surface(st)
                                    surfaceHolder.surface = s
                                    onSurfaceReady(s, w, h)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                    val s = surfaceHolder.surface ?: Surface(st).also { surfaceHolder.surface = it }
                                    onSurfaceReady(s, w, h)
                                }
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    onSurfaceReady(null, 0, 0)
                                    surfaceHolder.surface?.release()
                                    surfaceHolder.surface = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }
                        }
                    }
                )

                // Optional Premiere Action/Title Safe Margins overlay
                if (safeMarginsVisible) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val actionPadX = size.width * 0.05f
                        val actionPadY = size.height * 0.05f
                        drawRect(
                            color = Color.White.copy(alpha = 0.22f),
                            topLeft = Offset(actionPadX, actionPadY),
                            size = Size(size.width - actionPadX * 2, size.height - actionPadY * 2),
                            style = Stroke(width = 1f)
                        )
                        val titlePadX = size.width * 0.10f
                        val titlePadY = size.height * 0.10f
                        drawRect(
                            color = Color(0xFF38A1FF).copy(alpha = 0.24f),
                            topLeft = Offset(titlePadX, titlePadY),
                            size = Size(size.width - titlePadX * 2, size.height - titlePadY * 2),
                            style = Stroke(width = 1f)
                        )
                        // Center crosshair
                        drawLine(Color.White.copy(alpha = 0.25f), Offset(size.width / 2f - 8f, size.height / 2f), Offset(size.width / 2f + 8f, size.height / 2f))
                        drawLine(Color.White.copy(alpha = 0.25f), Offset(size.width / 2f, size.height / 2f - 8f), Offset(size.width / 2f, size.height / 2f + 8f))
                    }
                }
            }
        }

        // Transport & Timecode Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(PremiereColors.BgPanel)
                .border(width = 1.dp, color = PremiereColors.Border)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Current Timecode
            Text(
                text = formatTimecode(playheadUs, sequence.frameRate),
                color = PremiereColors.Playhead,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )

            Spacer(Modifier.weight(1f))

            // Transport Controls (Premiere J/K/L + Frame step + In/Out + Marker)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextBtn("[", "Mark In", onMarkIn)
                TextBtn("]", "Mark Out", onMarkOut)
                IconButton(onClick = onAddMarker, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.BookmarkAdd, "Marker", tint = PremiereColors.AccentGreen, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onJumpStart, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.SkipPrevious, "Start", tint = PremiereColors.TextPrimary, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onShuttleReverse, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.FastRewind, "Shuttle Reverse (J)", tint = PremiereColors.TextPrimary, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = { onStepFrame(-1) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.ChevronLeft, "Step -1 Frame", tint = PremiereColors.TextPrimary, modifier = Modifier.size(19.dp))
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(PremiereColors.AccentBlue)
                        .clickable { onTogglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = { onStepFrame(1) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.ChevronRight, "Step +1 Frame", tint = PremiereColors.TextPrimary, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onShuttleForward, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.FastForward, "Shuttle Forward (L)", tint = PremiereColors.TextPrimary, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onJumpEnd, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.SkipNext, "End", tint = PremiereColors.TextPrimary, modifier = Modifier.size(17.dp))
                }
            }

            Spacer(Modifier.weight(1f))

            // Loop / Safe Margins / Quality / Total Duration
            IconButton(onClick = onToggleLoop, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Loop, "Loop", tint = if (loopEnabled) PremiereColors.AccentBlue else PremiereColors.TextMuted, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = onToggleSafeMargins, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.GridOn, "Safe Margins", tint = if (safeMarginsVisible) PremiereColors.AccentCyan else PremiereColors.TextMuted, modifier = Modifier.size(15.dp))
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(PremiereColors.BgSurface)
                    .clickable { onCycleQuality() }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(quality.label, color = PremiereColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatTimecode(totalDurationUs, sequence.frameRate),
                color = PremiereColors.TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun TextBtn(label: String, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(PremiereColors.BgSurface)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = PremiereColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
