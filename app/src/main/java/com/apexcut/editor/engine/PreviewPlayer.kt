package com.apexcut.editor.engine

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.net.Uri
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.PlaybackQuality
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sin

/**
 * Smooth real-time multi-track preview engine powered by:
 *  - Media3 ExoPlayer hardware video decoders bound to OpenGL ES external OES SurfaceTextures
 *    (up to 3 simultaneous stacked video tracks composited at 60 fps through all GLSL shaders:
 *    Motion, Lumetri Color, FX, Chroma Key, Blend Modes, Transitions, and Titles!)
 *  - Media3 ExoPlayer hardware audio decoders (up to 4 simultaneous audio tracks) for crisp,
 *    zero-buzz, synchronized real audio playback with speed/pitch control, fades, mute, solo,
 *    volume keyframes, and auto-ducking.
 *  - Graceful FrameProvider fallback for image clips or unsupported exotic formats during scrubbing.
 */
@OptIn(UnstableApi::class)
class PreviewPlayer(private val context: Context) {

    companion object {
        private const val TAG = "ApexCutPreview"
        private const val MAX_VIDEO_SLOTS = 3
        private const val MAX_AUDIO_SLOTS = 4
        private const val DRIFT_THRESHOLD_MS = 220L
        private const val SCRUB_SEEK_THROTTLE_MS = 45L
    }

    private val frameProvider = FrameProvider(context)
    private val audioDsp = AudioDspEngine(sampleRate = 48000)
    private val mainHandler = Handler(Looper.getMainLooper())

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

    private val _playheadUs = MutableStateFlow(0L)
    val playheadUs: StateFlow<Long> = _playheadUs.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _vuLevel = MutableStateFlow(AudioDspEngine.VuMeterLevel(0f, 0f, -96f))
    val vuLevel: StateFlow<AudioDspEngine.VuMeterLevel> = _vuLevel.asStateFlow()

    private val _shuttleRate = MutableStateFlow(1f)
    val shuttleRate: StateFlow<Float> = _shuttleRate.asStateFlow()

    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError.asStateFlow()

    // --- OpenGL ES external video slots (created/destroyed on GL thread) ---
    private class VideoOesSlot(val index: Int) {
        @Volatile var oesTexId: Int = 0
        @Volatile var surfaceTexture: SurfaceTexture? = null
        @Volatile var surface: Surface? = null
        val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
        val frameAvailable = AtomicBoolean(false)
        val hasFrame = AtomicBoolean(false)
        @Volatile var boundClipId: String? = null
        @Volatile var boundAssetId: String? = null
        @Volatile var videoWidth: Int = 1280
        @Volatile var videoHeight: Int = 720
    }

    private val videoSlots = Array(MAX_VIDEO_SLOTS) { VideoOesSlot(it) }

    // --- Main-thread ExoPlayer pools ---
    private val videoPlayers = arrayOfNulls<ExoPlayer>(MAX_VIDEO_SLOTS)
    private val videoPlayerAssets = arrayOfNulls<String>(MAX_VIDEO_SLOTS)
    private val videoPlayerFailedAssets = mutableSetOf<String>()

    private val audioPlayers = arrayOfNulls<ExoPlayer>(MAX_AUDIO_SLOTS)
    private val audioPlayerAssets = arrayOfNulls<String>(MAX_AUDIO_SLOTS)
    private val audioPlayerClipIds = arrayOfNulls<String>(MAX_AUDIO_SLOTS)
    private var lastScrubSeekWallMs = 0L

    private val syncRunnable = object : Runnable {
        override fun run() {
            if (releasedRef.get()) return
            syncPlayersOnMain()
            if (isPlayingRef.get()) {
                mainHandler.postDelayed(this, 33L)
            }
        }
    }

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
        }
        requestMainSync(immediate = true)
    }

    fun updateProject(project: Project) {
        projectRef.set(project)
        needsRenderRef.set(true)
        requestMainSync(immediate = true)
    }

    fun setQuality(quality: PlaybackQuality) {
        qualityRef.set(quality)
        synchronized(surfaceLock) { surfaceDirty = true }
        needsRenderRef.set(true)
    }

    fun setLooping(enabled: Boolean) {
        loopingRef.set(enabled)
    }

    fun clearPlaybackError() {
        _playbackError.value = null
    }

    fun seekTo(timeUs: Long) {
        val maxDur = (projectRef.get()?.durationUs ?: 0L).coerceAtLeast(1_000_000L)
        val clamped = timeUs.coerceIn(0L, maxDur)
        playheadUsRef.set(clamped)
        _playheadUs.value = clamped
        needsRenderRef.set(true)
        requestMainSync(immediate = true)
    }

    fun play(rate: Float = 1f) {
        val proj = projectRef.get()
        if (proj != null && proj.durationUs > 0L && rate > 0f && playheadUsRef.get() >= proj.durationUs - 33_000L) {
            playheadUsRef.set(0L)
            _playheadUs.value = 0L
        }
        shuttleRateRef.set(rate)
        _shuttleRate.value = rate
        isPlayingRef.set(true)
        _isPlaying.value = true
        needsRenderRef.set(true)
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.post(syncRunnable)
    }

    fun pause() {
        isPlayingRef.set(false)
        _isPlaying.value = false
        shuttleRateRef.set(1f)
        _shuttleRate.value = 1f
        _vuLevel.value = AudioDspEngine.VuMeterLevel(0f, 0f, -96f)
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.post {
            videoPlayers.forEach { it?.pause() }
            audioPlayers.forEach { it?.pause() }
        }
    }

    fun togglePlayPause() {
        if (isPlayingRef.get()) pause() else play(1f)
    }

    fun stepFrame(deltaFrames: Int) {
        pause()
        val fps = projectRef.get()?.sequence?.frameRate?.coerceIn(1f, 120f) ?: 30f
        val stepUs = (1_000_000.0 / fps).toLong()
        seekTo(playheadUsRef.get() + deltaFrames * stepUs)
    }

    private fun requestMainSync(immediate: Boolean = false) {
        mainHandler.post {
            if (releasedRef.get()) return@post
            val now = android.os.SystemClock.elapsedRealtime()
            if (!isPlayingRef.get() && !immediate && now - lastScrubSeekWallMs < SCRUB_SEEK_THROTTLE_MS) {
                return@post
            }
            syncPlayersOnMain()
        }
    }

    private fun getOrCreateVideoPlayer(slotIndex: Int): ExoPlayer {
        videoPlayers[slotIndex]?.let { existing ->
            val slotSurface = videoSlots[slotIndex].surface
            if (slotSurface != null && slotSurface.isValid) {
                existing.setVideoSurface(slotSurface)
            }
            return existing
        }
        val player = ExoPlayer.Builder(context)
            .build()
            .apply {
                setSeekParameters(SeekParameters.EXACT)
                repeatMode = Player.REPEAT_MODE_OFF
                videoSlots[slotIndex].surface?.takeIf { it.isValid }?.let { setVideoSurface(it) }
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            videoSlots[slotIndex].videoWidth = videoSize.width
                            videoSlots[slotIndex].videoHeight = videoSize.height
                            needsRenderRef.set(true)
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        videoSlots[slotIndex].hasFrame.set(true)
                        needsRenderRef.set(true)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val failedId = videoPlayerAssets[slotIndex]
                        if (failedId != null) videoPlayerFailedAssets.add(failedId)
                        Log.e(TAG, "Video ExoPlayer error slot=$slotIndex asset=$failedId: ${error.message}")
                        _playbackError.value = "Preview decoder issue: ${error.errorCodeName}"
                        needsRenderRef.set(true)
                    }
                })
            }
        videoPlayers[slotIndex] = player
        return player
    }

    private fun getOrCreateAudioPlayer(slotIndex: Int): ExoPlayer {
        audioPlayers[slotIndex]?.let { return it }
        val player = ExoPlayer.Builder(context)
            .build()
            .apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        Log.e(TAG, "Audio ExoPlayer error slot=$slotIndex: ${error.message}")
                    }
                })
            }
        audioPlayers[slotIndex] = player
        return player
    }

    private fun syncPlayersOnMain() {
        val project = projectRef.get() ?: return
        val timeUs = playheadUsRef.get()
        val playing = isPlayingRef.get()
        val shuttle = shuttleRateRef.get()
        val forwardPlay = playing && shuttle > 0f
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val allowSeekWhilePaused = !playing && (nowMs - lastScrubSeekWallMs >= SCRUB_SEEK_THROTTLE_MS)
        if (allowSeekWhilePaused) lastScrubSeekWallMs = nowMs

        // Identify active audio clips (respecting Mute / Solo)
        val audioTracks = project.tracks.filter { it.type == TrackType.AUDIO }
        val anyAudioSolo = audioTracks.any { it.solo }
        val activeAudioEntries = mutableListOf<Triple<TimelineClip, MediaAsset, Float>>()
        val linkedAudioClipIdsActive = mutableSetOf<String>()
        var voiceRms = 0f

        for (track in audioTracks) {
            val activeClip = track.clips.firstOrNull {
                it.enabled && timeUs >= it.timelineStartUs && timeUs < it.timelineEndUs
            } ?: continue
            linkedAudioClipIdsActive.add(activeClip.id)
            if (track.isVoiceTrack && !track.muted && !activeClip.audio.muted && (!anyAudioSolo || track.solo)) {
                voiceRms = maxOf(voiceRms, 0.25f * activeClip.audio.volume * track.gain)
            }
        }

        for (track in audioTracks) {
            if (track.muted || (anyAudioSolo && !track.solo)) continue
            val clip = track.clips.firstOrNull {
                it.enabled && timeUs >= it.timelineStartUs && timeUs < it.timelineEndUs
            } ?: continue
            val asset = project.findAsset(clip.assetId) ?: continue
            if (asset.uri.startsWith("demo://") || clip.audio.muted) continue
            val offsetUs = (timeUs - clip.timelineStartUs).coerceAtLeast(0L)
            val duckMul = if (!track.isVoiceTrack) audioDsp.computeDuckingGain(voiceRms, clip.audio) else 1f
            val gain = audioDsp.computeGain(clip.audio, track.gain, offsetUs, clip.timelineDurationUs, duckMul)
                .coerceIn(0f, 1f)
            activeAudioEntries.add(Triple(clip, asset, gain))
        }

        // Sync active video slots (bottom -> top V1..Vn)
        val videoTracks = project.tracks.filter { it.type == TrackType.VIDEO }.sortedBy { it.orderIndex }
        val anyVideoSolo = videoTracks.any { it.solo }
        val activeVideoEntries = mutableListOf<Pair<TimelineClip, MediaAsset>>()
        for (track in videoTracks) {
            if (!track.visible || (anyVideoSolo && !track.solo)) continue
            val clip = track.clips.firstOrNull {
                it.enabled && timeUs >= it.timelineStartUs && timeUs < it.timelineEndUs
            } ?: continue
            if (clip.mediaType != MediaType.VIDEO) continue
            val asset = project.findAsset(clip.assetId) ?: continue
            if (asset.uri.startsWith("demo://")) continue
            if (asset.id in videoPlayerFailedAssets) continue
            activeVideoEntries.add(clip to asset)
            if (activeVideoEntries.size >= MAX_VIDEO_SLOTS) break
        }

        val usedVideoSlots = mutableSetOf<Int>()
        for ((idx, pair) in activeVideoEntries.withIndex()) {
            val (clip, asset) = pair
            usedVideoSlots.add(idx)
            val slot = videoSlots[idx]
            val player = getOrCreateVideoPlayer(idx)

            val clipOffsetUs = (timeUs - clip.timelineStartUs).coerceAtLeast(0L)
            val dur = clip.timelineDurationUs.coerceAtLeast(1L)
            val frac = (clipOffsetUs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val instSpeed = SlowMotionEngine.speedAtFraction(clip.speed, frac)
            val sourceMs = SlowMotionEngine.mapTimelineToSourceUs(clip, clipOffsetUs) / 1000L

            if (videoPlayerAssets[idx] != asset.id) {
                videoPlayerAssets[idx] = asset.id
                slot.boundAssetId = asset.id
                slot.hasFrame.set(false)
                slot.videoWidth = asset.width.coerceAtLeast(1)
                slot.videoHeight = asset.height.coerceAtLeast(1)
                player.setMediaItem(MediaItem.fromUri(Uri.parse(asset.uri)), sourceMs)
                player.prepare()
            }
            slot.boundClipId = clip.id

            // If this video clip has NO linked audio clip currently active on an audio track, play its own audio
            val hasActiveLinkedAudio = clip.linkedClipId != null && clip.linkedClipId in linkedAudioClipIdsActive
            val ownAudioGain = if (!hasActiveLinkedAudio && asset.hasAudio && !clip.audio.muted) {
                audioDsp.computeGain(clip.audio, 1f, clipOffsetUs, clip.timelineDurationUs, 1f).coerceIn(0f, 1f)
            } else 0f
            player.volume = ownAudioGain

            val effectiveRate = (instSpeed * abs(shuttle)).coerceIn(0.1f, 8.0f)
            val pitch = if (clip.speed.maintainPitch) 1f else effectiveRate.coerceIn(0.25f, 4.0f)
            val curParams = player.playbackParameters
            if (abs(curParams.speed - effectiveRate) > 0.03f || abs(curParams.pitch - pitch) > 0.03f) {
                player.playbackParameters = PlaybackParameters(effectiveRate, pitch)
            }

            if (forwardPlay && !clip.speed.reverse) {
                val playerPosMs = player.currentPosition.coerceAtLeast(0L)
                if (abs(playerPosMs - sourceMs) > DRIFT_THRESHOLD_MS) {
                    player.seekTo(sourceMs)
                }
                if (!player.playWhenReady) player.play()
            } else {
                if (player.playWhenReady) player.pause()
                if (allowSeekWhilePaused || (playing && (clip.speed.reverse || shuttle < 0f))) {
                    if (abs(player.currentPosition - sourceMs) > 40L) {
                        player.seekTo(sourceMs)
                    }
                }
            }
        }

        // Pause unused video slots
        for (i in 0 until MAX_VIDEO_SLOTS) {
            if (i !in usedVideoSlots) {
                videoSlots[i].boundClipId = null
                videoPlayers[i]?.pause()
            }
        }

        // Sync active audio slots (real hardware decoded audio, zero buzz!)
        var meterLevel = 0f
        for (i in 0 until MAX_AUDIO_SLOTS) {
            val entry = activeAudioEntries.getOrNull(i)
            if (entry == null) {
                audioPlayerClipIds[i] = null
                audioPlayers[i]?.pause()
                continue
            }
            val (clip, asset, gain) = entry
            val player = getOrCreateAudioPlayer(i)
            val clipOffsetUs = (timeUs - clip.timelineStartUs).coerceAtLeast(0L)
            val dur = clip.timelineDurationUs.coerceAtLeast(1L)
            val frac = (clipOffsetUs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val instSpeed = SlowMotionEngine.speedAtFraction(clip.speed, frac)
            val sourceMs = SlowMotionEngine.mapTimelineToSourceUs(clip, clipOffsetUs) / 1000L

            if (audioPlayerAssets[i] != asset.id) {
                audioPlayerAssets[i] = asset.id
                player.setMediaItem(MediaItem.fromUri(Uri.parse(asset.uri)), sourceMs)
                player.prepare()
            }
            audioPlayerClipIds[i] = clip.id
            player.volume = gain

            val effectiveRate = (instSpeed * abs(shuttle)).coerceIn(0.1f, 8.0f)
            val pitch = if (clip.speed.maintainPitch) 1f else effectiveRate.coerceIn(0.25f, 4.0f)
            if (abs(player.playbackParameters.speed - effectiveRate) > 0.03f ||
                abs(player.playbackParameters.pitch - pitch) > 0.03f
            ) {
                player.playbackParameters = PlaybackParameters(effectiveRate, pitch)
            }

            if (forwardPlay && !clip.speed.reverse) {
                if (abs(player.currentPosition - sourceMs) > DRIFT_THRESHOLD_MS) {
                    player.seekTo(sourceMs)
                }
                if (!player.playWhenReady) player.play()
                val env = (0.35f + 0.35f * abs(sin(timeUs / 180_000.0))).toFloat()
                meterLevel = maxOf(meterLevel, (gain * env).coerceIn(0f, 1f))
            } else {
                player.pause()
            }
        }

        // Smooth VU readout when playing
        if (playing) {
            val left = meterLevel
            val right = (meterLevel * 0.94f).coerceIn(0f, 1f)
            val peakDb = if (left > 0.001f) (20f * kotlin.math.log10(left)).coerceAtLeast(-60f) else -96f
            _vuLevel.value = AudioDspEngine.VuMeterLevel(left, right, peakDb)
        }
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
                    destroyOesSlots(compositor)
                    compositor?.release()
                    compositor = null
                    Thread.sleep(24)
                    lastWallNs = System.nanoTime()
                    continue
                }

                if (recreate || compositor == null) {
                    destroyOesSlots(compositor)
                    compositor?.release()
                    compositor = runCatching {
                        EglCompositor(targetW, targetH, activeSurface, recordable = false)
                    }.getOrNull()
                    if (compositor == null) {
                        Thread.sleep(40)
                        continue
                    }
                    createOesSlots(compositor)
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

                // Update any newly decoded hardware video frames
                var anyNewVideoFrame = false
                for (slot in videoSlots) {
                    if (slot.frameAvailable.getAndSet(false)) {
                        runCatching {
                            slot.surfaceTexture?.let { st ->
                                st.updateTexImage()
                                st.getTransformMatrix(slot.texMatrix)
                                slot.hasFrame.set(true)
                                anyNewVideoFrame = true
                            }
                        }
                    }
                }

                if ((needsRenderRef.getAndSet(false) || anyNewVideoFrame) && project != null) {
                    renderComposition(compositor, project, playheadUsRef.get(), maxOf(targetW, targetH))
                } else {
                    Thread.sleep(10)
                }
            }
            destroyOesSlots(compositor)
            compositor?.release()
        }, "ApexCut-GLRender").apply {
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
    }

    private fun createOesSlots(compositor: EglCompositor) {
        compositor.makeCurrent()
        for (slot in videoSlots) {
            val texId = compositor.createExternalOesTexture()
            val st = SurfaceTexture(texId).apply {
                setOnFrameAvailableListener({
                    slot.frameAvailable.set(true)
                    needsRenderRef.set(true)
                }, mainHandler)
            }
            slot.oesTexId = texId
            slot.surfaceTexture = st
            slot.surface = Surface(st)
            slot.hasFrame.set(false)
        }
        // Attach surfaces to any already-created ExoPlayers on main thread
        mainHandler.post {
            for (i in 0 until MAX_VIDEO_SLOTS) {
                val s = videoSlots[i].surface
                if (s != null && s.isValid) {
                    videoPlayers[i]?.setVideoSurface(s)
                }
            }
        }
    }

    private fun destroyOesSlots(compositor: EglCompositor?) {
        mainHandler.post {
            for (i in 0 until MAX_VIDEO_SLOTS) {
                videoPlayers[i]?.setVideoSurface(null)
            }
        }
        for (slot in videoSlots) {
            runCatching { slot.surface?.release() }
            runCatching { slot.surfaceTexture?.release() }
            compositor?.deleteTexture(slot.oesTexId)
            slot.surface = null
            slot.surfaceTexture = null
            slot.oesTexId = 0
            slot.hasFrame.set(false)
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
                        // Prefer live hardware-decoded ExoPlayer OES SurfaceTexture slot!
                        val slot = videoSlots.firstOrNull {
                            it.boundClipId == clip.id && it.oesTexId != 0 && it.hasFrame.get()
                        }
                        if (slot != null) {
                            compositor.drawOesClip(
                                oesTexId = slot.oesTexId,
                                oesMatrix = slot.texMatrix,
                                videoW = slot.videoWidth,
                                videoH = slot.videoHeight,
                                clip = clip,
                                timelineOffsetUs = clipOffsetUs
                            )
                        } else if (asset.id in videoPlayerFailedAssets) {
                            // Graceful fallback only if hardware ExoPlayer couldn't decode this exotic format
                            val sample = SlowMotionEngine.sampleFrames(clip, clipOffsetUs, asset.frameRate)
                            val bmpA = frameProvider.getVideoFrame(asset, sample.frameAUs, maxLongSide, exact = false)
                                ?: continue
                            compositor.drawBitmapClip(
                                bitmapA = bmpA,
                                bitmapB = null,
                                clip = clip,
                                timelineOffsetUs = clipOffsetUs,
                                blendAlpha = 0f,
                                interpMode = com.apexcut.editor.model.TimeInterpolationMode.FRAME_SAMPLING
                            )
                        }
                    }

                    else -> Unit
                }
            }
            compositor.endFrame()
        }
    }

    fun release() {
        releasedRef.set(true)
        isPlayingRef.set(false)
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.post {
            videoPlayers.forEachIndexed { idx, p ->
                runCatching { p?.release() }
                videoPlayers[idx] = null
            }
            audioPlayers.forEachIndexed { idx, p ->
                runCatching { p?.release() }
                audioPlayers[idx] = null
            }
        }
        renderThread?.join(600)
        renderThread = null
        frameProvider.release()
    }

    private fun makeEven(v: Int): Int = if (v % 2 == 0) v else v + 1
}
