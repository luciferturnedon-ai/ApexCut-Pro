package com.apexcut.editor.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apexcut.editor.engine.SlowMotionEngine
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TimelineTrack
import com.apexcut.editor.model.ToolMode
import com.apexcut.editor.model.TrackType
import com.apexcut.editor.model.TransitionType
import com.apexcut.editor.ui.theme.PremiereColors
import kotlin.math.roundToInt

private val HEADER_WIDTH_DP = 112.dp
private val RULER_HEIGHT_DP = 28.dp

@Composable
fun TimelinePanel(
    modifier: Modifier = Modifier,
    project: Project,
    selectedClipId: String?,
    playheadUs: Long,
    activeTool: ToolMode,
    snapEnabled: Boolean,
    zoomPxPerSec: Float,
    canPasteAttrs: Boolean,
    thumbnails: Map<String, Bitmap>,
    waveforms: Map<String, FloatArray>,
    onSelectTool: (ToolMode) -> Unit,
    onSelectClip: (String?) -> Unit,
    onSeek: (Long) -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onSplitClipAt: (String, Long) -> Unit,
    onDelete: (Boolean) -> Unit,
    onDuplicate: () -> Unit,
    onUnlink: () -> Unit,
    onCopyAttrs: () -> Unit,
    onPasteAttrs: () -> Unit,
    onToggleSnap: () -> Unit,
    onAddTrack: (TrackType) -> Unit,
    onZoomChange: (Float) -> Unit,
    onToggleTrackMute: (String) -> Unit,
    onToggleTrackSolo: (String) -> Unit,
    onToggleTrackLock: (String) -> Unit,
    onToggleTrackVisible: (String) -> Unit,
    onToggleTrackVoice: (String) -> Unit,
    onMoveClip: (String, Long, String?) -> Unit,
    onTrimIn: (String, Long) -> Unit,
    onTrimOut: (String, Long) -> Unit,
    onSlipClip: (String, Long) -> Unit,
    onSnapshotHistory: () -> Unit
) {
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    val density = LocalDensity.current

    val totalSec = ((project.durationUs / 1_000_000f) + 12f).coerceAtLeast(30f)
    val contentWidthPx = totalSec * zoomPxPerSec
    val contentWidthDp = with(density) { contentWidthPx.toDp() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PremiereColors.BgPanel)
            .border(1.dp, PremiereColors.Border)
    ) {
        // Premiere Timeline Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .background(PremiereColors.BgPanelAlt)
                .border(1.dp, PremiereColors.Border)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Tool Mode buttons (V, A, B, C, Y, P, H, T)
            ToolMode.entries.forEach { tool ->
                val sel = tool == activeTool
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (sel) PremiereColors.AccentBlue else PremiereColors.BgSurface)
                        .clickable { onSelectTool(tool) }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        "${tool.shortcut} · ${tool.label.substringBefore(' ')}",
                        color = if (sel) Color.White else PremiereColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }

            DividerV()

            ToolbarIconBtn(Icons.Default.ContentCut, "Split at Playhead", PremiereColors.AccentCyan, onSplitAtPlayhead)
            ToolbarIconBtn(Icons.Default.Delete, "Delete Clip", PremiereColors.TextPrimary) { onDelete(false) }
            ToolbarIconBtn(Icons.Default.DeleteSweep, "Ripple Delete", PremiereColors.AccentRed) { onDelete(true) }
            ToolbarIconBtn(Icons.Default.ContentCopy, "Duplicate Clip", PremiereColors.TextPrimary, onDuplicate)
            ToolbarIconBtn(Icons.Default.LinkOff, "Unlink A/V", PremiereColors.TextPrimary, onUnlink)
            ToolbarIconBtn(Icons.Default.ContentPaste, "Paste Attributes", if (canPasteAttrs) PremiereColors.AccentAmber else PremiereColors.TextMuted, onPasteAttrs)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(PremiereColors.BgSurface)
                    .clickable { onCopyAttrs() }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text("Copy FX", color = PremiereColors.TextPrimary, fontSize = 9.5.sp)
            }

            DividerV()

            // Snap Magnet toggle
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (snapEnabled) PremiereColors.AccentBlueDim else PremiereColors.BgSurface)
                    .border(1.dp, if (snapEnabled) PremiereColors.AccentBlue else Color.Transparent, RoundedCornerShape(4.dp))
                    .clickable { onToggleSnap() }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text("Snap", color = if (snapEnabled) PremiereColors.AccentCyan else PremiereColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }

            DividerV()

            // Dynamic stacked Track Add buttons
            SmallActionChip("+ V Track", PremiereColors.AccentBlue) { onAddTrack(TrackType.VIDEO) }
            SmallActionChip("+ A Track", PremiereColors.AccentGreen) { onAddTrack(TrackType.AUDIO) }

            Spacer(Modifier.width(10.dp))
            Text("Zoom", color = PremiereColors.TextMuted, fontSize = 10.sp)
            Slider(
                value = zoomPxPerSec,
                onValueChange = onZoomChange,
                valueRange = 24f..320f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = PremiereColors.AccentBlue,
                    inactiveTrackColor = PremiereColors.BgSurface
                ),
                modifier = Modifier.width(100.dp).height(22.dp)
            )
        }

        // Ruler row + Header spacer
        Row(modifier = Modifier.fillMaxWidth().height(RULER_HEIGHT_DP)) {
            Box(
                modifier = Modifier
                    .width(HEADER_WIDTH_DP)
                    .fillMaxHeight()
                    .background(PremiereColors.BgTrackHeader)
                    .border(1.dp, PremiereColors.Border),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    "  ${project.tracks.count { it.type == TrackType.VIDEO }}V / ${project.tracks.count { it.type == TrackType.AUDIO }}A",
                    color = PremiereColors.TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Scrollable Timecode Ruler
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(hScroll)
                    .background(Color(0xFF141418))
                    .pointerInput(zoomPxPerSec) {
                        detectTapGestures { offset ->
                            onSeek(((offset.x / zoomPxPerSec) * 1_000_000f).toLong())
                        }
                    }
                    .pointerInput(zoomPxPerSec) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            onSeek(((change.position.x / zoomPxPerSec) * 1_000_000f).toLong())
                        }
                    }
            ) {
                Canvas(modifier = Modifier.width(contentWidthDp).fillMaxHeight()) {
                    // Work Area bar
                    val inUs = project.workAreaInUs
                    val outUs = project.workAreaOutUs
                    if (inUs != null && outUs != null && outUs > inUs) {
                        val x1 = (inUs / 1_000_000f) * zoomPxPerSec
                        val x2 = (outUs / 1_000_000f) * zoomPxPerSec
                        drawRect(
                            color = PremiereColors.AccentCyan.copy(alpha = 0.22f),
                            topLeft = Offset(x1, 0f),
                            size = androidx.compose.ui.geometry.Size(x2 - x1, 6f)
                        )
                    }

                    // Major & minor ticks
                    val secStep = when {
                        zoomPxPerSec >= 140f -> 1
                        zoomPxPerSec >= 60f -> 2
                        else -> 5
                    }
                    var sec = 0
                    while (sec <= totalSec.toInt()) {
                        val x = sec * zoomPxPerSec
                        drawLine(PremiereColors.TextMuted, Offset(x, size.height * 0.42f), Offset(x, size.height), strokeWidth = 1.2f)
                        // Half-second minor tick
                        val mx = (sec + secStep * 0.5f) * zoomPxPerSec
                        if (mx < size.width) {
                            drawLine(PremiereColors.Border, Offset(mx, size.height * 0.72f), Offset(mx, size.height), strokeWidth = 1f)
                        }
                        sec += secStep
                    }

                    // Markers
                    project.markers.forEach { m ->
                        val mx = (m.timeUs / 1_000_000f) * zoomPxPerSec
                        val path = Path().apply {
                            moveTo(mx - 5f, 2f)
                            lineTo(mx + 5f, 2f)
                            lineTo(mx + 5f, 11f)
                            lineTo(mx, 17f)
                            lineTo(mx - 5f, 11f)
                            close()
                        }
                        drawPath(path, color = Color(m.color.argbHex))
                    }

                    // Playhead cap
                    val px = (playheadUs / 1_000_000f) * zoomPxPerSec
                    val head = Path().apply {
                        moveTo(px - 7f, 0f)
                        lineTo(px + 7f, 0f)
                        lineTo(px + 7f, 12f)
                        lineTo(px, 21f)
                        lineTo(px - 7f, 12f)
                        close()
                    }
                    drawPath(head, color = PremiereColors.Playhead)
                }

                // Timecode labels overlay
                val secStep = when {
                    zoomPxPerSec >= 140f -> 1
                    zoomPxPerSec >= 60f -> 2
                    else -> 5
                }
                var sec = 0
                while (sec <= totalSec.toInt()) {
                    val xPx = (sec * zoomPxPerSec).roundToInt() + 4
                    Text(
                        text = "%02d:%02d".format(sec / 60, sec % 60),
                        color = PremiereColors.TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.5.sp,
                        modifier = Modifier.offset { IntOffset(xPx, 1) }
                    )
                    sec += secStep
                }
            }
        }

        // Scrollable stacked Video & Audio Track Rows + Playhead needle
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(vScroll)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                // Sticky Track Headers Column
                Column(modifier = Modifier.width(HEADER_WIDTH_DP)) {
                    project.tracks.forEach { track ->
                        TrackHeaderCell(
                            track = track,
                            onToggleMute = { onToggleTrackMute(track.id) },
                            onToggleSolo = { onToggleTrackSolo(track.id) },
                            onToggleLock = { onToggleTrackLock(track.id) },
                            onToggleVisible = { onToggleTrackVisible(track.id) },
                            onToggleVoice = { onToggleTrackVoice(track.id) }
                        )
                    }
                }

                // Horizontally scrollable Track Lanes + Playhead
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll)
                ) {
                    Column(modifier = Modifier.width(contentWidthDp)) {
                        project.tracks.forEach { track ->
                            TrackLaneRow(
                                track = track,
                                selectedClipId = selectedClipId,
                                activeTool = activeTool,
                                zoomPxPerSec = zoomPxPerSec,
                                thumbnails = thumbnails,
                                waveforms = waveforms,
                                onSelectClip = onSelectClip,
                                onSplitClipAt = onSplitClipAt,
                                onMoveClip = onMoveClip,
                                onTrimIn = onTrimIn,
                                onTrimOut = onTrimOut,
                                onSlipClip = onSlipClip,
                                onSnapshotHistory = onSnapshotHistory,
                                onTapEmpty = { xPx ->
                                    onSelectClip(null)
                                    onSeek(((xPx / zoomPxPerSec) * 1_000_000f).toLong())
                                }
                            )
                        }
                    }

                    // Continuous Vertical Playhead Line spanning all tracks
                    val playheadX = ((playheadUs / 1_000_000f) * zoomPxPerSec).roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(playheadX, 0) }
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(PremiereColors.Playhead)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackHeaderCell(
    track: TimelineTrack,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleVisible: () -> Unit,
    onToggleVoice: () -> Unit
) {
    val isVideo = track.type == TrackType.VIDEO
    val badgeColor = if (isVideo) PremiereColors.AccentBlue else PremiereColors.AccentGreen

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(track.heightDp.dp)
            .background(PremiereColors.BgTrackHeader)
            .border(0.5.dp, PremiereColors.Border)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(24.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(badgeColor.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Text(track.name, color = badgeColor, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.width(5.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                HeaderChip(
                    label = if (isVideo) "S" else "M",
                    active = if (isVideo) track.solo else track.muted,
                    activeColor = if (isVideo) PremiereColors.AccentAmber else PremiereColors.AccentRed,
                    onClick = if (isVideo) onToggleSolo else onToggleMute
                )
                if (!isVideo) {
                    HeaderChip("S", track.solo, PremiereColors.AccentAmber, onToggleSolo)
                }
                Icon(
                    imageVector = if (track.locked) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = "Lock",
                    tint = if (track.locked) PremiereColors.AccentAmber else PremiereColors.TextMuted,
                    modifier = Modifier.size(14.dp).clickable { onToggleLock() }
                )
                if (isVideo) {
                    Icon(
                        imageVector = if (track.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = "Visible",
                        tint = if (track.visible) PremiereColors.TextPrimary else PremiereColors.TextMuted,
                        modifier = Modifier.size(14.dp).clickable { onToggleVisible() }
                    )
                }
            }
            if (!isVideo) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (track.isVoiceTrack) PremiereColors.AccentCyan.copy(alpha = 0.25f) else Color.Transparent)
                        .clickable { onToggleVoice() }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        if (track.isVoiceTrack) "VOX SC" else "Audio",
                        color = if (track.isVoiceTrack) PremiereColors.AccentCyan else PremiereColors.TextMuted,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Text(
                    if (track.clips.isEmpty()) "Empty" else "${track.clips.size} clip(s)",
                    color = PremiereColors.TextMuted,
                    fontSize = 8.5.sp
                )
            }
        }
    }
}

@Composable
private fun TrackLaneRow(
    track: TimelineTrack,
    selectedClipId: String?,
    activeTool: ToolMode,
    zoomPxPerSec: Float,
    thumbnails: Map<String, Bitmap>,
    waveforms: Map<String, FloatArray>,
    onSelectClip: (String?) -> Unit,
    onSplitClipAt: (String, Long) -> Unit,
    onMoveClip: (String, Long, String?) -> Unit,
    onTrimIn: (String, Long) -> Unit,
    onTrimOut: (String, Long) -> Unit,
    onSlipClip: (String, Long) -> Unit,
    onSnapshotHistory: () -> Unit,
    onTapEmpty: (Float) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(track.heightDp.dp)
            .background(if (track.type == TrackType.VIDEO) Color(0xFF17171C) else Color(0xFF131817))
            .border(0.5.dp, PremiereColors.Border)
            .pointerInput(Unit) {
                detectTapGestures { offset -> onTapEmpty(offset.x) }
            }
    ) {
        track.clips.forEach { clip ->
            TimelineClipItem(
                clip = clip,
                isSelected = clip.id == selectedClipId,
                trackLocked = track.locked,
                activeTool = activeTool,
                zoomPxPerSec = zoomPxPerSec,
                trackHeightDp = track.heightDp,
                thumbnail = thumbnails[clip.assetId],
                waveform = waveforms[clip.assetId],
                onTap = { tapX ->
                    if (activeTool == ToolMode.RAZOR) {
                        val splitUs = clip.timelineStartUs + ((tapX / zoomPxPerSec) * 1_000_000f).toLong()
                        onSplitClipAt(clip.id, splitUs)
                    } else {
                        onSelectClip(clip.id)
                    }
                },
                onDragDelta = { dx ->
                    if (activeTool == ToolMode.SLIP) {
                        val deltaUs = ((dx / zoomPxPerSec) * 1_000_000f).toLong()
                        onSlipClip(clip.id, deltaUs)
                    } else {
                        val deltaUs = ((dx / zoomPxPerSec) * 1_000_000f).toLong()
                        onMoveClip(clip.id, (clip.timelineStartUs + deltaUs).coerceAtLeast(0L), null)
                    }
                },
                onTrimInDelta = { dx ->
                    val deltaUs = ((dx / zoomPxPerSec) * 1_000_000f).toLong()
                    onTrimIn(clip.id, clip.timelineStartUs + deltaUs)
                },
                onTrimOutDelta = { dx ->
                    val deltaUs = ((dx / zoomPxPerSec) * 1_000_000f).toLong()
                    onTrimOut(clip.id, clip.timelineEndUs + deltaUs)
                },
                onDragStart = onSnapshotHistory
            )
        }
    }
}

@Composable
private fun TimelineClipItem(
    clip: TimelineClip,
    isSelected: Boolean,
    trackLocked: Boolean,
    activeTool: ToolMode,
    zoomPxPerSec: Float,
    trackHeightDp: Float,
    thumbnail: Bitmap?,
    waveform: FloatArray?,
    onTap: (Float) -> Unit,
    onDragDelta: (Float) -> Unit,
    onTrimInDelta: (Float) -> Unit,
    onTrimOutDelta: (Float) -> Unit,
    onDragStart: () -> Unit
) {
    val density = LocalDensity.current
    val xPx = ((clip.timelineStartUs / 1_000_000f) * zoomPxPerSec).roundToInt()
    val wPx = ((clip.timelineDurationUs / 1_000_000f) * zoomPxPerSec).coerceAtLeast(24f)
    val wDp = with(density) { wPx.toDp() }
    val baseColor = Color(clip.colorTagHex)

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx, 3) }
            .width(wDp)
            .height((trackHeightDp - 6f).dp)
            .clip(RoundedCornerShape(5.dp))
            .background(
                Brush.verticalGradient(
                    listOf(baseColor.copy(alpha = 0.85f), baseColor.copy(alpha = 0.45f))
                )
            )
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) Color.White else baseColor.copy(alpha = 0.9f),
                shape = RoundedCornerShape(5.dp)
            )
            .pointerInput(clip.id, activeTool, trackLocked) {
                detectTapGestures { offset -> onTap(offset.x) }
            }
            .pointerInput(clip.id, activeTool, trackLocked, zoomPxPerSec) {
                if (trackLocked) return@pointerInput
                detectDragGestures(
                    onDragStart = { onDragStart() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDragDelta(dragAmount.x)
                    }
                )
            }
    ) {
        // Filmstrip / Thumbnail background for video & image clips
        if (thumbnail != null && !thumbnail.isRecycled && clip.mediaType != MediaType.AUDIO) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.35f,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Audio Waveform rendering
        if (clip.mediaType == MediaType.AUDIO && waveform != null && waveform.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 4.dp)) {
                val barW = (size.width / waveform.size).coerceAtLeast(1.5f)
                val midY = size.height / 2f
                waveform.forEachIndexed { idx, amp ->
                    val x = idx * (size.width / waveform.size)
                    val h = amp * midY * 0.88f
                    drawLine(
                        color = Color(0xFFA7F3D0).copy(alpha = 0.72f),
                        start = Offset(x, midY - h),
                        end = Offset(x, midY + h),
                        strokeWidth = barW * 0.65f
                    )
                }
            }
        }

        // Speed Ramp mini curve overlay
        if (clip.speed.rampPoints.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize().padding(top = 14.dp, bottom = 3.dp)) {
                val path = Path()
                val steps = 28
                for (i in 0..steps) {
                    val f = i.toFloat() / steps
                    val sp = SlowMotionEngine.speedAtFraction(clip.speed, f)
                    val x = f * size.width
                    val y = size.height - (sp.coerceIn(0.1f, 3.5f) / 3.5f) * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = PremiereColors.AccentCyan.copy(alpha = 0.85f), style = Stroke(width = 1.6f))
            }
        }

        // Transition corner triangles
        if (clip.transition.inType != TransitionType.NONE) {
            Canvas(modifier = Modifier.width(18.dp).fillMaxHeight().align(Alignment.CenterStart)) {
                val p = Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(0f, size.height); close() }
                drawPath(p, color = Color.White.copy(alpha = 0.35f))
            }
        }
        if (clip.transition.outType != TransitionType.NONE) {
            Canvas(modifier = Modifier.width(18.dp).fillMaxHeight().align(Alignment.CenterEnd)) {
                val p = Path().apply { moveTo(size.width, 0f); lineTo(0f, 0f); lineTo(size.width, size.height); close() }
                drawPath(p, color = Color.White.copy(alpha = 0.35f))
            }
        }

        // Clip Name + Feature Badges
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                clip.name,
                color = Color.White,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (clip.speed.rampPoints.isNotEmpty()) {
                ClipTinyBadge("RAMP", PremiereColors.AccentCyan)
            } else if (kotlin.math.abs(clip.speed.speed - 1f) > 0.05f) {
                ClipTinyBadge("%.1f×".format(clip.speed.speed), PremiereColors.AccentCyan)
            }
            if (clip.effects.chromaKeyEnabled) {
                ClipTinyBadge("KEY", PremiereColors.AccentGreen)
            }
        }

        // Keyframe diamonds along bottom edge
        val kfFracs = (clip.transform.posXKeyframes + clip.transform.posYKeyframes +
            clip.transform.scaleKeyframes + clip.transform.opacityKeyframes +
            clip.audio.volumeKeyframes).map { it.fraction }
        if (kfFracs.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                kfFracs.forEach { f ->
                    val cx = f.coerceIn(0.02f, 0.98f) * size.width
                    val cy = size.height - 6f
                    val d = Path().apply {
                        moveTo(cx, cy - 3.5f); lineTo(cx + 3.5f, cy); lineTo(cx, cy + 3.5f); lineTo(cx - 3.5f, cy); close()
                    }
                    drawPath(d, color = PremiereColors.AccentAmber)
                }
            }
        }

        // Draggable Left & Right Trim Handles
        if (!trackLocked && isSelected) {
            var trimAccum by remember { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(10.dp)
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.85f))
                    .pointerInput(clip.id, zoomPxPerSec) {
                        detectDragGestures(
                            onDragStart = { trimAccum = 0f; onDragStart() },
                            onDrag = { change, amt -> change.consume(); onTrimInDelta(amt.x) }
                        )
                    }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(10.dp)
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.85f))
                    .pointerInput(clip.id, zoomPxPerSec) {
                        detectDragGestures(
                            onDragStart = { trimAccum = 0f; onDragStart() },
                            onDrag = { change, amt -> change.consume(); onTrimOutDelta(amt.x) }
                        )
                    }
            )
        }
    }
}

@Composable
private fun ClipTinyBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(2.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 3.dp, vertical = 0.5.dp)
    ) {
        Text(text, color = color, fontSize = 7.5.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun HeaderChip(label: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) activeColor else PremiereColors.BgSurface)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ToolbarIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(28.dp)) {
        Icon(icon, desc, tint = tint, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun SmallActionChip(label: String, accent: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DividerV() {
    Box(
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(20.dp)
            .background(PremiereColors.Border)
    )
}
