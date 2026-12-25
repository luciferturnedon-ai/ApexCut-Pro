package com.apexcut.editor

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.apexcut.editor.model.BlendMode
import com.apexcut.editor.model.PlaybackQuality
import com.apexcut.editor.model.ToolMode
import com.apexcut.editor.ui.components.ExportDialog
import com.apexcut.editor.ui.components.InspectorPanel
import com.apexcut.editor.ui.components.MediaBinPanel
import com.apexcut.editor.ui.components.ProgramMonitor
import com.apexcut.editor.ui.components.ProjectsHomeScreen
import com.apexcut.editor.ui.components.TimelinePanel
import com.apexcut.editor.ui.components.TopMenuBar
import com.apexcut.editor.ui.theme.ApexCutTheme
import com.apexcut.editor.ui.theme.PremiereColors
import com.apexcut.editor.viewmodel.EditorViewModel
import kotlinx.coroutines.delay

/**
 * ApexCut Pro — Adobe Premiere Pro–inspired Android Tablet Non-Linear Video Editor.
 * Supports hardware keyboard shortcuts (Space, J/K/L, V/A/B/C/Y/P/H/T, M, I/O, Ctrl+Z/Y)
 * for tablet + keyboard / stylus editing workflows!
 */
class MainActivity : ComponentActivity() {

    private val vm: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveTabletMode()
        setContent {
            ApexCutTheme {
                ApexCutRootScreen(vm)
            }
        }
    }

    private fun enableImmersiveTabletMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val ctrl = event?.isCtrlPressed == true
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE -> { vm.togglePlayPause(); return true }
            KeyEvent.KEYCODE_J -> { vm.shuttleReverse(); return true }
            KeyEvent.KEYCODE_K -> { vm.pause(); return true }
            KeyEvent.KEYCODE_L -> { vm.shuttleForward(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { vm.stepFrame(-1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { vm.stepFrame(1); return true }
            KeyEvent.KEYCODE_V -> { vm.setActiveTool(ToolMode.SELECT); return true }
            KeyEvent.KEYCODE_A -> { vm.setActiveTool(ToolMode.TRACK_SELECT); return true }
            KeyEvent.KEYCODE_B -> { vm.setActiveTool(ToolMode.RIPPLE); return true }
            KeyEvent.KEYCODE_C -> {
                if (ctrl) vm.copyAttributes() else vm.setActiveTool(ToolMode.RAZOR)
                return true
            }
            KeyEvent.KEYCODE_Y -> { if (ctrl) vm.redo() else vm.setActiveTool(ToolMode.SLIP); return true }
            KeyEvent.KEYCODE_Z -> { if (ctrl) { if (event.isShiftPressed) vm.redo() else vm.undo(); return true } }
            KeyEvent.KEYCODE_M -> { vm.addMarkerAtPlayhead(); return true }
            KeyEvent.KEYCODE_I -> { vm.setWorkAreaIn(); return true }
            KeyEvent.KEYCODE_O -> { vm.setWorkAreaOut(); return true }
            KeyEvent.KEYCODE_S -> { if (ctrl) vm.saveNow() else vm.splitAtPlayhead(); return true }
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> { vm.deleteSelected(ripple = event?.isShiftPressed == true); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        vm.pause()
        super.onPause()
    }
}

@Composable
private fun ApexCutRootScreen(vm: EditorViewModel) {
    val state by vm.uiState.collectAsState()
    val playheadUs by vm.playheadUs.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val vuLevel by vm.vuLevel.collectAsState()
    val shuttleRate by vm.shuttleRate.collectAsState()

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        vm.importMediaUris(uris)
    }

    LaunchedEffect(state.statusMessage) {
        if (state.statusMessage != null) {
            delay(2600)
            vm.clearStatusMessage()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(PremiereColors.BgRoot).displayCutoutPadding()) {
        if (state.showHomeScreen) {
            ProjectsHomeScreen(
                recentProjects = state.recentProjects,
                onOpenProject = vm::openProject,
                onCreateProject = vm::createNewProject,
                onCreateDemo = vm::createDemoProject,
                onDeleteProject = vm::deleteProject,
                onBackToEditor = { vm.showHome(false) }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Premiere Menu & Workspace Bar
                TopMenuBar(
                    projectName = state.project.name,
                    activeWorkspace = state.workspace,
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    saveIndicator = state.saveIndicator,
                    onHome = { vm.showHome(true) },
                    onSelectWorkspace = vm::setWorkspace,
                    onUndo = vm::undo,
                    onRedo = vm::redo,
                    onSave = vm::saveNow,
                    onExport = { vm.openExportDialog(true) }
                )

                // Upper Split Row: Media Bin | Program Monitor | Inspector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.54f)
                ) {
                    MediaBinPanel(
                        modifier = Modifier.weight(0.25f),
                        activeTab = state.leftTab,
                        assets = state.project.assets,
                        thumbnails = state.thumbnails,
                        filter = state.assetFilter,
                        onSelectTab = vm::setLeftTab,
                        onFilterChange = vm::setAssetFilter,
                        onImportClick = {
                            importLauncher.launch(arrayOf("video/*", "audio/*", "image/*"))
                        },
                        onAddAsset = { asset -> vm.addAssetToTimeline(asset) },
                        onApplyEffect = { fxName ->
                            when {
                                fxName.startsWith("Chroma") -> vm.updateSelectedClip(true) {
                                    it.copy(effects = it.effects.copy(chromaKeyEnabled = !it.effects.chromaKeyEnabled))
                                }
                                fxName.startsWith("Gaussian") -> vm.updateSelectedClip(true) {
                                    it.copy(effects = it.effects.copy(blurAmount = 0.45f))
                                }
                                fxName.startsWith("Unsharp") -> vm.updateSelectedClip(true) {
                                    it.copy(effects = it.effects.copy(sharpenAmount = 0.5f))
                                }
                                fxName.startsWith("Cyber") -> vm.updateSelectedClip(true) {
                                    it.copy(effects = it.effects.copy(glitchAmount = 0.4f))
                                }
                                fxName.startsWith("Film") -> vm.updateSelectedClip(true) {
                                    it.copy(effects = it.effects.copy(filmGrain = 0.35f))
                                }
                                fxName.contains("Screen") -> vm.setBlendMode(BlendMode.SCREEN)
                                fxName.contains("Multiply") -> vm.setBlendMode(BlendMode.MULTIPLY)
                                fxName.contains("Overlay") -> vm.setBlendMode(BlendMode.OVERLAY)
                            }
                            vm.setInspectorTab(com.apexcut.editor.model.InspectorTab.FX)
                        },
                        onApplyTransition = { type, isOut ->
                            vm.applyTransitionToSelected(type, isOut)
                        },
                        onAddTextPreset = vm::addTextPreset,
                        onApplyAudioPreset = { preset ->
                            when {
                                preset.startsWith("Dialogue") -> vm.updateSelectedClip(true) {
                                    it.copy(audio = it.audio.copy(eqLowDb = -3f, eqMidDb = 3.5f, eqHighDb = 2f))
                                }
                                preset.startsWith("Bass") -> vm.updateSelectedClip(true) {
                                    it.copy(audio = it.audio.copy(eqLowDb = 5.5f, eqMidDb = -1f, eqHighDb = 1.5f))
                                }
                                preset.startsWith("Auto-Duck") -> vm.updateSelectedClip(true) {
                                    it.copy(audio = it.audio.copy(duckingEnabled = true, duckingAmountDb = -12f))
                                }
                                preset.startsWith("Soft Fade") -> vm.updateSelectedClip(true) {
                                    it.copy(audio = it.audio.copy(fadeInUs = 800_000L, fadeOutUs = 800_000L))
                                }
                                preset.startsWith("Broadcast") -> vm.updateSelectedClip(true) {
                                    it.copy(audio = it.audio.copy(eqHighDb = 4f, eqMidDb = 1.5f))
                                }
                            }
                            vm.setInspectorTab(com.apexcut.editor.model.InspectorTab.AUDIO)
                        }
                    )

                    ProgramMonitor(
                        modifier = Modifier.weight(0.47f),
                        sequence = state.project.sequence,
                        playheadUs = playheadUs,
                        totalDurationUs = state.project.durationUs,
                        isPlaying = isPlaying,
                        shuttleRate = shuttleRate,
                        quality = state.playbackQuality,
                        loopEnabled = state.loopEnabled,
                        safeMarginsVisible = state.safeMarginsVisible,
                        onSurfaceReady = vm::attachPreviewSurface,
                        onTogglePlay = vm::togglePlayPause,
                        onStepFrame = vm::stepFrame,
                        onShuttleReverse = vm::shuttleReverse,
                        onShuttleForward = vm::shuttleForward,
                        onJumpStart = { vm.seekTo(0L) },
                        onJumpEnd = { vm.seekTo(state.project.durationUs) },
                        onToggleLoop = vm::toggleLoop,
                        onToggleSafeMargins = vm::toggleSafeMargins,
                        onCycleQuality = {
                            val entries = PlaybackQuality.entries
                            val next = entries[(entries.indexOf(state.playbackQuality) + 1) % entries.size]
                            vm.setPlaybackQuality(next)
                        },
                        onAddMarker = { vm.addMarkerAtPlayhead() },
                        onMarkIn = vm::setWorkAreaIn,
                        onMarkOut = vm::setWorkAreaOut
                    )

                    InspectorPanel(
                        modifier = Modifier.weight(0.28f),
                        clip = state.selectedClip,
                        playheadUs = playheadUs,
                        activeTab = state.inspectorTab,
                        vuLevel = vuLevel,
                        onSelectTab = vm::setInspectorTab,
                        onUpdateClip = { fn -> vm.updateSelectedClip(false, fn) },
                        onUpdateSpeed = vm::updateSelectedSpeed,
                        onApplySpeedRampPreset = vm::setSelectedSpeedRampPreset,
                        onClearSpeedRamp = vm::clearSpeedRamp,
                        onSetInterpolation = vm::setInterpolationMode,
                        onApplyColorLook = vm::applyColorLook,
                        onResetColor = vm::resetColorGrade,
                        onApplyTransition = vm::applyTransitionToSelected,
                        onToggleKeyframe = vm::toggleKeyframe
                    )
                }

                // Bottom Multi-Track Stacked Timeline
                TimelinePanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.46f),
                    project = state.project,
                    selectedClipId = state.selectedClipId,
                    playheadUs = playheadUs,
                    activeTool = state.activeTool,
                    snapEnabled = state.snapEnabled,
                    zoomPxPerSec = state.zoomPxPerSec,
                    canPasteAttrs = state.copiedAttributes != null,
                    thumbnails = state.thumbnails,
                    waveforms = state.waveforms,
                    onSelectTool = vm::setActiveTool,
                    onSelectClip = vm::selectClip,
                    onSeek = vm::seekTo,
                    onSplitAtPlayhead = vm::splitAtPlayhead,
                    onSplitClipAt = vm::splitClipAt,
                    onDelete = vm::deleteSelected,
                    onDuplicate = vm::duplicateSelected,
                    onUnlink = vm::unlinkSelected,
                    onCopyAttrs = vm::copyAttributes,
                    onPasteAttrs = vm::pasteAttributes,
                    onToggleSnap = vm::toggleSnap,
                    onAddTrack = vm::addTrack,
                    onRemoveTrack = vm::removeTrack,
                    onZoomChange = vm::setZoom,
                    onToggleTrackMute = vm::toggleTrackMute,
                    onToggleTrackSolo = vm::toggleTrackSolo,
                    onToggleTrackLock = vm::toggleTrackLock,
                    onToggleTrackVisible = vm::toggleTrackVisible,
                    onToggleTrackVoice = vm::toggleTrackVoice,
                    onMoveClip = { id, start, tr -> vm.moveClip(id, start, tr, false) },
                    onTrimIn = { id, s -> vm.trimClipIn(id, s, false) },
                    onTrimOut = { id, e -> vm.trimClipOut(id, e, false) },
                    onSlipClip = vm::slipClip,
                    onSnapshotHistory = vm::snapshotHistory
                )
            }
        }

        // Floating toast indicator
        AnimatedVisibility(
            visible = state.statusMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 52.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xEE111827))
                    .border(1.dp, PremiereColors.AccentBlue, RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(state.statusMessage ?: "", color = Color.White, fontSize = 11.5.sp)
            }
        }

        if (state.showExportDialog) {
            ExportDialog(
                project = state.project,
                settings = state.exportSettings,
                supportedFormats = state.supportedFormats,
                progress = state.exportProgress,
                onUpdateSettings = vm::updateExportSettings,
                onStartExport = vm::startExport,
                onCancelExport = vm::cancelExport,
                onDismiss = { vm.openExportDialog(false) }
            )
        }
    }
}
