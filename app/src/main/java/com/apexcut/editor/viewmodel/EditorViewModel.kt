package com.apexcut.editor.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.apexcut.editor.data.MediaProbe
import com.apexcut.editor.data.ProjectRepository
import com.apexcut.editor.data.SequencePreset
import com.apexcut.editor.engine.AudioDspEngine
import com.apexcut.editor.engine.CopiedAttributes
import com.apexcut.editor.engine.ExportEngine
import com.apexcut.editor.engine.KeyframeEvaluator
import com.apexcut.editor.engine.PreviewPlayer
import com.apexcut.editor.engine.SlowMotionEngine
import com.apexcut.editor.engine.TimelineEngine
import com.apexcut.editor.model.BlendMode
import com.apexcut.editor.model.ColorGradeSettings
import com.apexcut.editor.model.ColorLookPreset
import com.apexcut.editor.model.ExportFormat
import com.apexcut.editor.model.ExportProgress
import com.apexcut.editor.model.ExportSettings
import com.apexcut.editor.model.InspectorTab
import com.apexcut.editor.model.LeftPanelTab
import com.apexcut.editor.model.MarkerColor
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.PlaybackQuality
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.SpeedRampPoint
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.ToolMode
import com.apexcut.editor.model.TrackType
import com.apexcut.editor.model.TransitionType
import com.apexcut.editor.model.WorkspacePreset
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val showHomeScreen: Boolean = false,
    val recentProjects: List<Project> = emptyList(),
    val project: Project = ProjectRepository.createDemoProject(),
    val selectedClipId: String? = "clip_v1_sunset",
    val activeTool: ToolMode = ToolMode.SELECT,
    val workspace: WorkspacePreset = WorkspacePreset.EDITING,
    val leftTab: LeftPanelTab = LeftPanelTab.PROJECT,
    val inspectorTab: InspectorTab = InspectorTab.SPEED,
    val playbackQuality: PlaybackQuality = PlaybackQuality.HALF,
    val snapEnabled: Boolean = true,
    val loopEnabled: Boolean = false,
    val safeMarginsVisible: Boolean = true,
    val zoomPxPerSec: Float = 90f,
    val showExportDialog: Boolean = false,
    val exportSettings: ExportSettings = ExportSettings(),
    val supportedFormats: List<ExportFormat> = ExportFormat.entries,
    val exportProgress: ExportProgress = ExportProgress.Idle,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val copiedAttributes: CopiedAttributes? = null,
    val statusMessage: String? = null,
    val saveIndicator: String = "Saved",
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    val waveforms: Map<String, FloatArray> = emptyMap(),
    val assetFilter: String = "All"
) {
    val selectedClip: TimelineClip?
        get() = selectedClipId?.let { project.findClip(it)?.second }
}

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ProjectRepository(application)
    private val timelineEngine = TimelineEngine()
    val previewPlayer = PreviewPlayer(application)
    private val exportEngine = ExportEngine(application)

    private val _uiState = MutableStateFlow(
        EditorUiState(
            supportedFormats = runCatching { exportEngine.supportedFormatsOnDevice() }
                .getOrDefault(ExportFormat.entries)
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val playheadUs: StateFlow<Long> = previewPlayer.playheadUs
    val isPlaying: StateFlow<Boolean> = previewPlayer.isPlaying
    val vuLevel: StateFlow<AudioDspEngine.VuMeterLevel> = previewPlayer.vuLevel
    val shuttleRate: StateFlow<Float> = previewPlayer.shuttleRate

    private var exportJob: Job? = null
    private var autoSaveJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = repository.listProjects()
            if (saved.isNotEmpty()) {
                val latest = saved.first()
                _uiState.update {
                    it.copy(
                        recentProjects = saved,
                        project = latest,
                        selectedClipId = latest.tracks.flatMap { t -> t.clips }.firstOrNull()?.id
                    )
                }
                previewPlayer.updateProject(latest)
                preloadMediaVisuals(latest)
            } else {
                val demo = ProjectRepository.createDemoProject()
                repository.saveProject(demo)
                _uiState.update {
                    it.copy(
                        recentProjects = listOf(demo),
                        project = demo,
                        selectedClipId = "clip_v1_sunset"
                    )
                }
                previewPlayer.updateProject(demo)
                preloadMediaVisuals(demo)
            }
        }
        viewModelScope.launch {
            previewPlayer.playbackError.collect { err ->
                if (err != null) {
                    toast(err)
                    previewPlayer.clearPlaybackError()
                }
            }
        }
    }

    // --- Surface & Preview Transport ---

    fun attachPreviewSurface(surface: Surface?, width: Int, height: Int) {
        previewPlayer.attachSurface(surface, width, height)
        previewPlayer.updateProject(_uiState.value.project)
    }

    fun togglePlayPause() = previewPlayer.togglePlayPause()
    fun pause() = previewPlayer.pause()
    fun seekTo(timeUs: Long) = previewPlayer.seekTo(timeUs)
    fun stepFrame(delta: Int) = previewPlayer.stepFrame(delta)

    fun shuttleReverse() {
        val cur = shuttleRate.value
        val next = when {
            !isPlaying.value -> -1f
            cur > 0f -> -1f
            cur == -1f -> -2f
            else -> -4f
        }
        previewPlayer.play(next)
    }

    fun shuttleForward() {
        val cur = shuttleRate.value
        val next = when {
            !isPlaying.value -> 1f
            cur < 0f -> 1f
            cur == 1f -> 2f
            else -> 4f
        }
        previewPlayer.play(next)
    }

    fun setPlaybackQuality(quality: PlaybackQuality) {
        previewPlayer.setQuality(quality)
        _uiState.update { it.copy(playbackQuality = quality) }
    }

    fun toggleLoop() {
        val next = !_uiState.value.loopEnabled
        previewPlayer.setLooping(next)
        _uiState.update { it.copy(loopEnabled = next) }
    }

    fun toggleSafeMargins() = _uiState.update { it.copy(safeMarginsVisible = !it.safeMarginsVisible) }

    // --- Workspace / Panels / Tools ---

    fun setWorkspace(preset: WorkspacePreset) {
        val (left, right) = when (preset) {
            WorkspacePreset.EDITING -> LeftPanelTab.PROJECT to InspectorTab.MOTION
            WorkspacePreset.COLOR -> LeftPanelTab.EFFECTS to InspectorTab.COLOR
            WorkspacePreset.EFFECTS -> LeftPanelTab.EFFECTS to InspectorTab.FX
            WorkspacePreset.AUDIO -> LeftPanelTab.AUDIO_FX to InspectorTab.AUDIO
            WorkspacePreset.GRAPHICS -> LeftPanelTab.GRAPHICS to InspectorTab.TEXT
        }
        _uiState.update { it.copy(workspace = preset, leftTab = left, inspectorTab = right) }
    }

    fun setLeftTab(tab: LeftPanelTab) = _uiState.update { it.copy(leftTab = tab) }
    fun setInspectorTab(tab: InspectorTab) = _uiState.update { it.copy(inspectorTab = tab) }
    fun setActiveTool(tool: ToolMode) = _uiState.update { it.copy(activeTool = tool) }
    fun toggleSnap() = _uiState.update { it.copy(snapEnabled = !it.snapEnabled) }
    fun setZoom(pxPerSec: Float) = _uiState.update { it.copy(zoomPxPerSec = pxPerSec.coerceIn(22f, 340f)) }
    fun setAssetFilter(filter: String) = _uiState.update { it.copy(assetFilter = filter) }
    fun clearStatusMessage() = _uiState.update { it.copy(statusMessage = null) }

    fun selectClip(clipId: String?) {
        val clip = clipId?.let { _uiState.value.project.findClip(it)?.second }
        val autoTab = when {
            clip == null -> _uiState.value.inspectorTab
            clip.mediaType == MediaType.TEXT -> InspectorTab.TEXT
            clip.mediaType == MediaType.AUDIO -> InspectorTab.AUDIO
            else -> _uiState.value.inspectorTab
        }
        _uiState.update { it.copy(selectedClipId = clipId, inspectorTab = autoTab) }
    }

    // --- Project Management ---

    fun showHome(show: Boolean) {
        if (show) previewPlayer.pause()
        viewModelScope.launch {
            _uiState.update { it.copy(showHomeScreen = show, recentProjects = repository.listProjects()) }
        }
    }

    fun openProject(projectId: String) {
        viewModelScope.launch {
            val loaded = repository.loadProject(projectId) ?: return@launch
            timelineEngine.clearHistory()
            _uiState.update {
                it.copy(
                    showHomeScreen = false,
                    project = loaded,
                    selectedClipId = loaded.tracks.flatMap { t -> t.clips }.firstOrNull()?.id,
                    canUndo = false,
                    canRedo = false,
                    statusMessage = "Opened \"${loaded.name}\""
                )
            }
            previewPlayer.updateProject(loaded)
            previewPlayer.seekTo(0L)
            preloadMediaVisuals(loaded)
        }
    }

    fun createNewProject(name: String, preset: SequencePreset) {
        val proj = Project(
            name = name.ifBlank { "Untitled Sequence" },
            sequence = preset.settings
        )
        timelineEngine.clearHistory()
        _uiState.update {
            it.copy(
                showHomeScreen = false,
                project = proj,
                selectedClipId = null,
                canUndo = false,
                canRedo = false,
                exportSettings = it.exportSettings.copy(outputName = proj.name.replace(" ", "_")),
                statusMessage = "Created \"${proj.name}\" (${preset.label})"
            )
        }
        previewPlayer.updateProject(proj)
        previewPlayer.seekTo(0L)
        scheduleAutoSave(proj)
    }

    fun createDemoProject() {
        val demo = ProjectRepository.createDemoProject("Showcase Demo ${System.currentTimeMillis() % 100}")
        timelineEngine.clearHistory()
        _uiState.update {
            it.copy(
                showHomeScreen = false,
                project = demo,
                selectedClipId = "clip_v1_sunset",
                canUndo = false,
                canRedo = false,
                statusMessage = "Loaded Premiere-style multi-track demo sequence"
            )
        }
        previewPlayer.updateProject(demo)
        previewPlayer.seekTo(0L)
        preloadMediaVisuals(demo)
        scheduleAutoSave(demo)
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repository.deleteProject(projectId)
            val list = repository.listProjects()
            _uiState.update { it.copy(recentProjects = list) }
        }
    }

    fun saveNow() {
        viewModelScope.launch {
            val proj = _uiState.value.project
            repository.saveProject(proj)
            _uiState.update {
                it.copy(
                    saveIndicator = "Saved",
                    recentProjects = repository.listProjects(),
                    statusMessage = "Project saved"
                )
            }
        }
    }

    // --- Media Import ---

    fun importMediaUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val imported = mutableListOf<MediaAsset>()
            for (uri in uris) {
                val persisted = runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }.isSuccess
                val probe = MediaProbe.probeUri(ctx, uri) ?: continue
                // HyperOS/MIUI gallery pickers often reject persistable permissions; cache small/medium files locally
                val finalAsset = if (!persisted && probe.fileSizeBytes in 1L..262_144_000L) {
                    val safeName = "${probe.id}_${probe.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")}"
                    val destDir = java.io.File(ctx.filesDir, "imported_media").apply { mkdirs() }
                    val destFile = java.io.File(destDir, safeName)
                    val copied = runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use { input ->
                            destFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        destFile.exists() && destFile.length() > 0L
                    }.getOrDefault(false)
                    if (copied) probe.copy(uri = Uri.fromFile(destFile).toString()) else probe
                } else probe
                imported.add(finalAsset)
            }
            if (imported.isEmpty()) {
                toast("No supported video/audio/image found")
                return@launch
            }
            commitProjectChange(recordHistory = true) { proj ->
                proj.copy(assets = proj.assets + imported)
            }
            imported.forEach { preloadSingleAsset(it) }
            toast("Imported ${imported.size} clip(s) into Media Bin")
        }
    }

    fun addAssetToTimeline(asset: MediaAsset, targetTrackId: String? = null, atPlayhead: Boolean = true) {
        val start = if (atPlayhead) playheadUs.value else _uiState.value.project.durationUs
        var newClipId: String? = null
        commitProjectChange(recordHistory = true) { proj ->
            val (next, id) = timelineEngine.addAssetToTimeline(proj, asset, start, targetTrackId)
            newClipId = id
            next
        }
        if (newClipId != null) {
            _uiState.update { it.copy(selectedClipId = newClipId) }
            val addedStart = _uiState.value.project.findClip(newClipId!!)?.second?.timelineStartUs ?: start
            previewPlayer.seekTo(addedStart)
            toast("Added ${asset.name} to timeline")
        }
    }

    fun addTextPreset(settings: TextOverlaySettings) {
        var newId: String? = null
        commitProjectChange(recordHistory = true) { proj ->
            val (next, id) = timelineEngine.addTextClip(proj, settings, playheadUs.value)
            newId = id
            next
        }
        if (newId != null) {
            _uiState.update { it.copy(selectedClipId = newId, inspectorTab = InspectorTab.TEXT) }
            toast("Added title overlay on top video track")
        }
    }

    // --- Undo / Redo ---

    fun undo() {
        val prev = timelineEngine.undo(_uiState.value.project) ?: return
        applyProjectState(prev, "Undo")
    }

    fun redo() {
        val next = timelineEngine.redo(_uiState.value.project) ?: return
        applyProjectState(next, "Redo")
    }

    // --- Track Operations ---

    fun addTrack(type: TrackType) {
        commitProjectChange(true) { timelineEngine.addTrack(it, type) }
        toast("Added ${if (type == TrackType.VIDEO) "Video" else "Audio"} track")
    }

    fun removeTrack(trackId: String) {
        commitProjectChange(true) { timelineEngine.removeTrack(it, trackId) }
    }

    fun toggleTrackMute(trackId: String) {
        commitProjectChange(true) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(muted = !it.muted) } }
    }

    fun toggleTrackSolo(trackId: String) {
        commitProjectChange(true) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(solo = !it.solo) } }
    }

    fun toggleTrackLock(trackId: String) {
        commitProjectChange(true) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(locked = !it.locked) } }
    }

    fun toggleTrackVisible(trackId: String) {
        commitProjectChange(true) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(visible = !it.visible) } }
    }

    fun toggleTrackVoice(trackId: String) {
        commitProjectChange(true) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(isVoiceTrack = !it.isVoiceTrack) } }
    }

    fun setTrackGain(trackId: String, gain: Float) {
        commitProjectChange(false) { p -> timelineEngine.updateTrack(p, trackId) { it.copy(gain = gain.coerceIn(0f, 2f)) } }
    }

    // --- Clip Editing Operations ---

    fun splitAtPlayhead() {
        val time = playheadUs.value
        val selected = _uiState.value.selectedClipId
        val before = _uiState.value.project
        val after = timelineEngine.splitAt(before, time, clipId = null)
        if (after != before) {
            timelineEngine.pushHistory(before)
            applyProjectState(after, "Split clip(s) at playhead")
        } else if (selected != null) {
            toast("Move playhead inside a clip to split")
        }
    }

    fun splitClipAt(clipId: String, timeUs: Long) {
        val before = _uiState.value.project
        val after = timelineEngine.splitAt(before, timeUs, clipId)
        if (after != before) {
            timelineEngine.pushHistory(before)
            applyProjectState(after, "Razor split")
        }
    }

    fun trimClipIn(clipId: String, newStartUs: Long, pushHistory: Boolean = false) {
        val state = _uiState.value
        val snapped = timelineEngine.snapTime(
            state.project, newStartUs, playheadUs.value, snapThresholdUs(), setOf(clipId), state.snapEnabled
        )
        commitProjectChange(pushHistory) { p ->
            timelineEngine.trimClipIn(p, clipId, snapped, ripple = state.activeTool == ToolMode.RIPPLE)
        }
    }

    fun trimClipOut(clipId: String, newEndUs: Long, pushHistory: Boolean = false) {
        val state = _uiState.value
        val snapped = timelineEngine.snapTime(
            state.project, newEndUs, playheadUs.value, snapThresholdUs(), setOf(clipId), state.snapEnabled
        )
        commitProjectChange(pushHistory) { p ->
            timelineEngine.trimClipOut(p, clipId, snapped, ripple = state.activeTool == ToolMode.RIPPLE)
        }
    }

    fun moveClip(clipId: String, newStartUs: Long, targetTrackId: String? = null, pushHistory: Boolean = false) {
        val state = _uiState.value
        val snapped = timelineEngine.snapTime(
            state.project, newStartUs, playheadUs.value, snapThresholdUs(), setOf(clipId), state.snapEnabled
        )
        commitProjectChange(pushHistory) { p ->
            timelineEngine.moveClip(p, clipId, snapped, targetTrackId)
        }
    }

    fun slipClip(clipId: String, deltaSourceUs: Long) {
        commitProjectChange(false) { p -> timelineEngine.slipClip(p, clipId, deltaSourceUs) }
    }

    fun snapshotHistory() {
        timelineEngine.pushHistory(_uiState.value.project)
        _uiState.update { it.copy(canUndo = timelineEngine.canUndo, canRedo = timelineEngine.canRedo) }
    }

    fun deleteSelected(ripple: Boolean = false) {
        val id = _uiState.value.selectedClipId ?: return
        commitProjectChange(true) { timelineEngine.deleteClip(it, id, ripple) }
        _uiState.update { it.copy(selectedClipId = null) }
        toast(if (ripple) "Ripple deleted clip" else "Deleted clip")
    }

    fun duplicateSelected() {
        val id = _uiState.value.selectedClipId ?: return
        var dupId: String? = null
        commitProjectChange(true) { p ->
            val (next, nId) = timelineEngine.duplicateClip(p, id)
            dupId = nId
            next
        }
        if (dupId != null) _uiState.update { it.copy(selectedClipId = dupId) }
    }

    fun unlinkSelected() {
        val id = _uiState.value.selectedClipId ?: return
        commitProjectChange(true) { timelineEngine.toggleLink(it, id) }
        toast("Unlinked audio/video")
    }

    fun copyAttributes() {
        val clip = _uiState.value.selectedClip ?: return
        val attrs = CopiedAttributes(
            sourceName = clip.name,
            transform = clip.transform,
            colorGrade = clip.colorGrade,
            effects = clip.effects,
            audio = clip.audio,
            speed = clip.speed
        )
        _uiState.update { it.copy(copiedAttributes = attrs) }
        toast("Copied attributes from \"${clip.name}\"")
    }

    fun pasteAttributes() {
        val id = _uiState.value.selectedClipId ?: return
        val attrs = _uiState.value.copiedAttributes ?: run {
            toast("Copy attributes from a clip first")
            return
        }
        commitProjectChange(true) { timelineEngine.applyAttributes(it, id, attrs) }
        toast("Pasted attributes from \"${attrs.sourceName}\"")
    }

    // --- Selected Clip Inspector Mutations ---

    fun updateSelectedClip(recordHistory: Boolean = false, transform: (TimelineClip) -> TimelineClip) {
        val id = _uiState.value.selectedClipId ?: return
        commitProjectChange(recordHistory) { p -> timelineEngine.updateClip(p, id, transform) }
    }

    fun updateSelectedSpeed(speed: SpeedSettings, recordHistory: Boolean = true) {
        val id = _uiState.value.selectedClipId ?: return
        commitProjectChange(recordHistory) { p -> timelineEngine.updateClipSpeed(p, id, speed) }
    }

    fun setSelectedSpeedRampPreset(points: List<SpeedRampPoint>) {
        val clip = _uiState.value.selectedClip ?: return
        updateSelectedSpeed(clip.speed.copy(rampPoints = points), recordHistory = true)
        toast("Applied speed ramp curve")
    }

    fun clearSpeedRamp() {
        val clip = _uiState.value.selectedClip ?: return
        updateSelectedSpeed(clip.speed.copy(rampPoints = emptyList()), recordHistory = true)
    }

    fun setInterpolationMode(mode: TimeInterpolationMode) {
        val clip = _uiState.value.selectedClip ?: return
        updateSelectedSpeed(clip.speed.copy(interpolationMode = mode), recordHistory = true)
        toast("Slow-mo interpolation: ${mode.label}")
    }

    fun applyColorLook(preset: ColorLookPreset) {
        val id = _uiState.value.selectedClipId ?: return
        commitProjectChange(true) { timelineEngine.applyColorLookPreset(it, id, preset) }
    }

    fun resetColorGrade() {
        updateSelectedClip(recordHistory = true) { it.copy(colorGrade = ColorGradeSettings()) }
    }

    fun applyTransitionToSelected(type: TransitionType, isOut: Boolean = false, durationUs: Long = 600_000L) {
        updateSelectedClip(recordHistory = true) { clip ->
            val t = if (isOut) clip.transition.copy(outType = type, outDurationUs = durationUs)
            else clip.transition.copy(inType = type, inDurationUs = durationUs)
            clip.copy(transition = t)
        }
        toast("Applied ${type.label} (${if (isOut) "Out" else "In"})")
    }

    fun setBlendMode(mode: BlendMode) {
        updateSelectedClip(recordHistory = true) { it.copy(effects = it.effects.copy(blendMode = mode)) }
    }

    /**
     * Toggles a keyframe at the current playhead fraction for any Motion or Volume property.
     */
    fun toggleKeyframe(property: String) {
        val clip = _uiState.value.selectedClip ?: return
        val frac = ((playheadUs.value - clip.timelineStartUs).toFloat() / clip.timelineDurationUs.coerceAtLeast(1L))
            .coerceIn(0f, 1f)
        updateSelectedClip(recordHistory = true) { c ->
            when (property) {
                "posX" -> c.copy(transform = c.transform.copy(
                    posXKeyframes = toggleList(c.transform.posXKeyframes, frac, c.transform.positionX)
                ))
                "posY" -> c.copy(transform = c.transform.copy(
                    posYKeyframes = toggleList(c.transform.posYKeyframes, frac, c.transform.positionY)
                ))
                "scale" -> c.copy(transform = c.transform.copy(
                    scaleKeyframes = toggleList(c.transform.scaleKeyframes, frac, c.transform.scaleX)
                ))
                "rotation" -> c.copy(transform = c.transform.copy(
                    rotationKeyframes = toggleList(c.transform.rotationKeyframes, frac, c.transform.rotationDeg)
                ))
                "opacity" -> c.copy(transform = c.transform.copy(
                    opacityKeyframes = toggleList(c.transform.opacityKeyframes, frac, c.transform.opacity)
                ))
                "volume" -> c.copy(audio = c.audio.copy(
                    volumeKeyframes = toggleList(c.audio.volumeKeyframes, frac, c.audio.volume)
                ))
                else -> c
            }
        }
    }

    private fun toggleList(list: List<com.apexcut.editor.model.Keyframe>, frac: Float, value: Float) =
        if (KeyframeEvaluator.hasNear(list, frac)) KeyframeEvaluator.removeNear(list, frac)
        else KeyframeEvaluator.upsert(list, frac, value)

    // --- Markers & Work Area ---

    fun addMarkerAtPlayhead(color: MarkerColor = MarkerColor.GREEN) {
        commitProjectChange(true) { timelineEngine.addMarker(it, playheadUs.value, color = color) }
        toast("Added marker at playhead")
    }

    fun removeMarker(markerId: String) {
        commitProjectChange(true) { timelineEngine.removeMarker(it, markerId) }
    }

    fun setWorkAreaIn() {
        commitProjectChange(true) { it.copy(workAreaInUs = playheadUs.value) }
        toast("Work Area In set")
    }

    fun setWorkAreaOut() {
        commitProjectChange(true) { it.copy(workAreaOutUs = playheadUs.value) }
        toast("Work Area Out set")
    }

    // --- Export ---

    fun openExportDialog(open: Boolean) {
        if (open) previewPlayer.pause()
        _uiState.update {
            it.copy(
                showExportDialog = open,
                exportProgress = if (open) ExportProgress.Idle else it.exportProgress,
                exportSettings = if (open) it.exportSettings.copy(
                    outputName = it.project.name.replace(Regex("[^a-zA-Z0-9._-]"), "_"),
                    frameRate = it.project.sequence.frameRate
                ) else it.exportSettings
            )
        }
    }

    fun updateExportSettings(transform: (ExportSettings) -> ExportSettings) {
        _uiState.update { it.copy(exportSettings = transform(it.exportSettings)) }
    }

    fun startExport() {
        exportJob?.cancel()
        val project = _uiState.value.project
        val settings = _uiState.value.exportSettings
        exportJob = viewModelScope.launch {
            exportEngine.export(project, settings).collect { prog ->
                _uiState.update { it.copy(exportProgress = prog) }
            }
        }
    }

    fun cancelExport() {
        exportEngine.cancel()
        exportJob?.cancel()
        _uiState.update { it.copy(exportProgress = ExportProgress.Cancelled) }
    }

    // --- Helpers ---

    private fun snapThresholdUs(): Long =
        ((14f / _uiState.value.zoomPxPerSec.coerceAtLeast(10f)) * 1_000_000f).toLong()

    private fun commitProjectChange(recordHistory: Boolean, mutator: (Project) -> Project) {
        val before = _uiState.value.project
        val after = mutator(before)
        if (after == before) return
        if (recordHistory) timelineEngine.pushHistory(before)
        applyProjectState(after)
    }

    private fun applyProjectState(project: Project, message: String? = null) {
        _uiState.update {
            it.copy(
                project = project,
                canUndo = timelineEngine.canUndo,
                canRedo = timelineEngine.canRedo,
                saveIndicator = "Saving…",
                statusMessage = message ?: it.statusMessage
            )
        }
        previewPlayer.updateProject(project)
        scheduleAutoSave(project)
    }

    private fun scheduleAutoSave(project: Project) {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(1500)
            repository.saveProject(project)
            _uiState.update { it.copy(saveIndicator = "Saved") }
        }
    }

    private fun preloadMediaVisuals(project: Project) {
        project.assets.forEach { preloadSingleAsset(it) }
    }

    private fun preloadSingleAsset(asset: MediaAsset) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            if (asset.mediaType == MediaType.VIDEO || asset.mediaType == MediaType.IMAGE) {
                val bmp = MediaProbe.extractThumbnail(ctx, asset, 0L, 96)
                if (bmp != null) {
                    _uiState.update { it.copy(thumbnails = it.thumbnails + (asset.id to bmp)) }
                }
            }
            if (asset.hasAudio || asset.mediaType == MediaType.AUDIO) {
                val peaks = MediaProbe.extractWaveformPeaks(ctx, asset, 96)
                _uiState.update { it.copy(waveforms = it.waveforms + (asset.id to peaks)) }
            }
        }
    }

    private fun toast(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    override fun onCleared() {
        exportEngine.cancel()
        previewPlayer.release()
        super.onCleared()
    }
}
