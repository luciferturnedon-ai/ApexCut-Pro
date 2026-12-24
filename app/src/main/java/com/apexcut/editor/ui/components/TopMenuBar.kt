package com.apexcut.editor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apexcut.editor.model.WorkspacePreset
import com.apexcut.editor.ui.theme.PremiereColors

@Composable
fun TopMenuBar(
    projectName: String,
    activeWorkspace: WorkspacePreset,
    canUndo: Boolean,
    canRedo: Boolean,
    saveIndicator: String,
    onHome: () -> Unit,
    onSelectWorkspace: (WorkspacePreset) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onExport: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(PremiereColors.BgRoot)
            .border(width = 1.dp, color = PremiereColors.Border)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Brand Badge ("Ac")
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(PremiereColors.AccentBlueDim)
                .border(1.dp, PremiereColors.AccentBlue, RoundedCornerShape(5.dp))
                .clickable { onHome() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Ac",
                color = PremiereColors.AccentBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        IconButton(onClick = onHome, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Home, contentDescription = "Projects", tint = PremiereColors.TextSecondary, modifier = Modifier.size(18.dp))
        }

        Text(
            text = projectName,
            color = PremiereColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(150.dp)
        )

        Spacer(Modifier.width(12.dp))

        // Premiere Workspace Tabs
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(PremiereColors.BgPanel)
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            WorkspacePreset.entries.forEach { preset ->
                val selected = preset == activeWorkspace
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (selected) PremiereColors.AccentBlueDim else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) PremiereColors.AccentBlue else Color.Transparent,
                            shape = RoundedCornerShape(4.dp)
                        )
                        .clickable { onSelectWorkspace(preset) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = preset.label,
                        color = if (selected) Color.White else PremiereColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // Save status badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 6.dp)
        ) {
            Icon(
                Icons.Default.CloudDone,
                contentDescription = null,
                tint = if (saveIndicator == "Saved") PremiereColors.AccentGreen else PremiereColors.AccentAmber,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(saveIndicator, color = PremiereColors.TextSecondary, fontSize = 10.sp)
        }

        IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.Undo,
                contentDescription = "Undo",
                tint = if (canUndo) PremiereColors.TextPrimary else PremiereColors.TextMuted,
                modifier = Modifier.size(17.dp)
            )
        }
        IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.Redo,
                contentDescription = "Redo",
                tint = if (canRedo) PremiereColors.TextPrimary else PremiereColors.TextMuted,
                modifier = Modifier.size(17.dp)
            )
        }
        IconButton(onClick = onSave, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Save, contentDescription = "Save", tint = PremiereColors.TextPrimary, modifier = Modifier.size(16.dp))
        }

        Spacer(Modifier.width(6.dp))

        Button(
            onClick = onExport,
            shape = RoundedCornerShape(6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PremiereColors.AccentBlue),
            modifier = Modifier.height(30.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        ) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text("Export", fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}
