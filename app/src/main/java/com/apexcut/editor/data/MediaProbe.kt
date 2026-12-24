package com.apexcut.editor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Probes any Android SAF URI (video, audio, image) across all MediaExtractor/MediaMetadataRetriever
 * supported formats (MP4/H.264/HEVC, MOV, MKV, WebM/VP8/VP9, 3GP, M4V, AVI, TS, MP3, AAC, M4A, WAV,
 * FLAC, OGG, Opus, PNG, JPG, WebP, HEIC) and extracts filmstrip thumbnails & audio waveforms.
 */
object MediaProbe {

    private val videoExtensions = setOf("mp4", "mov", "mkv", "webm", "3gp", "m4v", "avi", "ts", "mts", "flv")
    private val audioExtensions = setOf("mp3", "aac", "m4a", "wav", "flac", "ogg", "opus", "wma", "amr")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif")

    suspend fun probeUri(context: Context, uri: Uri): MediaAsset? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "Imported Media"
        var fileSize = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) displayName = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) fileSize = c.getLong(sIdx)
            }
        }
        val mimeType = resolver.getType(uri) ?: guessMimeFromName(displayName)
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mediaType = classifyMediaType(mimeType, ext)

        when (mediaType) {
            MediaType.IMAGE -> {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                MediaAsset(
                    name = displayName,
                    uri = uri.toString(),
                    mimeType = mimeType,
                    extension = ext.ifBlank { "png" },
                    mediaType = MediaType.IMAGE,
                    durationUs = 5_000_000L, // Default 5s still image
                    width = bounds.outWidth.coerceAtLeast(1),
                    height = bounds.outHeight.coerceAtLeast(1),
                    frameRate = 30f,
                    fileSizeBytes = fileSize,
                    codecName = ext.uppercase().ifBlank { "IMG" }
                )
            }

            MediaType.VIDEO, MediaType.AUDIO -> {
                var durationUs = 0L
                var width = 0
                var height = 0
                var fps = 30f
                var hasAudio = mediaType == MediaType.AUDIO
                var sampleRate = 48000
                var channels = 2
                var codecName = ""

                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(context, uri, null)
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val m = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                        if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = maxOf(durationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                        }
                        if (m.startsWith("video/")) {
                            width = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else width
                            height = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else height
                            if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                                fps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                                    .getOrElse { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }
                                    .coerceIn(1f, 240f)
                            }
                            if (codecName.isBlank()) codecName = m.substringAfter('/').uppercase()
                        } else if (m.startsWith("audio/")) {
                            hasAudio = true
                            if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (codecName.isBlank() && mediaType == MediaType.AUDIO) codecName = m.substringAfter('/').uppercase()
                        }
                    }
                } catch (_: Exception) {
                    // Fallback to MediaMetadataRetriever below
                } finally {
                    runCatching { extractor.release() }
                }

                if (mediaType == MediaType.VIDEO || durationUs <= 0L) {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(context, uri)
                        if (durationUs <= 0L) {
                            durationUs = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
                        }
                        if (width <= 0) width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
                        if (height <= 0) height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
                        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        if (rot == 90 || rot == 270) {
                            val tmp = width; width = height; height = tmp
                        }
                        val mmrHasAudio = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                        if (mmrHasAudio == "yes") hasAudio = true
                    } catch (_: Exception) {
                    } finally {
                        runCatching { mmr.release() }
                    }
                }

                MediaAsset(
                    name = displayName,
                    uri = uri.toString(),
                    mimeType = mimeType,
                    extension = ext,
                    mediaType = mediaType,
                    durationUs = durationUs.coerceAtLeast(1_000_000L),
                    width = width,
                    height = height,
                    frameRate = fps,
                    hasAudio = hasAudio,
                    sampleRate = sampleRate,
                    channels = channels,
                    fileSizeBytes = fileSize,
                    codecName = codecName.ifBlank { ext.uppercase() }
                )
            }

            else -> null
        }
    }

    suspend fun extractThumbnail(context: Context, asset: MediaAsset, timeUs: Long = 0L, targetHeight: Int = 96): Bitmap? =
        withContext(Dispatchers.IO) {
            if (asset.uri.startsWith("demo://")) return@withContext null
            val uri = Uri.parse(asset.uri)
            when (asset.mediaType) {
                MediaType.IMAGE -> runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream) ?: return@use null
                        val scale = targetHeight.toFloat() / bmp.height.coerceAtLeast(1)
                        val w = (bmp.width * scale).toInt().coerceAtLeast(16)
                        Bitmap.createScaledBitmap(bmp, w, targetHeight, true)
                    }
                }.getOrNull()

                MediaType.VIDEO -> {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(context, uri)
                        val raw = mmr.getFrameAtTime(timeUs.coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: return@withContext null
                        val scale = targetHeight.toFloat() / raw.height.coerceAtLeast(1)
                        val w = (raw.width * scale).toInt().coerceAtLeast(16)
                        Bitmap.createScaledBitmap(raw, w, targetHeight, true)
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching { mmr.release() }
                    }
                }

                else -> null
            }
        }

    /**
     * Generates normalized waveform amplitude peaks [0..1] for timeline display.
     * Falls back cleanly to a deterministic envelope for demo clips or compressed streams.
     */
    suspend fun extractWaveformPeaks(context: Context, asset: MediaAsset, bins: Int = 96): FloatArray =
        withContext(Dispatchers.IO) {
            if (asset.uri.startsWith("demo://")) {
                return@withContext FloatArray(bins) { i ->
                    val t = i.toFloat() / bins
                    val beat = abs(kotlin.math.sin(t * Math.PI * 12)).toFloat()
                    (0.25f + 0.65f * beat * (0.6f + 0.4f * kotlin.math.sin(t * 7f))).coerceIn(0.08f, 0.98f)
                }
            }
            val peaks = FloatArray(bins)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, Uri.parse(asset.uri), null)
                var audioTrack = -1
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrack = i; break
                    }
                }
                if (audioTrack < 0) return@withContext peaks
                extractor.selectTrack(audioTrack)
                val dur = asset.durationUs.coerceAtLeast(1L)
                val buf = ByteBuffer.allocate(32 * 1024)
                var count = 0
                // Sample compressed packet energy distribution quickly (ultra-fast on long 4K clips)
                while (count < 2400) {
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) break
                    val ts = extractor.sampleTime
                    val bin = ((ts.toDouble() / dur.toDouble()) * bins).toInt().coerceIn(0, bins - 1)
                    var sum = 0
                    val step = (size / 64).coerceAtLeast(1)
                    var idx = 0
                    while (idx < size) {
                        sum += abs(buf.get(idx).toInt())
                        idx += step
                    }
                    val energy = (sum.toFloat() / ((size / step).coerceAtLeast(1) * 128f)).coerceIn(0f, 1f)
                    if (energy > peaks[bin]) peaks[bin] = energy
                    buf.clear()
                    extractor.advance()
                    count++
                }
                val maxVal = peaks.maxOrNull()?.coerceAtLeast(0.05f) ?: 1f
                for (i in peaks.indices) peaks[i] = (peaks[i] / maxVal).coerceIn(0.05f, 1f)
            } catch (_: Exception) {
                for (i in peaks.indices) peaks[i] = 0.25f + 0.35f * abs(kotlin.math.sin(i * 0.45f))
            } finally {
                runCatching { extractor.release() }
            }
            peaks
        }

    private fun classifyMediaType(mime: String, ext: String): MediaType = when {
        mime.startsWith("video/") || ext in videoExtensions -> MediaType.VIDEO
        mime.startsWith("audio/") || ext in audioExtensions -> MediaType.AUDIO
        mime.startsWith("image/") || ext in imageExtensions -> MediaType.IMAGE
        else -> MediaType.VIDEO
    }

    private fun guessMimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "3gp" -> "video/3gpp"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }
}
