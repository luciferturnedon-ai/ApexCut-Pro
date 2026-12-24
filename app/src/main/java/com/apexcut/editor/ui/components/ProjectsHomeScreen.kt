package com.apexcut.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apexcut.editor.data.ProjectRepository
import com.apexcut.editor.data.SequencePreset
import com.apexcut.editor.model.Project
import com.apexcut.editor.ui.theme.PremiereColors
import com.apexcut.editor.ui.theme.formatDurationShort

@Composable
fun ProjectsHomeScreen(
    recentProjects: List<Project>,
    onOpenProject: (String) -> Unit,
    onCreateProject: (String, SequencePreset) -> Unit,
    onCreateDemo: () -> Unit,
    onDeleteProject: (String) -> Unit,
    onBackToEditor: () -> Unit
) {
    var projectName by remember { mutableStateOf("My Film Edit") }
    var selectedPreset by remember { mutableStateOf(ProjectRepository.sequencePresets.first()) }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(PremiereColors.BgRoot)
            .padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // Left: New Sequence Builder
        Column(
            modifier = Modifier
                .width(340.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PremiereColors.BgPanel)
                .border(1.dp, PremiereColors.Border, RoundedCornerShape(10.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(PremiereColors.AccentBlueDim)
                        .border(1.5.dp, PremiereColors.AccentBlue, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Ac", color = PremiereColors.AccentBlue, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("ApexCut Pro", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Tablet Non-Linear Video Editor", color = PremiereColors.TextSecondary, fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = projectName,
                onValueChange = { projectName = it },
                label = { Text("Project Name", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("Sequence Preset", color = PremiereColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                ProjectRepository.sequencePresets.forEach { preset ->
                    val sel = preset.id == selectedPreset.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (sel) PremiereColors.AccentBlueDim else PremiereColors.BgPanelAlt)
                            .border(1.dp, if (sel) PremiereColors.AccentBlue else PremiereColors.Border, RoundedCornerShape(6.dp))
                            .clickable { selectedPreset = preset }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(preset.label, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(preset.subtitle, color = PremiereColors.TextSecondary, fontSize = 9.5.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))
            Button(
                onClick = { onCreateProject(projectName, selectedPreset) },
                colors = ButtonDefaults.buttonColors(containerColor = PremiereColors.AccentBlue),
                modifier = Modifier.fillMaxWidth().height(40.dp)
            ) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Create New Project", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onCreateDemo,
                modifier = Modifier.fillMaxWidth().height(38.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, null, tint = PremiereColors.AccentCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Multi-Track Showcase Demo", color = PremiereColors.AccentCyan, fontSize = 11.5.sp)
            }
        }

        // Right: Recent Projects Grid
        Column(modifier = Modifier.weight(1f)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent Projects", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onBackToEditor) {
                    Icon(Icons.Default.Close, "Back to Editor", tint = PremiereColors.TextSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 230.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(recentProjects, key = { it.id }) { proj ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(PremiereColors.BgPanel)
                            .border(1.dp, PremiereColors.Border, RoundedCornerShape(8.dp))
                            .clickable { onOpenProject(proj.id) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(PremiereColors.BgSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Movie, null, tint = PremiereColors.AccentBlue)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(proj.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                "${proj.sequence.width}×${proj.sequence.height} • ${formatDurationShort(proj.durationUs)}",
                                color = PremiereColors.TextSecondary,
                                fontSize = 10.5.sp
                            )
                            Text(
                                "${proj.tracks.size} tracks • ${proj.assets.size} media",
                                color = PremiereColors.TextMuted,
                                fontSize = 9.5.sp
                            )
                        }
                        IconButton(onClick = { onDeleteProject(proj.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Delete, "Delete", tint = PremiereColors.TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}
