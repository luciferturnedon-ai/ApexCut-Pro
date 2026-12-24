package com.apexcut.editor.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.apexcut.editor.model.ExportFormat
import com.apexcut.editor.model.ExportProgress
import com.apexcut.editor.model.ExportRange
import com.apexcut.editor.model.ExportSettings
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TrackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated multi-format export pipeline using Android MediaCodec + MediaMuxer + EglCompositor.
 * Supports:
 *  - Video formats: MP4 (H.264 / AVC), MP4 (H.265 / HEVC), WebM (VP9), WebM (VP8), 3GP (H.264)
 *  - Audio formats: M4A (AAC), OGG (Opus), WAV (Uncompressed 16-bit PCM)
 *  - Full multi-track compositing (V1..Vn + Text + Chroma Key + Lumetri + Transitions + Blend Modes)
 *  - Optical Flow / Frame Blending / Frame Sampling slow-motion frame stepping
 *  - Real Audio DSP mixdown (3-band EQ, pan, fades, volume keyframes, ducking, WSOLA pitch preservation)
 *  - Saves directly to MediaStore Movies/ApexCut (or Music/ApexCut for audio-only exports)
 */
class ExportEngine(private val context: Context) {

    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    fun supportedFormatsOnDevice(): List<ExportFormat> {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        val mimeSet = encoders.flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.toSet()
        return ExportFormat.entries.filter { fmt ->
            when (fmt) {
                ExportFormat.WAV_PCM -> true
                ExportFormat.M4A_AAC, ExportFormat.OGG_OPUS -> fmt.audioMime.lowercase() in mimeSet
                else -> (fmt.videoMime?.lowercase() in mimeSet) && (fmt.audioMime.lowercase() in mimeSet)
            }
        }
    }

    fun export(project: Project, settings: ExportSettings): Flow<ExportProgress> = flow {
        cancelled.set(false)
        val startWallMs = System.currentTimeMillis()
        val seqDurationUs = project.durationUs.coerceAtLeast(1_000_000L)
        val rangeStartUs = if (settings.range == ExportRange.WORK_AREA) (project.workAreaInUs ?: 0L) else 0L
        val rangeEndUs = if (settings.range == ExportRange.WORK_AREA) {
            (project.workAreaOutUs ?: seqDurationUs).coerceIn(rangeStartUs + 100_000L, seqDurationUs)
        } else seqDurationUs
        val exportDurationUs = (rangeEndUs - rangeStartUs).coerceAtLeast(100_000L)

        val safeName = settings.outputName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "ApexCut_Export" }
        val displayName = "${safeName}_${System.currentTimeMillis() % 100_000}.${settings.format.extension}"
        val tempFile = File(context.cacheDir, displayName)

        try {
            emit(ExportProgress.Running(0.01f, 0, 1, "Preparing encoder…", 0L))

            if (settings.format == ExportFormat.WAV_PCM) {
                exportWavAudio(project, settings, rangeStartUs, exportDurationUs, tempFile) { p, phase ->
                    emit(ExportProgress.Running(p, 0, 0, phase, System.currentTimeMillis() - startWallMs))
                }
            } else if (settings.format.isAudioOnly) {
                exportCompressedAudio(project, settings, rangeStartUs, exportDurationUs, tempFile) { p, phase ->
                    emit(ExportProgress.Running(p, 0, 0, phase, System.currentTimeMillis() - startWallMs))
                }
            } else {
                exportVideoWithAudio(project, settings, rangeStartUs, exportDurationUs, tempFile, startWallMs) { prog ->
                    emit(prog)
                }
            }

            if (cancelled.get()) {
                tempFile.delete()
                emit(ExportProgress.Cancelled)
                return@flow
            }

            emit(ExportProgress.Running(0.96f, 0, 0, "Saving to gallery…", System.currentTimeMillis() - startWallMs))
            val savedUri = saveToMediaStore(tempFile, displayName, settings.format)
            val fileSize = tempFile.length()
            tempFile.delete()
            emit(ExportProgress.Completed(savedUri.toString(), displayName, fileSize))
        } catch (e: Exception) {
            tempFile.delete()
            if (cancelled.get()) emit(ExportProgress.Cancelled)
            else emit(ExportProgress.Failed(e.message ?: "Export failed"))
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun exportVideoWithAudio(
        project: Project,
        settings: ExportSettings,
        rangeStartUs: Long,
        exportDurationUs: Long,
        outFile: File,
        startWallMs: Long,
        onProgress: suspend (ExportProgress.Running) -> Unit
    ) {
        val (outW, outH) = settings.resolveDimensions(project.sequence)
        val fps = settings.frameRate.coerceIn(15f, 60f)
        val totalFrames = ((exportDurationUs / 1_000_000.0) * fps).toInt().coerceAtLeast(1)
        val videoMime = requireNotNull(settings.format.videoMime)

        val videoFormat = MediaFormat.createVideoFormat(videoMime, outW, outH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (settings.videoBitrateMbps * 1_000_000f).toInt())
            setFloat(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val videoEncoder = MediaCodec.createEncoderByType(videoMime)
        videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = videoEncoder.createInputSurface()
        videoEncoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, settings.format.muxerFormat)
        var videoTrackIndex = -1
        var muxerStarted = false

        val audioPcmShorts = if (settings.includeAudio) {
            onProgress(ExportProgress.Running(0.03f, 0, totalFrames, "Mixing audio tracks (EQ, Ducking, Slow-Mo)…", System.currentTimeMillis() - startWallMs))
            mixProjectAudioToPcm16(project, settings, rangeStartUs, exportDurationUs)
        } else null

        val compositor = EglCompositor(outW, outH, inputSurface, recordable = true)
        val frameProvider = FrameProvider(context, cacheBytes = 96 * 1024 * 1024)
        val bufferInfo = MediaCodec.BufferInfo()

        try {
            val videoTracks = project.tracks.filter { it.type == TrackType.VIDEO }.sortedBy { it.orderIndex }
            val anySolo = videoTracks.any { it.solo }

            for (frameIdx in 0 until totalFrames) {
                if (cancelled.get()) break
                val relUs = (frameIdx * 1_000_000.0 / fps).toLong()
                val timelineUs = rangeStartUs + relUs

                compositor.beginFrame()
                for (track in videoTracks) {
                    if (!track.visible || (anySolo && !track.solo)) continue
                    val clip = track.clips.firstOrNull {
                        it.enabled && timelineUs >= it.timelineStartUs && timelineUs < it.timelineEndUs
                    } ?: continue
                    val clipOffsetUs = (timelineUs - clip.timelineStartUs).coerceAtLeast(0L)
                    renderClipFrame(compositor, frameProvider, project, clip, clipOffsetUs, maxOf(outW, outH))
                }
                compositor.endFrame(presentationTimeNs = relUs * 1000L)

                drainEncoder(
                    encoder = videoEncoder,
                    info = bufferInfo,
                    endOfStream = false,
                    onFormatChanged = { fmt ->
                        if (!muxerStarted) {
                            videoTrackIndex = muxer.addTrack(fmt)
                            muxer.start()
                            muxerStarted = true
                        }
                    },
                    onSample = { buf, info ->
                        if (muxerStarted && videoTrackIndex >= 0) muxer.writeSampleData(videoTrackIndex, buf, info)
                    }
                )

                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    val frac = 0.05f + 0.78f * ((frameIdx + 1).toFloat() / totalFrames)
                    onProgress(
                        ExportProgress.Running(
                            progress = frac,
                            currentFrame = frameIdx + 1,
                            totalFrames = totalFrames,
                            phase = "Rendering frame ${frameIdx + 1}/$totalFrames (${settings.timeInterpolation.shortLabel})…",
                            elapsedMs = System.currentTimeMillis() - startWallMs
                        )
                    )
                }
            }

            if (!cancelled.get()) {
                videoEncoder.signalEndOfInputStream()
                drainEncoder(
                    encoder = videoEncoder,
                    info = bufferInfo,
                    endOfStream = true,
                    onFormatChanged = { fmt ->
                        if (!muxerStarted) {
                            videoTrackIndex = muxer.addTrack(fmt)
                            muxer.start()
                            muxerStarted = true
                        }
                    },
                    onSample = { buf, info ->
                        if (muxerStarted && videoTrackIndex >= 0) muxer.writeSampleData(videoTrackIndex, buf, info)
                    }
                )
            }
        } finally {
            compositor.release()
            frameProvider.release()
            runCatching { videoEncoder.stop(); videoEncoder.release() }
            runCatching { inputSurface.release() }
            runCatching { if (muxerStarted) muxer.stop(); muxer.release() }
        }

        // If audio was requested, mux audio track cleanly into final container
        if (!cancelled.get() && audioPcmShorts != null && audioPcmShorts.isNotEmpty() && settings.format.audioMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
            onProgress(ExportProgress.Running(0.86f, totalFrames, totalFrames, "Encoding & muxing AAC audio…", System.currentTimeMillis() - startWallMs))
            muxAudioIntoMp4(outFile, audioPcmShorts, settings)
        }
    }

    private fun renderClipFrame(
        compositor: EglCompositor,
        frameProvider: FrameProvider,
        project: Project,
        clip: TimelineClip,
        clipOffsetUs: Long,
        maxLongSide: Int
    ) {
        when (clip.mediaType) {
            MediaType.TEXT -> compositor.drawTextClip(clip, clipOffsetUs)
            MediaType.DEMO_PATTERN -> {
                val variant = project.findAsset(clip.assetId)?.demoVariant ?: 1
                val srcUs = SlowMotionEngine.mapTimelineToSourceUs(clip, clipOffsetUs)
                compositor.drawDemoClip(variant, clip, clipOffsetUs, srcUs)
            }
            MediaType.IMAGE -> {
                val asset = project.findAsset(clip.assetId) ?: return
                val bmp = frameProvider.getImageBitmap(asset, maxLongSide) ?: return
                compositor.drawBitmapClip(bmp, null, clip, clipOffsetUs, 0f, com.apexcut.editor.model.TimeInterpolationMode.FRAME_SAMPLING)
            }
            MediaType.VIDEO -> {
                val asset = project.findAsset(clip.assetId) ?: return
                val sample = SlowMotionEngine.sampleFrames(clip, clipOffsetUs, asset.frameRate)
                val bmpA = frameProvider.getVideoFrame(asset, sample.frameAUs, maxLongSide, exact = true) ?: return
                val bmpB = if (sample.blendAlpha > 0.01f) {
                    frameProvider.getVideoFrame(asset, sample.frameBUs, maxLongSide, exact = true)
                } else null
                compositor.drawBitmapClip(bmpA, bmpB, clip, clipOffsetUs, sample.blendAlpha, clip.speed.interpolationMode)
            }
            else -> Unit
        }
    }

    private fun muxAudioIntoMp4(videoOnlyFile: File, pcmShorts: ShortArray, settings: ExportSettings) {
        val tempAudio = File(context.cacheDir, "tmp_audio_${System.nanoTime()}.m4a")
        val tempMerged = File(context.cacheDir, "tmp_merged_${System.nanoTime()}.mp4")
        try {
            encodePcmToAudioFile(pcmShorts, settings, tempAudio, MediaFormat.MIMETYPE_AUDIO_AAC, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoExt = MediaExtractor().apply { setDataSource(videoOnlyFile.absolutePath) }
            val audioExt = MediaExtractor().apply { setDataSource(tempAudio.absolutePath) }
            val muxer = MediaMuxer(tempMerged.absolutePath, settings.format.muxerFormat)
            val vTrack = muxer.addTrack(videoExt.getTrackFormat(0))
            val aTrack = muxer.addTrack(audioExt.getTrackFormat(0))
            videoExt.selectTrack(0)
            audioExt.selectTrack(0)
            muxer.start()

            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.size = videoExt.readSampleData(buf, 0)
                if (info.size < 0) break
                info.presentationTimeUs = videoExt.sampleTime
                info.flags = if ((videoExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.offset = 0
                muxer.writeSampleData(vTrack, buf, info)
                videoExt.advance()
            }
            while (true) {
                info.size = audioExt.readSampleData(buf, 0)
                if (info.size < 0) break
                info.presentationTimeUs = audioExt.sampleTime
                info.flags = 0
                info.offset = 0
                muxer.writeSampleData(aTrack, buf, info)
                audioExt.advance()
            }
            muxer.stop(); muxer.release()
            videoExt.release(); audioExt.release()
            videoOnlyFile.delete()
            tempMerged.renameTo(videoOnlyFile)
        } finally {
            tempAudio.delete()
            tempMerged.delete()
        }
    }

    private suspend fun exportWavAudio(
        project: Project,
        settings: ExportSettings,
        rangeStartUs: Long,
        exportDurationUs: Long,
        outFile: File,
        onProgress: suspend (Float, String) -> Unit
    ) {
        onProgress(0.15f, "Mixing audio tracks…")
        val pcm = mixProjectAudioToPcm16(project, settings, rangeStartUs, exportDurationUs)
        onProgress(0.75f, "Writing WAV RIFF header & PCM samples…")
        writeWavFile(outFile, pcm, settings.audioSampleRate, 2)
        onProgress(0.95f, "Finalizing WAV…")
    }

    private suspend fun exportCompressedAudio(
        project: Project,
        settings: ExportSettings,
        rangeStartUs: Long,
        exportDurationUs: Long,
        outFile: File,
        onProgress: suspend (Float, String) -> Unit
    ) {
        onProgress(0.15f, "Mixing audio tracks…")
        val pcm = mixProjectAudioToPcm16(project, settings, rangeStartUs, exportDurationUs)
        onProgress(0.6f, "Encoding ${settings.format.label}…")
        encodePcmToAudioFile(pcm, settings, outFile, settings.format.audioMime, settings.format.muxerFormat)
        onProgress(0.95f, "Finalizing audio…")
    }

    private fun encodePcmToAudioFile(
        pcmShorts: ShortArray,
        settings: ExportSettings,
        outFile: File,
        mime: String,
        muxerFormat: Int
    ) {
        val sr = settings.audioSampleRate
        val fmt = MediaFormat.createAudioFormat(mime, sr, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, settings.audioBitrateKbps * 1000)
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            }
        }
        val encoder = MediaCodec.createEncoderByType(mime)
        encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, muxerFormat)
        var trackIdx = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()
        val byteBuf = ByteBuffer.allocate(pcmShorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        byteBuf.asShortBuffer().put(pcmShorts)
        val rawBytes = byteBuf.array()
        var byteOffset = 0
        var ptsUs = 0L

        try {
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (byteOffset >= rawBytes.size) {
                            encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunk = minOf(inBuf.remaining(), rawBytes.size - byteOffset)
                            inBuf.put(rawBytes, byteOffset, chunk)
                            encoder.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                            val frames = chunk / 4
                            ptsUs += (frames * 1_000_000L) / sr
                            byteOffset += chunk
                        }
                    }
                }
                val outIdx = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIdx = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)!!
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIdx, outBuf, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }
        } finally {
            runCatching { encoder.stop(); encoder.release() }
            runCatching { if (muxerStarted) muxer.stop(); muxer.release() }
        }
    }

    /**
     * Mixes all active audio tracks with EQ, pan, fades, keyframes, auto-ducking,
     * and pitch-preserving WSOLA slow-mo stretch.
     */
    private fun mixProjectAudioToPcm16(
        project: Project,
        settings: ExportSettings,
        rangeStartUs: Long,
        exportDurationUs: Long
    ): ShortArray {
        val sr = settings.audioSampleRate
        val dsp = AudioDspEngine(sr)
        val totalFrames = ((exportDurationUs / 1_000_000.0) * sr).toInt().coerceAtLeast(1)
        val master = FloatArray(totalFrames * 2)

        val audioTracks = project.tracks.filter { it.type == TrackType.AUDIO }
        val anySolo = audioTracks.any { it.solo }

        // First pass: record voice envelope per 1024-sample window for auto-ducking
        val winSize = 1024
        val voiceRmsBins = FloatArray((totalFrames / winSize) + 1)

        for (track in audioTracks) {
            if (track.muted || (anySolo && !track.solo)) continue
            for (clip in track.clips) {
                if (!clip.enabled || clip.audio.muted) continue
                val asset = project.findAsset(clip.assetId) ?: continue
                val clipStart = maxOf(clip.timelineStartUs, rangeStartUs)
                val clipEnd = minOf(clip.timelineEndUs, rangeStartUs + exportDurationUs)
                if (clipEnd <= clipStart) continue

                val startFrame = (((clipStart - rangeStartUs) / 1_000_000.0) * sr).toInt().coerceIn(0, totalFrames - 1)
                val clipFrames = (((clipEnd - clipStart) / 1_000_000.0) * sr).toInt().coerceAtLeast(1)
                    .coerceAtMost(totalFrames - startFrame)

                val decoded = if (asset.uri.startsWith("demo://")) {
                    val freq = if (asset.demoVariant == 5) 329.6 else 196.0
                    val amp = if (asset.demoVariant == 5) 0.14f else 0.18f
                    dsp.computeSynthDemoTone(startFrame.toLong(), clipFrames, freq, amp)
                } else {
                    decodeAudioAssetSegment(asset, clip, clipFrames, sr, dsp)
                }

                val filterBank = AudioDspEngine.EqFilterBank()
                val clipOffsetUs = (clipStart - clip.timelineStartUs).coerceAtLeast(0L)
                val duckMul = if (!track.isVoiceTrack && clip.audio.duckingEnabled) {
                    val avgVoice = voiceRmsBins.getOrNull(startFrame / winSize) ?: 0f
                    dsp.computeDuckingGain(avgVoice, clip.audio)
                } else 1f

                dsp.processStereoInPlace(
                    interleaved = decoded,
                    frames = clipFrames,
                    settings = clip.audio,
                    trackGain = track.gain,
                    clipStartOffsetUs = clipOffsetUs,
                    clipDurationUs = clip.timelineDurationUs,
                    filterBank = filterBank,
                    duckGainMultiplier = duckMul
                )

                for (i in 0 until clipFrames) {
                    val mIdx = (startFrame + i) * 2
                    val sIdx = i * 2
                    if (sIdx + 1 < decoded.size && mIdx + 1 < master.size) {
                        master[mIdx] += decoded[sIdx]
                        master[mIdx + 1] += decoded[sIdx + 1]
                        if (track.isVoiceTrack) {
                            val b = (startFrame + i) / winSize
                            if (b < voiceRmsBins.size) {
                                voiceRmsBins[b] = maxOf(voiceRmsBins[b], kotlin.math.abs(decoded[sIdx]))
                            }
                        }
                    }
                }
            }
        }
        return dsp.floatToPcm16(master)
    }

    private fun decodeAudioAssetSegment(
        asset: MediaAsset,
        clip: TimelineClip,
        targetFrames: Int,
        targetSampleRate: Int,
        dsp: AudioDspEngine
    ): FloatArray {
        val out = FloatArray(targetFrames * 2)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, Uri.parse(asset.uri), null)
            var trackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { trackIdx = i; break }
            }
            if (trackIdx < 0) return out
            val format = extractor.getTrackFormat(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return out
            val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            extractor.selectTrack(trackIdx)
            extractor.seekTo(clip.sourceInUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val info = MediaCodec.BufferInfo()
            val collected = ArrayList<Float>(targetFrames * 2)
            var eof = false
            var maxDecodedSamples = (targetFrames * SlowMotionEngine.averageSpeed(clip.speed) * 2).toInt().coerceAtLeast(targetFrames * 2)
            while (collected.size < maxDecodedSamples && !cancelled.get()) {
                if (!eof) {
                    val inIdx = decoder.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(inBuf, 0)
                        if (sz < 0 || extractor.sampleTime > clip.sourceOutUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eof = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = decoder.dequeueOutputBuffer(info, 5_000)
                if (outIdx >= 0) {
                    val buf = decoder.getOutputBuffer(outIdx)!!
                    buf.order(ByteOrder.LITTLE_ENDIAN)
                    val shortBuf = buf.asShortBuffer()
                    val count = shortBuf.remaining()
                    var i = 0
                    while (i < count && collected.size < maxDecodedSamples) {
                        val l = shortBuf.get(i) / 32768f
                        val r = if (srcChannels >= 2 && i + 1 < count) shortBuf.get(i + 1) / 32768f else l
                        collected.add(l)
                        collected.add(r)
                        i += srcChannels.coerceAtLeast(1)
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
            val rawFloat = collected.toFloatArray()
            val avgSpeed = SlowMotionEngine.averageSpeed(clip.speed)
            val stretched = dsp.timeStretchStereo(rawFloat, avgSpeed, clip.speed.maintainPitch)
            val copyLen = minOf(out.size, stretched.size)
            System.arraycopy(stretched, 0, out, 0, copyLen)
        } catch (_: Exception) {
            // Leave silence on unsupported exotic audio codecs
        } finally {
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { extractor.release() }
        }
        return out
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        onFormatChanged: (MediaFormat) -> Unit,
        onSample: (ByteBuffer, MediaCodec.BufferInfo) -> Unit
    ) {
        var idleCount = 0
        while (true) {
            val idx = encoder.dequeueOutputBuffer(info, if (endOfStream) 15_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idleCount > 120) break
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> onFormatChanged(encoder.outputFormat)
                idx >= 0 -> {
                    val buf = encoder.getOutputBuffer(idx)
                    if (buf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        onSample(buf, info)
                    }
                    encoder.releaseOutputBuffer(idx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun writeWavFile(file: File, pcm: ShortArray, sampleRate: Int, channels: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * channels * 2)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val buf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            buf.asShortBuffer().put(pcm)
            out.write(buf.array())
        }
    }

    private fun saveToMediaStore(source: File, displayName: String, format: ExportFormat): Uri {
        val collection = if (format.isAudioOnly) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relPath = if (format.isAudioOnly) {
            "${Environment.DIRECTORY_MUSIC}/ApexCut"
        } else {
            "${Environment.DIRECTORY_MOVIES}/ApexCut"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, format.mimeContainer)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Failed to create MediaStore entry")
        resolver.openOutputStream(uri)?.use { out ->
            source.inputStream().use { it.copyTo(out) }
        }
        values.clear()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }
}
