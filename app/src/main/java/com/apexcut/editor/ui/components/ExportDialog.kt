package com.apexcut.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.apexcut.editor.model.ExportFormat
import com.apexcut.editor.model.ExportProgress
import com.apexcut.editor.model.ExportRange
import com.apexcut.editor.model.ExportResolution
import com.apexcut.editor.model.ExportSettings
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.ui.theme.PremiereColors
import com.apexcut.editor.ui.theme.formatDurationShort

@Composable
fun ExportDialog(
    project: Project,
    settings: ExportSettings,
    supportedFormats: List<ExportFormat>,
    progress: ExportProgress,
    onUpdateSettings: ((ExportSettings) -> ExportSettings) -> Unit,
    onStartExport: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val isRunning = progress is ExportProgress.Running
    val (outW, outH) = settings.resolveDimensions(project.sequence)
    val durationUs = if (settings.range == ExportRange.WORK_AREA && project.workAreaInUs != null && project.workAreaOutUs != null) {
        (project.workAreaOutUs - project.workAreaInUs).coerceAtLeast(100_000L)
    } else project.durationUs.coerceAtLeast(1_000_000L)
    val estMb = settings.estimateSizeMb(durationUs)

    Dialog(
        onDismissRequest = { if (!isRunning) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(640.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PremiereColors.BgPanel)
                .border(1.dp, PremiereColors.Border, RoundedCornerShape(10.dp))
                .padding(18.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Export Media", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    if (settings.format.isAudioOnly) "Audio • ${formatDurationShort(durationUs)}"
                    else "${outW}×${outH} • ${settings.frameRate.toInt()}fps • ${formatDurationShort(durationUs)}",
                    color = PremiereColors.AccentCyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = settings.outputName,
                    onValueChange = { name -> onUpdateSettings { it.copy(outputName = name) } },
                    label = { Text("Output File Name", fontSize = 11.sp) },
                    enabled = !isRunning,
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PremiereColors.AccentBlue,
                        unfocusedBorderColor = PremiereColors.Border,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                ExportSection("Format & Codec (Multi-Format)")
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    ExportFormat.entries.forEach { fmt ->
                        val supported = fmt in supportedFormats
                        val sel = settings.format == fmt
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    when {
                                        sel -> PremiereColors.AccentBlue
                                        supported -> PremiereColors.BgSurface
                                        else -> Color(0xFF1A1A1E)
                                    }
                                )
                                .border(1.dp, if (sel) PremiereColors.AccentCyan else PremiereColors.Border, RoundedCornerShape(5.dp))
                                .clickable(enabled = supported && !isRunning) { onUpdateSettings { it.copy(format = fmt) } }
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        ) {
                            Text(
                                fmt.label + if (!supported) " (N/A)" else "",
                                color = if (supported) Color.White else PremiereColors.TextMuted,
                                fontSize = 10.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                if (!settings.format.isAudioOnly) {
                    ExportSection("Resolution & Frame Rate")
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        ExportResolution.entries.forEach { res ->
                            SelectPill(res.label, settings.resolution == res, !isRunning) {
                                onUpdateSettings { it.copy(resolution = res) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(24f, 25f, 30f, 50f, 60f).forEach { fps ->
                            SelectPill("${fps.toInt()} fps", settings.frameRate == fps, !isRunning) {
                                onUpdateSettings { it.copy(frameRate = fps) }
                            }
                        }
                    }

                    ExportSection("Video Bitrate: ${"%.1f".format(settings.videoBitrateMbps)} Mbps")
                    Slider(
                        value = settings.videoBitrateMbps,
                        onValueChange = { v -> onUpdateSettings { it.copy(videoBitrateMbps = v) } },
                        valueRange = 2f..60f,
                        enabled = !isRunning,
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = PremiereColors.AccentBlue)
                    )

                    ExportSection("Slow-Motion Time Interpolation")
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        TimeInterpolationMode.entries.forEach { mode ->
                            SelectPill(mode.label, settings.timeInterpolation == mode, !isRunning) {
                                onUpdateSettings { it.copy(timeInterpolation = mode) }
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Include Audio Mix (EQ / Ducking / Slow-Mo)", color = PremiereColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.includeAudio || settings.format.isAudioOnly,
                        enabled = !settings.format.isAudioOnly && !isRunning,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(includeAudio = v) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = PremiereColors.AccentGreen)
                    )
                }

                ExportSection("Source Range")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportRange.entries.forEach { r ->
                        SelectPill(r.label, settings.range == r, !isRunning) {
                            onUpdateSettings { it.copy(range = r) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Status / Progress Feedback
            when (progress) {
                is ExportProgress.Running -> {
                    Text(
                        "${progress.phase}  (${(progress.progress * 100).toInt()}%)",
                        color = PremiereColors.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = { progress.progress },
                        color = PremiereColors.AccentBlue,
                        trackColor = PremiereColors.BgSurface,
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                    )
                }
                is ExportProgress.Completed -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(PremiereColors.AccentGreen.copy(alpha = 0.16f))
                            .border(1.dp, PremiereColors.AccentGreen, RoundedCornerShape(6.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            "Export complete! Saved \"${progress.displayName}\" (${"%.2f".format(progress.sizeBytes / (1024f * 1024f))} MB) to ${if (settings.format.isAudioOnly) "Music/ApexCut" else "Movies/ApexCut"}.",
                            color = PremiereColors.AccentGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                is ExportProgress.Failed -> {
                    Text("Export failed: ${progress.message}", color = PremiereColors.AccentRed, fontSize = 11.sp)
                }
                ExportProgress.Cancelled -> {
                    Text("Export cancelled.", color = PremiereColors.AccentAmber, fontSize = 11.sp)
                }
                ExportProgress.Idle -> {
                    Text(
                        "Estimated File Size: ~${"%.1f".format(estMb)} MB  •  Saves to ${if (settings.format.isAudioOnly) "Music/ApexCut" else "Movies/ApexCut"}",
                        color = PremiereColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (isRunning) {
                    OutlinedButton(onClick = onCancelExport) {
                        Text("Cancel Export", color = PremiereColors.AccentRed)
                    }
                } else {
                    OutlinedButton(onClick = onDismiss) {
                        Text("Close", color = PremiereColors.TextPrimary)
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = onStartExport,
                        colors = ButtonDefaults.buttonColors(containerColor = PremiereColors.AccentBlue)
                    ) {
                        Text("Export Media", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportSection(title: String) {
    Text(title, color = PremiereColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun SelectPill(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected) PremiereColors.AccentBlue else PremiereColors.BgSurface)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}
