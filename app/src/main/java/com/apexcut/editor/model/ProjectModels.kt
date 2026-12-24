package com.apexcut.editor.model

import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().take(12)

@Serializable
data class MediaAsset(
    val id: String = newId(),
    val name: String,
    val uri: String,
    val mimeType: String,
    val extension: String,
    val mediaType: MediaType,
    val durationUs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 30f,
    val hasAudio: Boolean = false,
    val sampleRate: Int = 48000,
    val channels: Int = 2,
    val fileSizeBytes: Long = 0L,
    val codecName: String = "",
    val binFolder: String = "Root",
    val demoVariant: Int = 0 // 0=none, 1=sunset gradient, 2=cyber grid, 3=green screen subject, 4=synth beat
)

@Serializable
data class Keyframe(
    val id: String = newId(),
    /** Normalized position within the clip's timeline duration [0.0..1.0]. */
    val fraction: Float,
    val value: Float,
    val interpolation: KeyframeInterpolation = KeyframeInterpolation.LINEAR
)

@Serializable
data class SpeedRampPoint(
    val id: String = newId(),
    /** Normalized position within the clip's timeline duration [0.0..1.0]. */
    val fraction: Float,
    /** Speed multiplier (0.1x .. 10.0x). */
    val speed: Float,
    val interpolation: KeyframeInterpolation = KeyframeInterpolation.BEZIER
)

@Serializable
data class TransformSettings(
    val positionX: Float = 0f,     // Normalized offset [-1..1] relative to frame width
    val positionY: Float = 0f,     // Normalized offset [-1..1] relative to frame height
    val scaleX: Float = 1f,        // 0.05..5.0
    val scaleY: Float = 1f,        // 0.05..5.0
    val uniformScale: Boolean = true,
    val rotationDeg: Float = 0f,   // -360..360
    val opacity: Float = 1f,       // 0..1
    val anchorX: Float = 0f,
    val anchorY: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val posXKeyframes: List<Keyframe> = emptyList(),
    val posYKeyframes: List<Keyframe> = emptyList(),
    val scaleKeyframes: List<Keyframe> = emptyList(),
    val rotationKeyframes: List<Keyframe> = emptyList(),
    val opacityKeyframes: List<Keyframe> = emptyList()
)

@Serializable
data class ColorGradeSettings(
    val enabled: Boolean = true,
    val preset: ColorLookPreset = ColorLookPreset.NONE,
    val exposure: Float = 0f,      // -2.0 .. 2.0 EV
    val contrast: Float = 0f,      // -1.0 .. 1.0
    val highlights: Float = 0f,    // -1.0 .. 1.0
    val shadows: Float = 0f,       // -1.0 .. 1.0
    val whites: Float = 0f,        // -1.0 .. 1.0
    val blacks: Float = 0f,        // -1.0 .. 1.0
    val saturation: Float = 1f,    // 0.0 .. 2.5
    val vibrance: Float = 0f,      // -1.0 .. 1.0
    val temperature: Float = 0f,   // -1.0 (cool) .. 1.0 (warm)
    val tint: Float = 0f,          // -1.0 (green) .. 1.0 (magenta)
    val vignette: Float = 0f,      // 0.0 .. 1.0
    val sharpen: Float = 0f        // 0.0 .. 1.0
)

@Serializable
data class VideoEffectsSettings(
    val blendMode: BlendMode = BlendMode.NORMAL,
    val blurAmount: Float = 0f,        // 0.0 .. 1.0
    val sharpenAmount: Float = 0f,     // 0.0 .. 1.0
    val glitchAmount: Float = 0f,      // 0.0 .. 1.0 (RGB split + scanline shift)
    val filmGrain: Float = 0f,         // 0.0 .. 1.0
    val chromaKeyEnabled: Boolean = false,
    val chromaKeyColorHex: Long = 0xFF00C853, // Default green screen
    val chromaSimilarity: Float = 0.36f,      // 0.0 .. 1.0
    val chromaSmoothness: Float = 0.14f,      // 0.0 .. 0.5
    val chromaSpill: Float = 0.35f            // 0.0 .. 1.0
)

@Serializable
data class TransitionSettings(
    val inType: TransitionType = TransitionType.NONE,
    val inDurationUs: Long = 500_000L,
    val outType: TransitionType = TransitionType.NONE,
    val outDurationUs: Long = 500_000L
)

@Serializable
data class AudioSettings(
    val volume: Float = 1f,         // 0.0 .. 2.0 (linear gain; 1.0 = 0 dB)
    val pan: Float = 0f,            // -1.0 (L) .. 1.0 (R)
    val muted: Boolean = false,
    val fadeInUs: Long = 0L,
    val fadeOutUs: Long = 0L,
    val eqLowDb: Float = 0f,        // -12 .. +12 dB (120 Hz shelf)
    val eqMidDb: Float = 0f,        // -12 .. +12 dB (1 kHz peak)
    val eqHighDb: Float = 0f,       // -12 .. +12 dB (6 kHz shelf)
    val duckingEnabled: Boolean = false,
    val duckingThresholdDb: Float = -18f,
    val duckingAmountDb: Float = -12f,
    val volumeKeyframes: List<Keyframe> = emptyList()
)

@Serializable
data class TextOverlaySettings(
    val text: String = "ApexCut Title",
    val fontFamily: String = "sans-serif", // sans-serif, serif, monospace, sans-serif-condensed
    val fontSizeSp: Float = 64f,
    val colorHex: Long = 0xFFFFFFFF,
    val bold: Boolean = true,
    val italic: Boolean = false,
    val strokeEnabled: Boolean = true,
    val strokeColorHex: Long = 0xFF000000,
    val strokeWidth: Float = 4f,
    val shadowEnabled: Boolean = true,
    val backgroundEnabled: Boolean = false,
    val backgroundColorHex: Long = 0xAA000000,
    val alignment: Int = 1, // 0=left, 1=center, 2=right
    val letterSpacing: Float = 0.04f,
    val animation: TextAnimationType = TextAnimationType.FADE,
    val animationDurationUs: Long = 450_000L
)

@Serializable
data class SpeedSettings(
    /** Constant speed multiplier (used when speedRampPoints is empty). */
    val speed: Float = 1f,
    val reverse: Boolean = false,
    val maintainPitch: Boolean = true,
    val interpolationMode: TimeInterpolationMode = TimeInterpolationMode.OPTICAL_FLOW,
    /** Optional speed-ramp curve points for Premiere-style Time Remapping. */
    val rampPoints: List<SpeedRampPoint> = emptyList()
)

@Serializable
data class TimelineClip(
    val id: String = newId(),
    val assetId: String,
    val name: String,
    val mediaType: MediaType,
    /** Position on the sequence timeline in microseconds. */
    val timelineStartUs: Long,
    /** Source media in-point in microseconds. */
    val sourceInUs: Long,
    /** Source media out-point in microseconds. */
    val sourceOutUs: Long,
    /** Effective duration on timeline in microseconds (recomputed when speed/ramp/trim changes). */
    val timelineDurationUs: Long,
    val colorTagHex: Long = 0xFF2563EB,
    val linkedClipId: String? = null,
    val enabled: Boolean = true,
    val speed: SpeedSettings = SpeedSettings(),
    val transform: TransformSettings = TransformSettings(),
    val colorGrade: ColorGradeSettings = ColorGradeSettings(),
    val effects: VideoEffectsSettings = VideoEffectsSettings(),
    val transition: TransitionSettings = TransitionSettings(),
    val audio: AudioSettings = AudioSettings(),
    val textOverlay: TextOverlaySettings? = null
) {
    val timelineEndUs: Long get() = timelineStartUs + timelineDurationUs
    val sourceDurationUs: Long get() = (sourceOutUs - sourceInUs).coerceAtLeast(1_000L)
}

@Serializable
data class TimelineTrack(
    val id: String = newId(),
    val name: String,
    val type: TrackType,
    val orderIndex: Int, // For video: 0 = V1 (bottom), 1 = V2 (above V1), etc.
    val muted: Boolean = false,
    val solo: Boolean = false,
    val locked: Boolean = false,
    val visible: Boolean = true,
    val syncLock: Boolean = true,
    val heightDp: Float = 66f,
    val gain: Float = 1f,
    val isVoiceTrack: Boolean = false, // Used as sidechain trigger for Audio Ducking
    val clips: List<TimelineClip> = emptyList()
)

@Serializable
data class TimelineMarker(
    val id: String = newId(),
    val timeUs: Long,
    val label: String = "Marker",
    val note: String = "",
    val color: MarkerColor = MarkerColor.GREEN
)

@Serializable
data class SequenceSettings(
    val name: String = "Sequence 01",
    val width: Int = 1920,
    val height: Int = 1080,
    val frameRate: Float = 30f,
    val sampleRate: Int = 48000,
    val aspectLabel: String = "16:9"
)

@Serializable
data class Project(
    val id: String = newId(),
    val name: String = "Untitled Project",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val sequence: SequenceSettings = SequenceSettings(),
    val assets: List<MediaAsset> = emptyList(),
    val tracks: List<TimelineTrack> = defaultTracks(),
    val markers: List<TimelineMarker> = emptyList(),
    val workAreaInUs: Long? = null,
    val workAreaOutUs: Long? = null
) {
    val durationUs: Long
        get() = tracks.flatMap { it.clips }.maxOfOrNull { it.timelineEndUs } ?: 0L

    fun findAsset(assetId: String): MediaAsset? = assets.firstOrNull { it.id == assetId }

    fun findClip(clipId: String): Pair<TimelineTrack, TimelineClip>? {
        for (t in tracks) {
            val c = t.clips.firstOrNull { it.id == clipId }
            if (c != null) return t to c
        }
        return null
    }
}

fun defaultTracks(): List<TimelineTrack> = listOf(
    TimelineTrack(name = "V3", type = TrackType.VIDEO, orderIndex = 2, heightDp = 56f),
    TimelineTrack(name = "V2", type = TrackType.VIDEO, orderIndex = 1, heightDp = 62f),
    TimelineTrack(name = "V1", type = TrackType.VIDEO, orderIndex = 0, heightDp = 68f),
    TimelineTrack(name = "A1", type = TrackType.AUDIO, orderIndex = 0, heightDp = 58f, isVoiceTrack = true),
    TimelineTrack(name = "A2", type = TrackType.AUDIO, orderIndex = 1, heightDp = 54f),
    TimelineTrack(name = "A3", type = TrackType.AUDIO, orderIndex = 2, heightDp = 54f)
)
