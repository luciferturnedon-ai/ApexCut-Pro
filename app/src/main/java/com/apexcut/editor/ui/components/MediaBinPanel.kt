package com.apexcut.editor.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apexcut.editor.model.BlendMode
import com.apexcut.editor.model.LeftPanelTab
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.TextAnimationType
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TransitionType
import com.apexcut.editor.ui.theme.PremiereColors
import com.apexcut.editor.ui.theme.formatDurationShort

@Composable
fun MediaBinPanel(
    modifier: Modifier = Modifier,
    activeTab: LeftPanelTab,
    assets: List<MediaAsset>,
    thumbnails: Map<String, Bitmap>,
    filter: String,
    onSelectTab: (LeftPanelTab) -> Unit,
    onFilterChange: (String) -> Unit,
    onImportClick: () -> Unit,
    onAddAsset: (MediaAsset) -> Unit,
    onApplyEffect: (String) -> Unit,
    onApplyTransition: (TransitionType, Boolean) -> Unit,
    onAddTextPreset: (TextOverlaySettings) -> Unit,
    onApplyAudioPreset: (String) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(PremiereColors.BgPanel)
            .border(1.dp, PremiereColors.Border)
    ) {
        // Tab strip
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
            LeftPanelTab.entries.forEach { tab ->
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
                                .width(32.dp)
                                .height(2.dp)
                                .background(PremiereColors.AccentBlue)
                        )
                    }
                }
            }
        }

        when (activeTab) {
            LeftPanelTab.PROJECT -> ProjectBinContent(
                assets = assets,
                thumbnails = thumbnails,
                filter = filter,
                onFilterChange = onFilterChange,
                onImportClick = onImportClick,
                onAddAsset = onAddAsset
            )
            LeftPanelTab.EFFECTS -> EffectsBrowserContent(onApplyEffect)
            LeftPanelTab.TRANSITIONS -> TransitionsBrowserContent(onApplyTransition)
            LeftPanelTab.GRAPHICS -> GraphicsPresetsContent(onAddTextPreset)
            LeftPanelTab.AUDIO_FX -> AudioPresetsContent(onApplyAudioPreset)
        }
    }
}

@Composable
private fun ProjectBinContent(
    assets: List<MediaAsset>,
    thumbnails: Map<String, Bitmap>,
    filter: String,
    onFilterChange: (String) -> Unit,
    onImportClick: () -> Unit,
    onAddAsset: (MediaAsset) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        Button(
            onClick = onImportClick,
            shape = RoundedCornerShape(6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PremiereColors.AccentBlueDim),
            modifier = Modifier.fillMaxWidth().height(32.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
        ) {
            Icon(Icons.Default.UploadFile, contentDescription = null, tint = PremiereColors.AccentBlue, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text("Import Media (All Formats)", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(6.dp))

        // Filter pills
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("All", "Video", "Audio", "Image").forEach { f ->
                val active = filter == f
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (active) PremiereColors.AccentBlue else PremiereColors.BgSurface)
                        .clickable { onFilterChange(f) }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(f, color = if (active) Color.White else PremiereColors.TextSecondary, fontSize = 10.sp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        val filtered = assets.filter {
            when (filter) {
                "Video" -> it.mediaType == MediaType.VIDEO || it.mediaType == MediaType.DEMO_PATTERN
                "Audio" -> it.mediaType == MediaType.AUDIO
                "Image" -> it.mediaType == MediaType.IMAGE
                else -> true
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Tap Import Media to add\nMP4, MOV, MKV, WebM, AVI,\nMP3, WAV, FLAC, M4A, PNG…",
                    color = PremiereColors.TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(filtered, key = { it.id }) { asset ->
                    MediaBinRow(asset = asset, thumb = thumbnails[asset.id], onAdd = { onAddAsset(asset) })
                }
            }
        }
    }
}

@Composable
private fun MediaBinRow(asset: MediaAsset, thumb: Bitmap?, onAdd: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(PremiereColors.BgPanelAlt)
            .border(1.dp, PremiereColors.Border, RoundedCornerShape(6.dp))
            .clickable { onAdd() }
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(50.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    when (asset.demoVariant) {
                        1 -> Brush.verticalGradient(listOf(Color(0xFF1F2A56), Color(0xFFF57C34)))
                        2 -> Brush.linearGradient(listOf(Color(0xFF280B45), Color(0xFF06B6D4)))
                        3 -> Brush.radialGradient(listOf(Color(0xFF3B82F6), Color(0xFF00C853)))
                        else -> Brush.linearGradient(listOf(Color(0xFF282834), Color(0xFF1F2937)))
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null && !thumb.isRecycled) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = asset.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = when (asset.mediaType) {
                        MediaType.AUDIO -> Icons.Default.AudioFile
                        MediaType.IMAGE -> Icons.Default.Image
                        else -> Icons.Default.Movie
                    },
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                asset.name,
                color = PremiereColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildString {
                if (asset.codecName.isNotBlank()) append(asset.codecName).append(" • ")
                if (asset.width > 0) append("${asset.width}×${asset.height} • ")
                append(formatDurationShort(asset.durationUs))
            }
            Text(meta, color = PremiereColors.TextSecondary, fontSize = 9.5.sp, maxLines = 1)
        }

        Icon(
            Icons.Default.Add,
            contentDescription = "Add to timeline",
            tint = PremiereColors.AccentBlue,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun EffectsBrowserContent(onApplyEffect: (String) -> Unit) {
    val items = listOf(
        "Chroma Key (Green Screen)" to "Remove green/blue background + spill",
        "Gaussian Blur" to "Soften clip with 9-tap GPU blur",
        "Unsharp Sharpen" to "Boost crispness & detail",
        "Cyber Glitch" to "RGB chromatic split + scanline shift",
        "Film Grain" to "Cinematic 35mm organic noise",
        "Blend: Screen" to "Drop black pixels for light leaks/flares",
        "Blend: Multiply" to "Darken composite for textures",
        "Blend: Overlay" to "High-contrast cinematic stack"
    )
    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(items) { (name, desc) ->
            BrowserActionRow(Icons.Default.AutoAwesome, PremiereColors.AccentPurple, name, desc) { onApplyEffect(name) }
        }
    }
}

@Composable
private fun TransitionsBrowserContent(onApplyTransition: (TransitionType, Boolean) -> Unit) {
    val types = TransitionType.entries.filter { it != TransitionType.NONE }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(types) { t ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(PremiereColors.BgPanelAlt)
                    .border(1.dp, PremiereColors.Border, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(t.label, color = PremiereColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(PremiereColors.AccentBlueDim)
                        .clickable { onApplyTransition(t, false) }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) { Text("In", color = PremiereColors.AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(PremiereColors.BgSurface)
                        .clickable { onApplyTransition(t, true) }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) { Text("Out", color = PremiereColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun GraphicsPresetsContent(onAddTextPreset: (TextOverlaySettings) -> Unit) {
    val presets = listOf(
        "Hero Center Title" to TextOverlaySettings(
            text = "CINEMATIC TITLE", fontSizeSp = 82f, bold = true, strokeEnabled = true,
            shadowEnabled = true, animation = TextAnimationType.POP_SCALE
        ),
        "Lower Third Banner" to TextOverlaySettings(
            text = "SPEAKER NAME\nDirector & Editor", fontSizeSp = 44f, alignment = 0,
            backgroundEnabled = true, backgroundColorHex = 0xCC111827, strokeEnabled = false,
            animation = TextAnimationType.SLIDE_UP
        ),
        "Subtitle / Caption" to TextOverlaySettings(
            text = "Add your subtitle caption here", fontSizeSp = 42f, bold = false,
            backgroundEnabled = true, backgroundColorHex = 0xAA000000, strokeEnabled = false,
            animation = TextAnimationType.FADE
        ),
        "Typewriter Intro" to TextOverlaySettings(
            text = "CHAPTER 01 — SLOW MOTION", fontFamily = "monospace", fontSizeSp = 52f,
            colorHex = 0xFF38BDF8, strokeEnabled = true, animation = TextAnimationType.TYPEWRITER
        )
    )
    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(presets) { (title, settings) ->
            BrowserActionRow(Icons.Default.Title, PremiereColors.AccentAmber, title, settings.text.replace('\n', ' ')) {
                onAddTextPreset(settings)
            }
        }
    }
}

@Composable
private fun AudioPresetsContent(onApplyAudioPreset: (String) -> Unit) {
    val presets = listOf(
        "Dialogue Clarity EQ" to "Cut rumble, boost mid presence +3 dB",
        "Bass Boost Cinema" to "Low shelf +5 dB for trailers & drops",
        "Auto-Ducking Music" to "Ducks track -12 dB during A1 voice",
        "Soft Fade In / Out" to "Applies 0.8s smooth fade ramps",
        "Broadcast Bright" to "Airy +4 dB high shelf sheen"
    )
    LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(presets) { (name, desc) ->
            BrowserActionRow(Icons.Default.GraphicEq, PremiereColors.AccentGreen, name, desc) { onApplyAudioPreset(name) }
        }
    }
}

@Composable
private fun BrowserActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(PremiereColors.BgPanelAlt)
            .border(1.dp, PremiereColors.Border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = PremiereColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = PremiereColors.TextSecondary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Default.Add, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
    }
}
