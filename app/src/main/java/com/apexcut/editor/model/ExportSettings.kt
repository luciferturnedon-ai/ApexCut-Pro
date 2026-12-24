package com.apexcut.editor.model

import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.serialization.Serializable

@Serializable
enum class ExportFormat(
    val label: String,
    val extension: String,
    val mimeContainer: String,
    val videoMime: String?,
    val audioMime: String,
    val muxerFormat: Int,
    val isAudioOnly: Boolean = false
) {
    MP4_H264(
        label = "MP4 (H.264 / AAC)",
        extension = "mp4",
        mimeContainer = "video/mp4",
        videoMime = MediaFormat.MIMETYPE_VIDEO_AVC,
        audioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    ),
    MP4_HEVC(
        label = "MP4 (H.265 HEVC / AAC)",
        extension = "mp4",
        mimeContainer = "video/mp4",
        videoMime = MediaFormat.MIMETYPE_VIDEO_HEVC,
        audioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    ),
    WEBM_VP9(
        label = "WebM (VP9 / Opus)",
        extension = "webm",
        mimeContainer = "video/webm",
        videoMime = MediaFormat.MIMETYPE_VIDEO_VP9,
        audioMime = MediaFormat.MIMETYPE_AUDIO_OPUS,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
    ),
    WEBM_VP8(
        label = "WebM (VP8 / Vorbis)",
        extension = "webm",
        mimeContainer = "video/webm",
        videoMime = MediaFormat.MIMETYPE_VIDEO_VP8,
        audioMime = MediaFormat.MIMETYPE_AUDIO_VORBIS,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
    ),
    THREE_GP(
        label = "3GP (H.264 / AAC)",
        extension = "3gp",
        mimeContainer = "video/3gpp",
        videoMime = MediaFormat.MIMETYPE_VIDEO_AVC,
        audioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP
    ),
    M4A_AAC(
        label = "Audio Only — M4A (AAC)",
        extension = "m4a",
        mimeContainer = "audio/mp4",
        videoMime = null,
        audioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        isAudioOnly = true
    ),
    OGG_OPUS(
        label = "Audio Only — OGG (Opus)",
        extension = "ogg",
        mimeContainer = "audio/ogg",
        videoMime = null,
        audioMime = MediaFormat.MIMETYPE_AUDIO_OPUS,
        muxerFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG,
        isAudioOnly = true
    ),
    WAV_PCM(
        label = "Audio Only — WAV (PCM 16-bit)",
        extension = "wav",
        mimeContainer = "audio/wav",
        videoMime = null,
        audioMime = "audio/raw",
        muxerFormat = -1, // Custom RIFF/WAVE writer
        isAudioOnly = true
    )
}

@Serializable
enum class ExportResolution(val label: String, val maxShortSide: Int) {
    MATCH_SEQUENCE("Match Sequence", 0),
    SD_480P("480p SD", 480),
    HD_720P("720p HD", 720),
    FHD_1080P("1080p Full HD", 1080),
    QHD_1440P("1440p 2K", 1440),
    UHD_4K("2160p 4K", 2160)
}

@Serializable
enum class ExportRange(val label: String) {
    ENTIRE_SEQUENCE("Entire Sequence"),
    WORK_AREA("Work Area (In/Out)")
}

@Serializable
data class ExportSettings(
    val outputName: String = "ApexCut_Export",
    val format: ExportFormat = ExportFormat.MP4_H264,
    val resolution: ExportResolution = ExportResolution.FHD_1080P,
    val frameRate: Float = 30f,
    val videoBitrateMbps: Float = 16f,
    val audioBitrateKbps: Int = 256,
    val audioSampleRate: Int = 48000,
    val includeAudio: Boolean = true,
    val range: ExportRange = ExportRange.ENTIRE_SEQUENCE,
    val timeInterpolation: TimeInterpolationMode = TimeInterpolationMode.OPTICAL_FLOW
) {
    fun resolveDimensions(seq: SequenceSettings): Pair<Int, Int> {
        if (resolution == ExportResolution.MATCH_SEQUENCE) {
            return makeEven(seq.width) to makeEven(seq.height)
        }
        val shortSide = resolution.maxShortSide
        val isLandscape = seq.width >= seq.height
        val aspect = if (isLandscape) seq.width.toFloat() / seq.height.coerceAtLeast(1)
        else seq.height.toFloat() / seq.width.coerceAtLeast(1)
        return if (isLandscape) {
            makeEven((shortSide * aspect).toInt()) to makeEven(shortSide)
        } else {
            makeEven(shortSide) to makeEven((shortSide * aspect).toInt())
        }
    }

    fun estimateSizeMb(durationUs: Long): Float {
        val sec = (durationUs / 1_000_000.0).coerceAtLeast(0.1)
        val totalBps = if (format.isAudioOnly) {
            if (format == ExportFormat.WAV_PCM) audioSampleRate * 16.0 * 2.0 else audioBitrateKbps * 1000.0
        } else {
            videoBitrateMbps * 1_000_000.0 + if (includeAudio) audioBitrateKbps * 1000.0 else 0.0
        }
        return ((totalBps / 8.0) * sec / (1024.0 * 1024.0)).toFloat()
    }

    private fun makeEven(v: Int): Int = if (v % 2 == 0) v.coerceAtLeast(2) else (v + 1).coerceAtLeast(2)
}

sealed class ExportProgress {
    data object Idle : ExportProgress()
    data class Running(
        val progress: Float,
        val currentFrame: Int,
        val totalFrames: Int,
        val phase: String,
        val elapsedMs: Long
    ) : ExportProgress()
    data class Completed(val outputUri: String, val displayName: String, val sizeBytes: Long) : ExportProgress()
    data class Failed(val message: String) : ExportProgress()
    data object Cancelled : ExportProgress()
}
