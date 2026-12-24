package com.apexcut.editor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apexcut.editor.engine.AudioDspEngine
import com.apexcut.editor.engine.KeyframeEvaluator
import com.apexcut.editor.engine.SlowMotionEngine
import com.apexcut.editor.model.BlendMode
import com.apexcut.editor.model.ColorLookPreset
import com.apexcut.editor.model.InspectorTab
import com.apexcut.editor.model.SpeedRampPoint
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TextAnimationType
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TransitionType
import com.apexcut.editor.ui.theme.PremiereColors
import kotlin.math.roundToInt

@Composable
fun InspectorPanel(
    modifier: Modifier = Modifier,
    clip: TimelineClip?,
    playheadUs: Long,
    activeTab: InspectorTab,
    vuLevel: AudioDspEngine.VuMeterLevel,
    onSelectTab: (InspectorTab) -> Unit,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onUpdateSpeed: (SpeedSettings, Boolean) -> Unit,
    onApplySpeedRampPreset: (List<SpeedRampPoint>) -> Unit,
    onClearSpeedRamp: () -> Unit,
    onSetInterpolation: (TimeInterpolationMode) -> Unit,
    onApplyColorLook: (ColorLookPreset) -> Unit,
    onResetColor: () -> Unit,
    onApplyTransition: (TransitionType, Boolean, Long) -> Unit,
    onToggleKeyframe: (String) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(PremiereColors.BgPanel)
            .border(1.dp, PremiereColors.Border)
    ) {
        // Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(PremiereColors.BgPanelAlt)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            InspectorTab.entries.forEach { tab ->
                val sel = tab == activeTab
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        tab.label,
                        color = if (sel) Color.White else PremiereColors.TextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                    )
                    if (sel) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .width(28.dp)
                                .height(2.dp)
                                .background(PremiereColors.AccentBlue)
                        )
                    }
                }
            }
        }

        if (clip == null) {
            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Select a clip on the timeline to inspect Motion, Speed/Slow-Mo, Color, FX, Audio, or Text.",
                    color = PremiereColors.TextMuted,
                    fontSize = 11.sp
                )
            }
            return
        }

        // Selected clip header
        val frac = ((playheadUs - clip.timelineStartUs).toFloat() / clip.timelineDurationUs.coerceAtLeast(1L))
            .coerceIn(0f, 1f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF17171B))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(clip.colorTagHex))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                clip.name,
                color = PremiereColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${(frac * 100).roundToInt()}%",
                color = PremiereColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (activeTab) {
                InspectorTab.MOTION -> MotionInspector(clip, frac, onUpdateClip, onToggleKeyframe)
                InspectorTab.SPEED -> SpeedSlowMoInspector(
                    clip = clip,
                    playheadFrac = frac,
                    onUpdateSpeed = onUpdateSpeed,
                    onApplyPreset = onApplySpeedRampPreset,
                    onClearRamp = onClearSpeedRamp,
                    onSetInterpolation = onSetInterpolation
                )
                InspectorTab.COLOR -> ColorLumetriInspector(clip, onUpdateClip, onApplyColorLook, onResetColor)
                InspectorTab.FX -> EffectsAndChromaInspector(clip, onUpdateClip, onApplyTransition)
                InspectorTab.AUDIO -> AudioMixerInspector(clip, frac, vuLevel, onUpdateClip, onToggleKeyframe)
                InspectorTab.TEXT -> TextOverlayInspector(clip, onUpdateClip)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MotionInspector(
    clip: TimelineClip,
    frac: Float,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onToggleKeyframe: (String) -> Unit
) {
    val t = clip.transform
    SectionTitle("Motion & Transform")

    KeyframeSliderRow(
        label = "Position X",
        value = t.positionX,
        range = -1f..1f,
        valueText = "%.0f%%".format(t.positionX * 100),
        hasKeyframe = KeyframeEvaluator.hasNear(t.posXKeyframes, frac),
        kfCount = t.posXKeyframes.size,
        onToggleKf = { onToggleKeyframe("posX") },
        onValueChange = { v -> onUpdateClip { it.copy(transform = it.transform.copy(positionX = v)) } }
    )
    KeyframeSliderRow(
        label = "Position Y",
        value = t.positionY,
        range = -1f..1f,
        valueText = "%.0f%%".format(t.positionY * 100),
        hasKeyframe = KeyframeEvaluator.hasNear(t.posYKeyframes, frac),
        kfCount = t.posYKeyframes.size,
        onToggleKf = { onToggleKeyframe("posY") },
        onValueChange = { v -> onUpdateClip { it.copy(transform = it.transform.copy(positionY = v)) } }
    )
    KeyframeSliderRow(
        label = "Scale",
        value = t.scaleX,
        range = 0.1f..3.0f,
        valueText = "%.0f%%".format(t.scaleX * 100),
        hasKeyframe = KeyframeEvaluator.hasNear(t.scaleKeyframes, frac),
        kfCount = t.scaleKeyframes.size,
        onToggleKf = { onToggleKeyframe("scale") },
        onValueChange = { v ->
            onUpdateClip { it.copy(transform = it.transform.copy(scaleX = v, scaleY = if (it.transform.uniformScale) v else it.transform.scaleY)) }
        }
    )
    KeyframeSliderRow(
        label = "Rotation",
        value = t.rotationDeg,
        range = -180f..180f,
        valueText = "%.0f°".format(t.rotationDeg),
        hasKeyframe = KeyframeEvaluator.hasNear(t.rotationKeyframes, frac),
        kfCount = t.rotationKeyframes.size,
        onToggleKf = { onToggleKeyframe("rotation") },
        onValueChange = { v -> onUpdateClip { it.copy(transform = it.transform.copy(rotationDeg = v)) } }
    )
    KeyframeSliderRow(
        label = "Opacity",
        value = t.opacity,
        range = 0f..1f,
        valueText = "%.0f%%".format(t.opacity * 100),
        hasKeyframe = KeyframeEvaluator.hasNear(t.opacityKeyframes, frac),
        kfCount = t.opacityKeyframes.size,
        onToggleKf = { onToggleKeyframe("opacity") },
        onValueChange = { v -> onUpdateClip { it.copy(transform = it.transform.copy(opacity = v)) } }
    )

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChipToggle("Flip H", t.flipH) { onUpdateClip { it.copy(transform = it.transform.copy(flipH = !it.transform.flipH)) } }
        ChipToggle("Flip V", t.flipV) { onUpdateClip { it.copy(transform = it.transform.copy(flipV = !it.transform.flipV)) } }
        ChipToggle("Reset", false) { onUpdateClip { it.copy(transform = com.apexcut.editor.model.TransformSettings()) } }
    }
}

@Composable
private fun SpeedSlowMoInspector(
    clip: TimelineClip,
    playheadFrac: Float,
    onUpdateSpeed: (SpeedSettings, Boolean) -> Unit,
    onApplyPreset: (List<SpeedRampPoint>) -> Unit,
    onClearRamp: () -> Unit,
    onSetInterpolation: (TimeInterpolationMode) -> Unit
) {
    val s = clip.speed
    val isRamping = s.rampPoints.isNotEmpty()
    val avgSpd = SlowMotionEngine.averageSpeed(s)

    SectionTitle("Speed / Duration (Slow-Mo)")

    // Constant speed readout & quick Premiere pills
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            if (isRamping) "Avg Ramp: %.2f×".format(avgSpd) else "Speed: %.2f×".format(s.speed),
            color = PremiereColors.AccentCyan,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Spacer(Modifier.weight(1f))
        Text(
            "Dur: %.2fs".format(clip.timelineDurationUs / 1_000_000f),
            color = PremiereColors.TextSecondary,
            fontSize = 10.sp
        )
    }

    Slider(
        value = s.speed.coerceIn(0.1f, 4.0f),
        onValueChange = { onUpdateSpeed(s.copy(speed = it, rampPoints = emptyList()), false) },
        valueRange = 0.1f..4.0f,
        colors = sliderColors(PremiereColors.AccentCyan),
        modifier = Modifier.height(24.dp)
    )

    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf(0.1f, 0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 4.0f).forEach { sp ->
            val sel = !isRamping && kotlin.math.abs(s.speed - sp) < 0.03f
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (sel) PremiereColors.AccentBlue else PremiereColors.BgSurface)
                    .clickable { onUpdateSpeed(s.copy(speed = sp, rampPoints = emptyList()), true) }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text("${sp}×", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text("Reverse Speed", color = PremiereColors.TextPrimary, fontSize = 11.sp)
        Switch(
            checked = s.reverse,
            onCheckedChange = { onUpdateSpeed(s.copy(reverse = it), true) },
            colors = SwitchDefaults.colors(checkedTrackColor = PremiereColors.AccentBlue)
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text("Maintain Audio Pitch (WSOLA)", color = PremiereColors.TextPrimary, fontSize = 11.sp)
        Switch(
            checked = s.maintainPitch,
            onCheckedChange = { onUpdateSpeed(s.copy(maintainPitch = it), true) },
            colors = SwitchDefaults.colors(checkedTrackColor = PremiereColors.AccentBlue)
        )
    }

    // Time Interpolation Mode (Premiere Pro style!)
    SectionTitle("Time Interpolation")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TimeInterpolationMode.entries.forEach { mode ->
            val sel = s.interpolationMode == mode
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (sel) PremiereColors.AccentBlueDim else PremiereColors.BgPanelAlt)
                    .border(1.dp, if (sel) PremiereColors.AccentBlue else PremiereColors.Border, RoundedCornerShape(6.dp))
                    .clickable { onSetInterpolation(mode) }
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Text(mode.label, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                Text(mode.description, color = PremiereColors.TextSecondary, fontSize = 9.sp, lineHeight = 12.sp)
            }
        }
    }

    // Interactive Speed Ramp Curve Editor
    SectionTitle("Speed Ramp Curve (Time Remap)")
    SpeedRampCurveEditor(
        speed = s,
        playheadFrac = playheadFrac,
        onChangePoints = { pts -> onUpdateSpeed(s.copy(rampPoints = pts), false) }
    )

    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        MiniPresetBtn("Hero Slow-Mo") { onApplyPreset(SlowMotionEngine.presetHeroSlowMo()) }
        MiniPresetBtn("Montage") { onApplyPreset(SlowMotionEngine.presetMontageRamp()) }
        MiniPresetBtn("Jump Cut") { onApplyPreset(SlowMotionEngine.presetJumpCutRamp()) }
        MiniPresetBtn("Bullet Drop") { onApplyPreset(SlowMotionEngine.presetBulletDrop()) }
        MiniPresetBtn("Reset") { onClearRamp() }
    }
}

@Composable
private fun SpeedRampCurveEditor(
    speed: SpeedSettings,
    playheadFrac: Float,
    onChangePoints: (List<SpeedRampPoint>) -> Unit
) {
    val activePoints = if (speed.rampPoints.isNotEmpty()) speed.rampPoints else listOf(
        SpeedRampPoint(fraction = 0f, speed = speed.speed),
        SpeedRampPoint(fraction = 0.5f, speed = speed.speed),
        SpeedRampPoint(fraction = 1f, speed = speed.speed)
    )
    var draggingIndex by remember { mutableIntStateOf(-1) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(106.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF101014))
            .border(1.dp, PremiereColors.Border, RoundedCornerShape(6.dp))
            .pointerInput(activePoints) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        var bestIdx = -1
                        var bestDist = 42f
                        activePoints.forEachIndexed { idx, pt ->
                            val px = pt.fraction * w
                            val py = h - (pt.speed.coerceIn(0.1f, 4.0f) / 4.0f) * (h - 14f) - 7f
                            val d = kotlin.math.hypot(offset.x - px, offset.y - py)
                            if (d < bestDist) {
                                bestDist = d
                                bestIdx = idx
                            }
                        }
                        draggingIndex = bestIdx
                    },
                    onDragEnd = { draggingIndex = -1 },
                    onDragCancel = { draggingIndex = -1 },
                    onDrag = { change, _ ->
                        if (draggingIndex in activePoints.indices) {
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val newSpeed = (((h - 7f - change.position.y) / (h - 14f)) * 4.0f)
                                .coerceIn(0.1f, 4.0f)
                            val newPts = activePoints.mapIndexed { idx, pt ->
                                if (idx == draggingIndex) pt.copy(speed = newSpeed) else pt
                            }
                            onChangePoints(newPts)
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 6.dp)) {
            val w = size.width
            val h = size.height
            // 1.0x reference line
            val y1x = h - (1.0f / 4.0f) * h
            drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, y1x), Offset(w, y1x), strokeWidth = 1f)
            // 0.5x line
            val y05x = h - (0.5f / 4.0f) * h
            drawLine(PremiereColors.AccentCyan.copy(alpha = 0.14f), Offset(0f, y05x), Offset(w, y05x), strokeWidth = 1f)

            // Playhead vertical line
            val pxPlay = playheadFrac.coerceIn(0f, 1f) * w
            drawLine(PremiereColors.Playhead.copy(alpha = 0.7f), Offset(pxPlay, 0f), Offset(pxPlay, h), strokeWidth = 1.5f)

            // Curve path
            val path = Path()
            val fillPath = Path()
            val steps = 64
            for (i in 0..steps) {
                val f = i.toFloat() / steps
                val spd = SlowMotionEngine.speedAtFraction(speed.copy(rampPoints = activePoints), f)
                val x = f * w
                val y = h - (spd.coerceIn(0.1f, 4.0f) / 4.0f) * h
                if (i == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    path.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()
            drawPath(
                fillPath,
                brush = Brush.verticalGradient(listOf(PremiereColors.AccentCyan.copy(alpha = 0.35f), Color.Transparent))
            )
            drawPath(path, color = PremiereColors.AccentCyan, style = Stroke(width = 2.5f, cap = StrokeCap.Round))

            // Draggable control nodes
            activePoints.forEachIndexed { idx, pt ->
                val x = pt.fraction * w
                val y = h - (pt.speed.coerceIn(0.1f, 4.0f) / 4.0f) * h
                drawCircle(Color.Black, radius = 7f, center = Offset(x, y))
                drawCircle(if (idx == draggingIndex) PremiereColors.AccentAmber else Color.White, radius = 5f, center = Offset(x, y))
            }
        }
        Text("4×", color = PremiereColors.TextMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.TopStart).padding(3.dp))
        Text("1×", color = PremiereColors.TextMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.BottomStart).padding(start = 3.dp, bottom = 22.dp))
        Text("Drag dots vertically", color = PremiereColors.TextMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
}

@Composable
private fun ColorLumetriInspector(
    clip: TimelineClip,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onApplyLook: (ColorLookPreset) -> Unit,
    onReset: () -> Unit
) {
    val cg = clip.colorGrade
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        SectionTitle("Lumetri Color")
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onReset, modifier = Modifier.size(24.dp)) {
            Icon(Icons.Default.Refresh, "Reset Color", tint = PremiereColors.TextSecondary, modifier = Modifier.size(15.dp))
        }
    }

    // Mini Color Balance Scope indicator bar
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color(0xFF0F172A),
                        Color(0xFF2563EB).copy(alpha = (0.7f - cg.temperature * 0.4f).coerceIn(0.1f, 1f)),
                        Color(0xFF22C55E).copy(alpha = (0.6f - cg.tint * 0.4f).coerceIn(0.1f, 1f)),
                        Color(0xFFF59E0B).copy(alpha = (0.6f + cg.temperature * 0.4f).coerceIn(0.1f, 1f)),
                        Color(0xFFFFFFFF)
                    )
                )
            )
            .border(1.dp, PremiereColors.Border, RoundedCornerShape(4.dp))
    )

    // Looks
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ColorLookPreset.entries.forEach { preset ->
            val sel = cg.preset == preset
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (sel) PremiereColors.AccentBlue else PremiereColors.BgSurface)
                    .clickable { onApplyLook(preset) }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(preset.label, color = Color.White, fontSize = 9.5.sp)
            }
        }
    }

    LabeledSlider("Exposure", cg.exposure, -2f..2f, "%.2f EV".format(cg.exposure)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(exposure = v)) } }
    LabeledSlider("Contrast", cg.contrast, -1f..1f, "%.0f".format(cg.contrast * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(contrast = v)) } }
    LabeledSlider("Highlights", cg.highlights, -1f..1f, "%.0f".format(cg.highlights * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(highlights = v)) } }
    LabeledSlider("Shadows", cg.shadows, -1f..1f, "%.0f".format(cg.shadows * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(shadows = v)) } }
    LabeledSlider("Whites", cg.whites, -1f..1f, "%.0f".format(cg.whites * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(whites = v)) } }
    LabeledSlider("Blacks", cg.blacks, -1f..1f, "%.0f".format(cg.blacks * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(blacks = v)) } }
    LabeledSlider("Saturation", cg.saturation, 0f..2.5f, "%.0f%%".format(cg.saturation * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(saturation = v)) } }
    LabeledSlider("Vibrance", cg.vibrance, -1f..1f, "%.0f".format(cg.vibrance * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(vibrance = v)) } }
    LabeledSlider("Temp", cg.temperature, -1f..1f, "%.0f".format(cg.temperature * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(temperature = v)) } }
    LabeledSlider("Tint", cg.tint, -1f..1f, "%.0f".format(cg.tint * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(tint = v)) } }
    LabeledSlider("Vignette", cg.vignette, 0f..1f, "%.0f%%".format(cg.vignette * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(vignette = v)) } }
    LabeledSlider("Sharpen", cg.sharpen, 0f..1f, "%.0f%%".format(cg.sharpen * 100)) { v -> onUpdateClip { it.copy(colorGrade = it.colorGrade.copy(sharpen = v)) } }
}

@Composable
private fun EffectsAndChromaInspector(
    clip: TimelineClip,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onApplyTransition: (TransitionType, Boolean, Long) -> Unit
) {
    val fx = clip.effects
    SectionTitle("Blend Mode")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        BlendMode.entries.forEach { bm ->
            val sel = fx.blendMode == bm
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (sel) PremiereColors.AccentPurple else PremiereColors.BgSurface)
                    .clickable { onUpdateClip { it.copy(effects = it.effects.copy(blendMode = bm)) } }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(bm.label, color = Color.White, fontSize = 9.5.sp)
            }
        }
    }

    SectionTitle("Video Effects")
    LabeledSlider("Gaussian Blur", fx.blurAmount, 0f..1f, "%.0f%%".format(fx.blurAmount * 100)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(blurAmount = v)) } }
    LabeledSlider("Sharpen", fx.sharpenAmount, 0f..1f, "%.0f%%".format(fx.sharpenAmount * 100)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(sharpenAmount = v)) } }
    LabeledSlider("Glitch / RGB Split", fx.glitchAmount, 0f..1f, "%.0f%%".format(fx.glitchAmount * 100)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(glitchAmount = v)) } }
    LabeledSlider("Film Grain", fx.filmGrain, 0f..1f, "%.0f%%".format(fx.filmGrain * 100)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(filmGrain = v)) } }

    SectionTitle("Chroma Key (Green Screen)")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text("Enable Ultra Key", color = PremiereColors.TextPrimary, fontSize = 11.sp)
        Switch(
            checked = fx.chromaKeyEnabled,
            onCheckedChange = { v -> onUpdateClip { it.copy(effects = it.effects.copy(chromaKeyEnabled = v)) } },
            colors = SwitchDefaults.colors(checkedTrackColor = PremiereColors.AccentGreen)
        )
    }
    if (fx.chromaKeyEnabled) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Key Color:", color = PremiereColors.TextSecondary, fontSize = 10.sp)
            listOf(0xFF00C853L, 0xFF00FF00L, 0xFF0057FFL, 0xFFFF00AAL).forEach { col ->
                val sel = fx.chromaKeyColorHex == col
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(col))
                        .border(if (sel) 2.dp else 1.dp, if (sel) Color.White else PremiereColors.Border, CircleShape)
                        .clickable { onUpdateClip { it.copy(effects = it.effects.copy(chromaKeyColorHex = col)) } }
                )
            }
        }
        LabeledSlider("Similarity", fx.chromaSimilarity, 0.05f..0.85f, "%.2f".format(fx.chromaSimilarity)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(chromaSimilarity = v)) } }
        LabeledSlider("Smoothness", fx.chromaSmoothness, 0.01f..0.45f, "%.2f".format(fx.chromaSmoothness)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(chromaSmoothness = v)) } }
        LabeledSlider("Spill Suppress", fx.chromaSpill, 0f..1f, "%.0f%%".format(fx.chromaSpill * 100)) { v -> onUpdateClip { it.copy(effects = it.effects.copy(chromaSpill = v)) } }
    }

    SectionTitle("Transitions (In / Out)")
    Text("In: ${clip.transition.inType.label} (${clip.transition.inDurationUs / 1000}ms)", color = PremiereColors.AccentCyan, fontSize = 10.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        TransitionType.entries.forEach { t ->
            MiniPresetBtn(t.label.take(9), clip.transition.inType == t) { onApplyTransition(t, false, clip.transition.inDurationUs) }
        }
    }
    Text("Out: ${clip.transition.outType.label} (${clip.transition.outDurationUs / 1000}ms)", color = PremiereColors.AccentAmber, fontSize = 10.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        TransitionType.entries.forEach { t ->
            MiniPresetBtn(t.label.take(9), clip.transition.outType == t) { onApplyTransition(t, true, clip.transition.outDurationUs) }
        }
    }
}

@Composable
private fun AudioMixerInspector(
    clip: TimelineClip,
    frac: Float,
    vuLevel: AudioDspEngine.VuMeterLevel,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit,
    onToggleKeyframe: (String) -> Unit
) {
    val a = clip.audio
    SectionTitle("Master VU Meter")
    VuMeterBar("L", vuLevel.leftRms)
    VuMeterBar("R", vuLevel.rightRms)
    Text(
        "Peak: ${"%.1f".format(vuLevel.peakDb)} dB",
        color = if (vuLevel.peakDb > -2f) PremiereColors.AccentRed else PremiereColors.TextSecondary,
        fontFamily = FontFamily.Monospace,
        fontSize = 9.5.sp
    )

    SectionTitle("Clip Audio Mixer")
    KeyframeSliderRow(
        label = "Volume",
        value = a.volume,
        range = 0f..2f,
        valueText = "%.0f%%".format(a.volume * 100),
        hasKeyframe = KeyframeEvaluator.hasNear(a.volumeKeyframes, frac),
        kfCount = a.volumeKeyframes.size,
        onToggleKf = { onToggleKeyframe("volume") },
        onValueChange = { v -> onUpdateClip { it.copy(audio = it.audio.copy(volume = v)) } }
    )
    LabeledSlider("Stereo Pan", a.pan, -1f..1f, if (a.pan < -0.05f) "L%.0f".format(-a.pan * 100) else if (a.pan > 0.05f) "R%.0f".format(a.pan * 100) else "C") { v ->
        onUpdateClip { it.copy(audio = it.audio.copy(pan = v)) }
    }
    LabeledSlider("Fade In", a.fadeInUs / 1_000_000f, 0f..3f, "%.2fs".format(a.fadeInUs / 1_000_000f)) { v ->
        onUpdateClip { it.copy(audio = it.audio.copy(fadeInUs = (v * 1_000_000f).toLong())) }
    }
    LabeledSlider("Fade Out", a.fadeOutUs / 1_000_000f, 0f..3f, "%.2fs".format(a.fadeOutUs / 1_000_000f)) { v ->
        onUpdateClip { it.copy(audio = it.audio.copy(fadeOutUs = (v * 1_000_000f).toLong())) }
    }

    SectionTitle("3-Band Parametric EQ")
    LabeledSlider("Low (120Hz)", a.eqLowDb, -12f..12f, "%+.1f dB".format(a.eqLowDb)) { v -> onUpdateClip { it.copy(audio = it.audio.copy(eqLowDb = v)) } }
    LabeledSlider("Mid (1kHz)", a.eqMidDb, -12f..12f, "%+.1f dB".format(a.eqMidDb)) { v -> onUpdateClip { it.copy(audio = it.audio.copy(eqMidDb = v)) } }
    LabeledSlider("High (6kHz)", a.eqHighDb, -12f..12f, "%+.1f dB".format(a.eqHighDb)) { v -> onUpdateClip { it.copy(audio = it.audio.copy(eqHighDb = v)) } }

    SectionTitle("Auto-Ducking (Voice Sidechain)")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text("Duck behind VOX track", color = PremiereColors.TextPrimary, fontSize = 11.sp)
        Switch(
            checked = a.duckingEnabled,
            onCheckedChange = { v -> onUpdateClip { it.copy(audio = it.audio.copy(duckingEnabled = v)) } },
            colors = SwitchDefaults.colors(checkedTrackColor = PremiereColors.AccentGreen)
        )
    }
    if (a.duckingEnabled) {
        LabeledSlider("Duck Amount", a.duckingAmountDb, -24f..-3f, "%.0f dB".format(a.duckingAmountDb)) { v ->
            onUpdateClip { it.copy(audio = it.audio.copy(duckingAmountDb = v)) }
        }
    }
}

@Composable
private fun VuMeterBar(label: String, rms: Float) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = PremiereColors.TextSecondary, fontSize = 9.sp, modifier = Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF0E0E12))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((rms * 2.2f).coerceIn(0f, 1f))
                    .background(
                        Brush.horizontalGradient(
                            listOf(PremiereColors.AccentGreen, PremiereColors.AccentAmber, PremiereColors.AccentRed)
                        )
                    )
            )
        }
    }
}

@Composable
private fun TextOverlayInspector(
    clip: TimelineClip,
    onUpdateClip: ((TimelineClip) -> TimelineClip) -> Unit
) {
    val txt = clip.textOverlay
    if (txt == null) {
        Text(
            "Selected clip is not a Text/Title overlay. Use the Graphics panel on the left to add a Title.",
            color = PremiereColors.TextMuted,
            fontSize = 11.sp
        )
        return
    }
    SectionTitle("Essential Graphics / Title")
    OutlinedTextField(
        value = txt.text,
        onValueChange = { v -> onUpdateClip { it.copy(name = v.take(20), textOverlay = txt.copy(text = v)) } },
        label = { Text("Title Text", fontSize = 10.sp) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = PremiereColors.AccentBlue,
            unfocusedBorderColor = PremiereColors.Border,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White
        ),
        modifier = Modifier.fillMaxWidth()
    )
    LabeledSlider("Font Size", txt.fontSizeSp, 20f..140f, "%.0f pt".format(txt.fontSizeSp)) { v ->
        onUpdateClip { it.copy(textOverlay = txt.copy(fontSizeSp = v)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChipToggle("Bold", txt.bold) { onUpdateClip { it.copy(textOverlay = txt.copy(bold = !txt.bold)) } }
        ChipToggle("Italic", txt.italic) { onUpdateClip { it.copy(textOverlay = txt.copy(italic = !txt.italic)) } }
        ChipToggle("Stroke", txt.strokeEnabled) { onUpdateClip { it.copy(textOverlay = txt.copy(strokeEnabled = !txt.strokeEnabled)) } }
        ChipToggle("BG Box", txt.backgroundEnabled) { onUpdateClip { it.copy(textOverlay = txt.copy(backgroundEnabled = !txt.backgroundEnabled)) } }
    }
    SectionTitle("Text Color")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0xFFFFFFFFL, 0xFF38BDF8L, 0xFFFACC15L, 0xFFFB7185L, 0xFF34D399L, 0xFFA78BFAL).forEach { col ->
            val sel = txt.colorHex == col
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(col))
                    .border(if (sel) 2.dp else 1.dp, if (sel) Color.White else PremiereColors.Border, CircleShape)
                    .clickable { onUpdateClip { it.copy(textOverlay = txt.copy(colorHex = col)) } }
            )
        }
    }
    SectionTitle("Animation")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        TextAnimationType.entries.forEach { anim ->
            MiniPresetBtn(anim.label, txt.animation == anim) { onUpdateClip { it.copy(textOverlay = txt.copy(animation = anim)) } }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title.uppercase(),
        color = PremiereColors.TextSecondary,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(label, color = PremiereColors.TextPrimary, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = PremiereColors.AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = sliderColors(PremiereColors.AccentBlue),
            modifier = Modifier.height(22.dp)
        )
    }
}

@Composable
private fun KeyframeSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    hasKeyframe: Boolean,
    kfCount: Int,
    onToggleKf: () -> Unit,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (hasKeyframe) PremiereColors.AccentCyan.copy(alpha = 0.25f) else PremiereColors.BgSurface)
                    .clickable { onToggleKf() }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    if (hasKeyframe) "◆" else "◇",
                    color = if (hasKeyframe) PremiereColors.AccentCyan else if (kfCount > 0) PremiereColors.AccentAmber else PremiereColors.TextMuted,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(label, color = PremiereColors.TextPrimary, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = PremiereColors.AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = sliderColors(if (kfCount > 0) PremiereColors.AccentCyan else PremiereColors.AccentBlue),
            modifier = Modifier.height(22.dp)
        )
    }
}

@Composable
private fun ChipToggle(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) PremiereColors.AccentBlue else PremiereColors.BgSurface)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun MiniPresetBtn(label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) PremiereColors.AccentBlue else PremiereColors.BgSurface)
            .border(1.dp, if (active) PremiereColors.AccentCyan else PremiereColors.Border, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        Text(label, color = Color.White, fontSize = 9.5.sp)
    }
}

@Composable
private fun sliderColors(accent: Color) = SliderDefaults.colors(
    thumbColor = Color.White,
    activeTrackColor = accent,
    inactiveTrackColor = PremiereColors.BgSurface
)
