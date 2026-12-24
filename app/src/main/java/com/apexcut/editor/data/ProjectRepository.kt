package com.apexcut.editor.data

import android.content.Context
import com.apexcut.editor.engine.SlowMotionEngine
import com.apexcut.editor.model.AudioSettings
import com.apexcut.editor.model.BlendMode
import com.apexcut.editor.model.ColorGradeSettings
import com.apexcut.editor.model.ColorLookPreset
import com.apexcut.editor.model.Keyframe
import com.apexcut.editor.model.KeyframeInterpolation
import com.apexcut.editor.model.MarkerColor
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.SequenceSettings
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TextAnimationType
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TimelineMarker
import com.apexcut.editor.model.TimelineTrack
import com.apexcut.editor.model.TrackType
import com.apexcut.editor.model.TransformSettings
import com.apexcut.editor.model.TransitionSettings
import com.apexcut.editor.model.TransitionType
import com.apexcut.editor.model.VideoEffectsSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

data class SequencePreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val settings: SequenceSettings
)

class ProjectRepository(context: Context) {

    private val projectsDir = File(context.filesDir, "projects").apply { mkdirs() }
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun listProjects(): List<Project> = withContext(Dispatchers.IO) {
        val files = projectsDir.listFiles { f -> f.extension == "json" } ?: return@withContext emptyList()
        files.mapNotNull { file ->
            runCatching { json.decodeFromString<Project>(file.readText()) }.getOrNull()
        }.sortedByDescending { it.updatedAtMs }
    }

    suspend fun saveProject(project: Project): Unit = withContext(Dispatchers.IO) {
        val file = File(projectsDir, "${project.id}.json")
        val tmp = File(projectsDir, "${project.id}.json.tmp")
        tmp.writeText(json.encodeToString(Project.serializer(), project))
        tmp.renameTo(file)
    }

    suspend fun loadProject(id: String): Project? = withContext(Dispatchers.IO) {
        val file = File(projectsDir, "$id.json")
        if (!file.exists()) return@withContext null
        runCatching { json.decodeFromString<Project>(file.readText()) }.getOrNull()
    }

    suspend fun deleteProject(id: String): Unit = withContext(Dispatchers.IO) {
        File(projectsDir, "$id.json").delete()
    }

    companion object {
        val sequencePresets = listOf(
            SequencePreset("fhd30", "1080p Full HD 30fps", "1920×1080 • 16:9 YouTube", SequenceSettings("1080p 30fps", 1920, 1080, 30f, 48000, "16:9")),
            SequencePreset("fhd60", "1080p Full HD 60fps", "1920×1080 • Smooth Action", SequenceSettings("1080p 60fps", 1920, 1080, 60f, 48000, "16:9")),
            SequencePreset("4k60", "4K UHD 60fps", "3840×2160 • Pro Cinema", SequenceSettings("4K UHD 60", 3840, 2160, 60f, 48000, "16:9")),
            SequencePreset("reels", "Vertical Reels / Shorts", "1080×1920 • 9:16 30fps", SequenceSettings("Vertical 9:16", 1080, 1920, 30f, 48000, "9:16")),
            SequencePreset("cinema", "CinemaScope 2.39:1", "2560×1072 • 24fps Film", SequenceSettings("Cinema 24", 2560, 1072, 24f, 48000, "2.39:1")),
            SequencePreset("square", "Square Social 1:1", "1080×1080 • 30fps Feed", SequenceSettings("Square 1:1", 1080, 1080, 30f, 48000, "1:1"))
        )

        /**
         * Creates a ready-to-edit Premiere-style demo project featuring stacked V1/V2/V3 & A1/A2 tracks,
         * Optical Flow speed-ramp slow motion, Lumetri color grade, Chroma Key green-screen badge,
         * blend mode overlay, Cross Dissolve / Dip transitions, animated title, and synth audio beds!
         */
        fun createDemoProject(name: String = "ApexCut Showcase Sequence"): Project {
            val sunset = MediaAsset(
                id = "demo_sunset",
                name = "Sunset_Drone_4K.mp4",
                uri = "demo://sunset",
                mimeType = "video/mp4",
                extension = "mp4",
                mediaType = MediaType.DEMO_PATTERN,
                durationUs = 10_000_000L,
                width = 1920,
                height = 1080,
                frameRate = 60f,
                hasAudio = true,
                codecName = "H.264",
                binFolder = "Footage",
                demoVariant = 1
            )
            val cyber = MediaAsset(
                id = "demo_cyber",
                name = "Neon_Motion_BG.mp4",
                uri = "demo://cyber",
                mimeType = "video/mp4",
                extension = "mp4",
                mediaType = MediaType.DEMO_PATTERN,
                durationUs = 8_000_000L,
                width = 1920,
                height = 1080,
                frameRate = 60f,
                hasAudio = false,
                codecName = "HEVC",
                binFolder = "Footage",
                demoVariant = 2
            )
            val chroma = MediaAsset(
                id = "demo_chroma",
                name = "GreenScreen_Subject.mov",
                uri = "demo://chroma",
                mimeType = "video/quicktime",
                extension = "mov",
                mediaType = MediaType.DEMO_PATTERN,
                durationUs = 7_000_000L,
                width = 1280,
                height = 720,
                frameRate = 30f,
                hasAudio = false,
                codecName = "PRORES/SIM",
                binFolder = "VFX",
                demoVariant = 3
            )
            val music = MediaAsset(
                id = "demo_music",
                name = "Cinematic_Pulse.wav",
                uri = "demo://music",
                mimeType = "audio/wav",
                extension = "wav",
                mediaType = MediaType.AUDIO,
                durationUs = 14_000_000L,
                hasAudio = true,
                sampleRate = 48000,
                channels = 2,
                codecName = "PCM",
                binFolder = "Audio",
                demoVariant = 4
            )
            val voice = MediaAsset(
                id = "demo_voice",
                name = "Narrator_Bed.m4a",
                uri = "demo://voice",
                mimeType = "audio/mp4",
                extension = "m4a",
                mediaType = MediaType.AUDIO,
                durationUs = 6_000_000L,
                hasAudio = true,
                sampleRate = 48000,
                channels = 2,
                codecName = "AAC",
                binFolder = "Audio",
                demoVariant = 5
            )

            val v3Title = TimelineClip(
                id = "clip_v3_title",
                assetId = "builtin_text_1",
                name = "APEXCUT PRO",
                mediaType = MediaType.TEXT,
                timelineStartUs = 400_000L,
                sourceInUs = 0L,
                sourceOutUs = 4_600_000L,
                timelineDurationUs = 4_600_000L,
                colorTagHex = 0xFFD97706,
                transform = TransformSettings(positionY = -0.05f, scaleX = 1.0f, scaleY = 1.0f),
                textOverlay = TextOverlaySettings(
                    text = "APEXCUT PRO",
                    fontSizeSp = 78f,
                    colorHex = 0xFFFFFFFF,
                    strokeEnabled = true,
                    strokeWidth = 5f,
                    shadowEnabled = true,
                    animation = TextAnimationType.POP_SCALE,
                    animationDurationUs = 650_000L
                )
            )
            val v2Chroma = TimelineClip(
                id = "clip_v2_chroma",
                assetId = chroma.id,
                name = chroma.name,
                mediaType = MediaType.DEMO_PATTERN,
                timelineStartUs = 3_200_000L,
                sourceInUs = 0L,
                sourceOutUs = 5_500_000L,
                timelineDurationUs = 5_500_000L,
                colorTagHex = 0xFF7C3AED,
                transform = TransformSettings(
                    positionX = 0.28f,
                    positionY = 0.14f,
                    scaleX = 0.56f,
                    scaleY = 0.56f,
                    opacity = 0.96f,
                    posXKeyframes = listOf(
                        Keyframe(fraction = 0f, value = 0.48f, interpolation = KeyframeInterpolation.BEZIER),
                        Keyframe(fraction = 0.4f, value = 0.26f, interpolation = KeyframeInterpolation.BEZIER),
                        Keyframe(fraction = 1f, value = 0.20f, interpolation = KeyframeInterpolation.BEZIER)
                    )
                ),
                effects = VideoEffectsSettings(
                    blendMode = BlendMode.NORMAL,
                    chromaKeyEnabled = true,
                    chromaKeyColorHex = 0xFF00C853,
                    chromaSimilarity = 0.38f,
                    chromaSmoothness = 0.16f,
                    chromaSpill = 0.4f
                ),
                transition = TransitionSettings(
                    inType = TransitionType.SLIDE_LEFT,
                    inDurationUs = 500_000L,
                    outType = TransitionType.CROSS_DISSOLVE,
                    outDurationUs = 500_000L
                )
            )
            val v1Clip1 = TimelineClip(
                id = "clip_v1_sunset",
                assetId = sunset.id,
                name = sunset.name,
                mediaType = MediaType.DEMO_PATTERN,
                timelineStartUs = 0L,
                sourceInUs = 0L,
                sourceOutUs = 6_500_000L,
                timelineDurationUs = 6_500_000L,
                colorTagHex = 0xFF2563EB,
                linkedClipId = "clip_a1_voice",
                speed = SpeedSettings(
                    speed = 1.0f,
                    maintainPitch = true,
                    interpolationMode = TimeInterpolationMode.OPTICAL_FLOW,
                    rampPoints = SlowMotionEngine.presetHeroSlowMo()
                ),
                colorGrade = ColorGradeSettings(
                    preset = ColorLookPreset.CINEMATIC_TEAL_ORANGE,
                    contrast = 0.24f,
                    highlights = -0.15f,
                    shadows = -0.1f,
                    saturation = 1.18f,
                    temperature = 0.22f,
                    vignette = 0.26f
                ),
                transition = TransitionSettings(
                    inType = TransitionType.DIP_TO_BLACK,
                    inDurationUs = 600_000L,
                    outType = TransitionType.CROSS_DISSOLVE,
                    outDurationUs = 700_000L
                )
            )
            val v1Clip2 = TimelineClip(
                id = "clip_v1_cyber",
                assetId = cyber.id,
                name = cyber.name,
                mediaType = MediaType.DEMO_PATTERN,
                timelineStartUs = 6_500_000L,
                sourceInUs = 0L,
                sourceOutUs = 6_000_000L,
                timelineDurationUs = 6_000_000L,
                colorTagHex = 0xFF0EA5E9,
                speed = SpeedSettings(
                    speed = 0.5f,
                    interpolationMode = TimeInterpolationMode.OPTICAL_FLOW
                ),
                effects = VideoEffectsSettings(
                    blendMode = BlendMode.NORMAL,
                    glitchAmount = 0.14f,
                    sharpenAmount = 0.2f
                ),
                transition = TransitionSettings(
                    inType = TransitionType.ZOOM_IN,
                    inDurationUs = 600_000L,
                    outType = TransitionType.DIP_TO_BLACK,
                    outDurationUs = 700_000L
                )
            )
            val a1Voice = TimelineClip(
                id = "clip_a1_voice",
                assetId = voice.id,
                name = voice.name,
                mediaType = MediaType.AUDIO,
                timelineStartUs = 1_200_000L,
                sourceInUs = 0L,
                sourceOutUs = 5_200_000L,
                timelineDurationUs = 5_200_000L,
                colorTagHex = 0xFF10B981,
                linkedClipId = "clip_v1_sunset",
                audio = AudioSettings(
                    volume = 1.0f,
                    fadeInUs = 300_000L,
                    fadeOutUs = 400_000L,
                    eqMidDb = 2.5f,
                    eqHighDb = 1.5f
                )
            )
            val a2Music = TimelineClip(
                id = "clip_a2_music",
                assetId = music.id,
                name = music.name,
                mediaType = MediaType.AUDIO,
                timelineStartUs = 0L,
                sourceInUs = 0L,
                sourceOutUs = 12_500_000L,
                timelineDurationUs = 12_500_000L,
                colorTagHex = 0xFF059669,
                audio = AudioSettings(
                    volume = 0.65f,
                    fadeInUs = 800_000L,
                    fadeOutUs = 1_500_000L,
                    eqLowDb = 2.0f,
                    duckingEnabled = true,
                    duckingThresholdDb = -20f,
                    duckingAmountDb = -10f
                )
            )

            return Project(
                name = name,
                sequence = SequenceSettings("Sequence 01 • 1080p 30fps", 1920, 1080, 30f, 48000, "16:9"),
                assets = listOf(sunset, cyber, chroma, music, voice),
                tracks = listOf(
                    TimelineTrack(name = "V3", type = TrackType.VIDEO, orderIndex = 2, heightDp = 54f, clips = listOf(v3Title)),
                    TimelineTrack(name = "V2", type = TrackType.VIDEO, orderIndex = 1, heightDp = 62f, clips = listOf(v2Chroma)),
                    TimelineTrack(name = "V1", type = TrackType.VIDEO, orderIndex = 0, heightDp = 68f, clips = listOf(v1Clip1, v1Clip2)),
                    TimelineTrack(name = "A1", type = TrackType.AUDIO, orderIndex = 0, heightDp = 56f, isVoiceTrack = true, clips = listOf(a1Voice)),
                    TimelineTrack(name = "A2", type = TrackType.AUDIO, orderIndex = 1, heightDp = 54f, clips = listOf(a2Music)),
                    TimelineTrack(name = "A3", type = TrackType.AUDIO, orderIndex = 2, heightDp = 50f)
                ),
                markers = listOf(
                    TimelineMarker(timeUs = 0L, label = "Intro", color = MarkerColor.BLUE),
                    TimelineMarker(timeUs = 3_200_000L, label = "Chroma Enter", color = MarkerColor.GREEN),
                    TimelineMarker(timeUs = 6_500_000L, label = "Slow-Mo Cut", color = MarkerColor.AMBER)
                ),
                workAreaInUs = 0L,
                workAreaOutUs = 12_500_000L
            )
        }
    }
}
