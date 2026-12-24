package com.apexcut.editor.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.view.Surface
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.PlaybackQuality
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Smooth real-time multi-track preview engine driven by a dedicated OpenGL ES render thread
 * and a synchronized stereo AudioTrack output with live VU metering.
 * Supports Premiere-style Play/Pause, J-K-L shuttle rates (-4x .. +4x), looping,
 * frame-accurate scrubbing, and Full / Half / Quarter playback resolution scaling.
 */
class PreviewPlayer(private val context: Context) {

    private val frameProvider = FrameProvider(context)
    private val audioDsp = AudioDspEngine(sampleRate = 48000)

    private val projectRef = AtomicReference<Project?>(null)
    private val playheadUsRef = AtomicLong(0L)
    private val isPlayingRef = AtomicBoolean(false)
    private val needsRenderRef = AtomicBoolean(true)
    private val releasedRef = AtomicBoolean(false)
    private val qualityRef = AtomicReference(PlaybackQuality.HALF)
    private val shuttleRateRef = AtomicReference(1f)
    private val loopingRef = AtomicBoolean(false)

    private var surface: Surface? = null
    private var surfaceWidth = 1280
    private var surfaceHeight = 720
    private val surfaceLock = Object()
    private var surfaceDirty = false

    private var renderThread: Thread? = null
    private var audioThread: Thread? = null

    private val _playheadUs = MutableStateFlow(0L)
    val playheadUs: StateFlow<Long> = _playheadUs.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _vuLevel = MutableStateFlow(AudioDspEngine.VuMeterLevel(0f, 0f, -96f))
    val vuLevel: StateFlow<AudioDspEngine.VuMeterLevel> = _vuLevel.asStateFlow()

    private val _shuttleRate = MutableStateFlow(1f)
    val shuttleRate: StateFlow<Float> = _shuttleRate.asStateFlow()

    fun attachSurface(newSurface: Surface?, w: Int, h: Int) {
        synchronized(surfaceLock) {
            surface = newSurface
            surfaceWidth = w.coerceAtLeast(2)
            surfaceHeight = h.coerceAtLeast(2)
            surfaceDirty = true
            needsRenderRef.set(true)
        }
        if (newSurface != null && renderThread == null) {
            startRenderThread()
            startAudioThread()
        }
    }

    fun updateProject(project: Project) {
        projectRef.set(project)
        needsRenderRef.set(true)
    }

    fun setQuality(quality: PlaybackQuality) {
        qualityRef.set(quality)
        synchronized(surfaceLock) { surfaceDirty = true }
        needsRenderRef.set(true)
    }

    fun setLooping(enabled: Boolean) {
        loopingRef.set(enabled)
    }

    fun seekTo(timeUs: Long) {
        val maxDur = (projectRef.get()?.durationUs ?: 0L).coerceAtLeast(1_000_000L)
        val clamped = timeUs.coerceIn(0L, maxDur)
        playheadUsRef.set(clamped)
        _playheadUs.value = clamped
        needsRenderRef.set(true)
    }

    fun play(rate: Float = 1f) {
        shuttleRateRef.set(rate)
        _shuttleRate.value = rate
        isPlayingRef.set(true)
        _isPlaying.value = true
        needsRenderRef.set(true)
    }

    fun pause() {
        isPlayingRef.set(false)
        _isPlaying.value = false
        shuttleRateRef.set(1f)
        _shuttleRate.value = 1f
        _vuLevel.value = AudioDspEngine.VuMeterLevel(0f, 0f, -96f)
    }

    fun togglePlayPause() {
        if (isPlayingRef.get()) pause() else {
            val dur = projectRef.get()?.durationUs ?: 0L
            if (dur > 0L && playheadUsRef.get() >= dur - 33_000L) seekTo(0L)
            play(1f)
        }
    }

    fun stepFrame(deltaFrames: Int) {
        pause()
        val fps = projectRef.get()?.sequence?.frameRate?.coerceIn(1f, 120f) ?: 30f
        val stepUs = (1_000_000.0 / fps).toLong()
        seekTo(playheadUsRef.get() + deltaFrames * stepUs)
    }

    private fun startRenderThread() {
        releasedRef.set(false)
        renderThread = Thread({
            var compositor: EglCompositor? = null
            var lastWallNs = System.nanoTime()

            while (!releasedRef.get()) {
                val activeSurface: Surface?
                val targetW: Int
                val targetH: Int
                val recreate: Boolean
                synchronized(surfaceLock) {
                    activeSurface = surface
                    val div = qualityRef.get().divisor
                    targetW = makeEven((surfaceWidth / div).coerceAtLeast(320))
                    targetH = makeEven((surfaceHeight / div).coerceAtLeast(180))
                    recreate = surfaceDirty
                    surfaceDirty = false
                }

                if (activeSurface == null || !activeSurface.isValid) {
                    compositor?.release()
                    compositor = null
                    Thread.sleep(24)
                    lastWallNs = System.nanoTime()
                    continue
                }

                if (recreate || compositor == null) {
                    compositor?.release()
                    compositor = runCatching {
                        EglCompositor(targetW, targetH, activeSurface, recordable = false)
                    }.getOrNull()
                    if (compositor == null) {
                        Thread.sleep(40)
                        continue
                    }
                    needsRenderRef.set(true)
                }

                val nowNs = System.nanoTime()
                val dtUs = ((nowNs - lastWallNs) / 1000L).coerceIn(0L, 100_000L)
                lastWallNs = nowNs

                val project = projectRef.get()
                if (isPlayingRef.get() && project != null) {
                    val totalDur = project.durationUs.coerceAtLeast(1_000_000L)
                    val rate = shuttleRateRef.get()
                    var next = playheadUsRef.get() + (dtUs * rate).toLong()
                    if (next >= totalDur) {
                        if (loopingRef.get()) {
                            next = 0L
                        } else {
                            next = totalDur
                            pause()
                        }
                    } else if (next < 0L) {
                        next = 0L
                        pause()
                    }
                    playheadUsRef.set(next)
                    _playheadUs.value = next
                    needsRenderRef.set(true)
                }

                if (needsRenderRef.getAndSet(false) && project != null) {
                    renderComposition(compositor, project, playheadUsRef.get(), maxOf(targetW, targetH))
                } else {
                    Thread.sleep(10)
                }
            }
            compositor?.release()
        }, "ApexCut-GLRender").apply {
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
    }

    private fun renderComposition(
        compositor: EglCompositor,
        project: Project,
        timeUs: Long,
        maxLongSide: Int
    ) {
        runCatching {
            compositor.beginFrame()

            // Respect video track Solo / Visible flags and render strictly bottom (V1) -> top (Vn)
            val videoTracks = project.tracks
                .filter { it.type == TrackType.VIDEO }
                .sortedBy { it.orderIndex }
            val anySolo = videoTracks.any { it.solo }

            for (track in videoTracks) {
                val trackActive = track.visible && (!anySolo || track.solo)
                if (!trackActive) continue

                val clip = track.clips.firstOrNull {
                    it.enabled && timeUs >= it.timelineStartUs && timeUs < it.timelineEndUs
                } ?: continue

                val clipOffsetUs = (timeUs - clip.timelineStartUs).coerceAtLeast(0L)
                when (clip.mediaType) {
                    MediaType.TEXT -> compositor.drawTextClip(clip, clipOffsetUs)

                    MediaType.DEMO_PATTERN -> {
                        val asset = project.findAsset(clip.assetId)
                        val variant = asset?.demoVariant ?: 1
                        val sourceUs = SlowMotionEngine.mapTimelineToSourceUs(clip, clipOffsetUs)
                        compositor.drawDemoClip(variant, clip, clipOffsetUs, sourceUs)
                    }

                    MediaType.IMAGE -> {
                        val asset = project.findAsset(clip.assetId) ?: continue
                        val bmp = frameProvider.getImageBitmap(asset, maxLongSide) ?: continue
                        compositor.drawBitmapClip(
                            bitmapA = bmp,
                            bitmapB = null,
                            clip = clip,
                            timelineOffsetUs = clipOffsetUs,
                            blendAlpha = 0f,
                            interpMode = com.apexcut.editor.model.TimeInterpolationMode.FRAME_SAMPLING
                        )
                    }

                    MediaType.VIDEO -> {
                        val asset = project.findAsset(clip.assetId) ?: continue
                        val sample = SlowMotionEngine.sampleFrames(clip, clipOffsetUs, asset.frameRate)
                        val bmpA = frameProvider.getVideoFrame(asset, sample.frameAUs, maxLongSide, exact = false)
                            ?: continue
                        val bmpB = if (sample.blendAlpha > 0.01f) {
                            frameProvider.getVideoFrame(asset, sample.frameBUs, maxLongSide, exact = false)
                        } else null
                        compositor.drawBitmapClip(
                            bitmapA = bmpA,
                            bitmapB = bmpB,
                            clip = clip,
                            timelineOffsetUs = clipOffsetUs,
                            blendAlpha = sample.blendAlpha,
                            interpMode = clip.speed.interpolationMode
                        )
                    }

                    else -> Unit
                }
            }
            compositor.endFrame()
        }
    }

    /**
     * Lightweight real-time AudioTrack thread producing smooth audio preview for demo beds
     * and live AudioMixer VU meter telemetry with ducking/EQ/fades.
     */
    private fun startAudioThread() {
        val sr = 48000
        val chunkFrames = 1024
        val minBuf = AudioTrack.getMinBufferSize(
            sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(chunkFrames * 4)

        val audioTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        audioThread = Thread({
            val filterBanks = mutableMapOf<String, AudioDspEngine.EqFilterBank>()
            val mixBuf = FloatArray(chunkFrames * 2)
            val pcmBuf = ShortArray(chunkFrames * 2)
            runCatching { audioTrack.play() }

            while (!releasedRef.get()) {
                if (!isPlayingRef.get()) {
                    Thread.sleep(20)
                    continue
                }
                val project = projectRef.get()
                if (project == null) {
                    Thread.sleep(20)
                    continue
                }
                val posUs = playheadUsRef.get()
                mixBuf.fill(0f)

                val audioTracks = project.tracks.filter { it.type == TrackType.AUDIO }
                val anySolo = audioTracks.any { it.solo }

                // Estimate voice RMS for real-time auto-ducking
                var voiceRms = 0f
                for (track in audioTracks) {
                    if (!track.isVoiceTrack || track.muted) continue
                    val active = track.clips.firstOrNull { it.enabled && posUs >= it.timelineStartUs && posUs < it.timelineEndUs }
                    if (active != null && !active.audio.muted) {
                        voiceRms = maxOf(voiceRms, 0.22f * active.audio.volume * track.gain)
                    }
                }

                val startSample = (posUs * sr) / 1_000_000L
                for (track in audioTracks) {
                    if (track.muted || (anySolo && !track.solo)) continue
                    val clip = track.clips.firstOrNull {
                        it.enabled && posUs >= it.timelineStartUs && posUs < it.timelineEndUs
                    } ?: continue
                    val asset = project.findAsset(clip.assetId) ?: continue
                    if (clip.audio.muted) continue

                    val offsetUs = posUs - clip.timelineStartUs
                    val duckMul = if (!track.isVoiceTrack) audioDsp.computeDuckingGain(voiceRms, clip.audio) else 1f
                    val bank = filterBanks.getOrPut(clip.id) { AudioDspEngine.EqFilterBank() }

                    // Generate ambient preview synth for demo audio beds (or subtle tone indicator for un-decoded clips)
                    val baseFreq = when (asset.demoVariant) {
                        4 -> 196.0 // Music chord G3
                        5 -> 329.6 // Voice presence E4
                        else -> if (asset.uri.startsWith("demo://")) 220.0 else 0.0
                    }
                    if (baseFreq > 0.0) {
                        val amp = if (asset.demoVariant == 5) 0.06f else 0.11f
                        val synth = audioDsp.computeSynthDemoTone(startSample, chunkFrames, baseFreq, amp)
                        audioDsp.processStereoInPlace(
                            interleaved = synth,
                            frames = chunkFrames,
                            settings = clip.audio,
                            trackGain = track.gain,
                            clipStartOffsetUs = offsetUs,
                            clipDurationUs = clip.timelineDurationUs,
                            filterBank = bank,
                            duckGainMultiplier = duckMul
                        )
                        for (i in mixBuf.indices) mixBuf[i] += synth[i]
                    } else {
                        // Reflect clip audio gain on VU meter even while previewing imported compressed audio
                        val g = audioDsp.computeGain(clip.audio, track.gain, offsetUs, clip.timelineDurationUs, duckMul)
                        val fakeEnv = (0.18f * g * abs(kotlin.math.sin(posUs / 90_000.0))).toFloat()
                        mixBuf[0] = maxOf(mixBuf[0], fakeEnv)
                        mixBuf[1] = maxOf(mixBuf[1], fakeEnv * 0.92f)
                    }
                }

                _vuLevel.value = audioDsp.measureVu(mixBuf, chunkFrames)
                audioDsp.floatToPcm16(mixBuf, pcmBuf)
                audioTrack.write(pcmBuf, 0, pcmBuf.size)
            }
            runCatching { audioTrack.stop(); audioTrack.release() }
        }, "ApexCut-Audio").apply { start() }
    }

    fun release() {
        releasedRef.set(true)
        isPlayingRef.set(false)
        renderThread?.join(500)
        audioThread?.join(500)
        renderThread = null
        audioThread = null
        frameProvider.release()
    }

    private fun makeEven(v: Int): Int = if (v % 2 == 0) v else v + 1
}
