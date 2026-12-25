package com.apexcut.editor.engine

import com.apexcut.editor.model.ColorLookPreset
import com.apexcut.editor.model.MarkerColor
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TimelineMarker
import com.apexcut.editor.model.TimelineTrack
import com.apexcut.editor.model.TrackType
import com.apexcut.editor.model.newId
import kotlin.math.abs

/**
 * Copied clip attributes for Premiere-style "Paste Attributes".
 */
data class CopiedAttributes(
    val sourceName: String,
    val transform: com.apexcut.editor.model.TransformSettings,
    val colorGrade: com.apexcut.editor.model.ColorGradeSettings,
    val effects: com.apexcut.editor.model.VideoEffectsSettings,
    val audio: com.apexcut.editor.model.AudioSettings,
    val speed: SpeedSettings
)

/**
 * Pure, immutable NLE Timeline editing operations with Undo/Redo history.
 * Every operation enforces non-negative timestamps, track lock safety,
 * linked A/V sync, and overlap resolution.
 */
class TimelineEngine(private val maxHistory: Int = 60) {

    private val undoStack = ArrayDeque<Project>()
    private val redoStack = ArrayDeque<Project>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun pushHistory(previous: Project) {
        undoStack.addLast(previous)
        if (undoStack.size > maxHistory) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: Project): Project? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        return undoStack.removeLast()
    }

    fun redo(current: Project): Project? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        return redoStack.removeLast()
    }

    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    // --- Track management ---

    fun addTrack(project: Project, type: TrackType): Project {
        val existingOfType = project.tracks.filter { it.type == type }
        val nextOrder = (existingOfType.maxOfOrNull { it.orderIndex } ?: -1) + 1
        val prefix = if (type == TrackType.VIDEO) "V" else "A"
        val newTrack = TimelineTrack(
            name = "$prefix${nextOrder + 1}",
            type = type,
            orderIndex = nextOrder,
            heightDp = if (type == TrackType.VIDEO) 60f else 54f
        )
        val newTracks = if (type == TrackType.VIDEO) {
            // Video tracks ordered highest (top) to lowest (V1) above audio tracks
            listOf(newTrack) + project.tracks
        } else {
            project.tracks + newTrack
        }
        return project.copy(tracks = newTracks, updatedAtMs = System.currentTimeMillis())
    }

    fun removeTrack(project: Project, trackId: String): Project {
        val target = project.tracks.firstOrNull { it.id == trackId } ?: return project
        val sameTypeCount = project.tracks.count { it.type == target.type }
        if (sameTypeCount <= 1) return project // Keep at least 1 video & 1 audio track
        return project.copy(
            tracks = project.tracks.filterNot { it.id == trackId },
            updatedAtMs = System.currentTimeMillis()
        )
    }

    fun updateTrack(project: Project, trackId: String, transform: (TimelineTrack) -> TimelineTrack): Project =
        project.copy(
            tracks = project.tracks.map { if (it.id == trackId) transform(it) else it },
            updatedAtMs = System.currentTimeMillis()
        )

    // --- Clip insertion ---

    fun addAssetToTimeline(
        project: Project,
        asset: MediaAsset,
        startUs: Long,
        preferredTrackId: String? = null,
        linkAudioIfVideo: Boolean = true
    ): Pair<Project, String?> {
        val clampedStart = startUs.coerceAtLeast(0L)
        val targetType = if (asset.mediaType == MediaType.AUDIO) TrackType.AUDIO else TrackType.VIDEO

        val targetTrack = project.tracks.firstOrNull {
            it.id == preferredTrackId && it.type == targetType && !it.locked
        } ?: project.tracks
            .filter { it.type == targetType && !it.locked }
            .minByOrNull { it.orderIndex } // Default to V1 or A1
            ?: return project to null

        val duration = asset.durationUs.coerceAtLeast(1_000_000L)
        val placedStart = resolveNonOverlappingStart(targetTrack, clampedStart, duration)

        val mainClipId = newId()
        val linkedAudioId = if (targetType == TrackType.VIDEO && asset.hasAudio && linkAudioIfVideo) newId() else null

        val mainClip = TimelineClip(
            id = mainClipId,
            assetId = asset.id,
            name = asset.name,
            mediaType = asset.mediaType,
            timelineStartUs = placedStart,
            sourceInUs = 0L,
            sourceOutUs = duration,
            timelineDurationUs = duration,
            colorTagHex = when (asset.mediaType) {
                MediaType.VIDEO -> 0xFF2563EB
                MediaType.AUDIO -> 0xFF059669
                MediaType.IMAGE -> 0xFF7C3AED
                MediaType.TEXT -> 0xFFD97706
                MediaType.COLOR_MATTE -> 0xFFEC4899
                MediaType.DEMO_PATTERN -> 0xFF0EA5E9
            },
            linkedClipId = linkedAudioId
        )

        var updatedTracks = project.tracks.map { t ->
            if (t.id == targetTrack.id) t.copy(clips = (t.clips + mainClip).sortedBy { it.timelineStartUs }) else t
        }

        if (linkedAudioId != null) {
            val audioTrack = project.tracks
                .filter { it.type == TrackType.AUDIO && !it.locked }
                .minByOrNull { it.orderIndex }
            if (audioTrack != null) {
                val audioClip = TimelineClip(
                    id = linkedAudioId,
                    assetId = asset.id,
                    name = "${asset.name} [Audio]",
                    mediaType = MediaType.AUDIO,
                    timelineStartUs = placedStart,
                    sourceInUs = 0L,
                    sourceOutUs = duration,
                    timelineDurationUs = duration,
                    colorTagHex = 0xFF10B981,
                    linkedClipId = mainClipId
                )
                updatedTracks = updatedTracks.map { t ->
                    if (t.id == audioTrack.id) t.copy(clips = (t.clips + audioClip).sortedBy { it.timelineStartUs }) else t
                }
            }
        }

        return project.copy(
            tracks = updatedTracks,
            updatedAtMs = System.currentTimeMillis()
        ) to mainClipId
    }

    fun addTextClip(
        project: Project,
        textSettings: TextOverlaySettings,
        startUs: Long,
        durationUs: Long = 4_000_000L
    ): Pair<Project, String?> {
        // Prefer highest unlocked video track for titles
        val targetTrack = project.tracks
            .filter { it.type == TrackType.VIDEO && !it.locked }
            .maxByOrNull { it.orderIndex }
            ?: return project to null

        val assetId = "builtin_text_${newId()}"
        val clipId = newId()
        val placedStart = resolveNonOverlappingStart(targetTrack, startUs.coerceAtLeast(0L), durationUs)
        val clip = TimelineClip(
            id = clipId,
            assetId = assetId,
            name = textSettings.text.take(24).ifBlank { "Title" },
            mediaType = MediaType.TEXT,
            timelineStartUs = placedStart,
            sourceInUs = 0L,
            sourceOutUs = durationUs,
            timelineDurationUs = durationUs,
            colorTagHex = 0xFFD97706,
            textOverlay = textSettings
        )
        return project.copy(
            tracks = project.tracks.map {
                if (it.id == targetTrack.id) it.copy(clips = (it.clips + clip).sortedBy { c -> c.timelineStartUs }) else it
            },
            updatedAtMs = System.currentTimeMillis()
        ) to clipId
    }

    // --- Split / Razor ---

    /**
     * Splits a clip (or all unlocked clips intersecting [timeUs] if [clipId] is null).
     * Linked A/V clips are automatically split in sync and keep their new linked pairs.
     */
    fun splitAt(project: Project, timeUs: Long, clipId: String? = null): Project {
        val minPartUs = 100_000L // 0.1s minimum split piece
        val idsToSplit = mutableSetOf<String>()

        if (clipId != null) {
            val found = project.findClip(clipId) ?: return project
            if (found.first.locked) return project
            idsToSplit.add(found.second.id)
            found.second.linkedClipId?.let { linkedId ->
                project.findClip(linkedId)?.takeIf { !it.first.locked }?.let { idsToSplit.add(linkedId) }
            }
        } else {
            for (t in project.tracks) {
                if (t.locked) continue
                t.clips.filter { timeUs > it.timelineStartUs + minPartUs && timeUs < it.timelineEndUs - minPartUs }
                    .forEach { idsToSplit.add(it.id) }
            }
        }

        if (idsToSplit.isEmpty()) return project

        // Pre-map new right-half IDs so linked pairs remain linked after splitting
        val rightIdMap = idsToSplit.associateWith { newId() }
        val newTracks = project.tracks.map { track ->
            if (track.locked) return@map track
            val updated = mutableListOf<TimelineClip>()
            for (clip in track.clips) {
                val canSplit = clip.id in idsToSplit &&
                    timeUs > clip.timelineStartUs + minPartUs &&
                    timeUs < clip.timelineEndUs - minPartUs
                if (!canSplit) {
                    updated.add(clip)
                    continue
                }

                val leftDur = timeUs - clip.timelineStartUs
                val rightDur = clip.timelineDurationUs - leftDur
                val splitSourceUs = SlowMotionEngine.mapTimelineToSourceUs(clip, leftDur)

                val leftSourceIn: Long
                val leftSourceOut: Long
                val rightSourceIn: Long
                val rightSourceOut: Long
                if (clip.speed.reverse) {
                    leftSourceIn = splitSourceUs
                    leftSourceOut = clip.sourceOutUs
                    rightSourceIn = clip.sourceInUs
                    rightSourceOut = splitSourceUs
                } else {
                    leftSourceIn = clip.sourceInUs
                    leftSourceOut = splitSourceUs
                    rightSourceIn = splitSourceUs
                    rightSourceOut = clip.sourceOutUs
                }

                val rightLinked = clip.linkedClipId?.let { rightIdMap[it] ?: it }

                val leftClip = clip.copy(
                    sourceInUs = leftSourceIn,
                    sourceOutUs = leftSourceOut.coerceAtLeast(leftSourceIn + 1_000L),
                    timelineDurationUs = leftDur
                )
                val rightClip = clip.copy(
                    id = rightIdMap.getValue(clip.id),
                    timelineStartUs = timeUs,
                    sourceInUs = rightSourceIn,
                    sourceOutUs = rightSourceOut.coerceAtLeast(rightSourceIn + 1_000L),
                    timelineDurationUs = rightDur,
                    linkedClipId = rightLinked
                )
                updated.add(leftClip)
                updated.add(rightClip)
            }
            track.copy(clips = updated.sortedBy { it.timelineStartUs })
        }

        return project.copy(tracks = newTracks, updatedAtMs = System.currentTimeMillis())
    }

    // --- Trim (Normal & Ripple) ---

    fun trimClipIn(project: Project, clipId: String, newTimelineStartUs: Long, ripple: Boolean = false): Project {
        val (track, clip) = project.findClip(clipId) ?: return project
        if (track.locked) return project
        val asset = project.findAsset(clip.assetId)
        val maxSourceDur = asset?.durationUs ?: Long.MAX_VALUE / 4
        val minDurUs = 100_000L

        val desiredStart = newTimelineStartUs.coerceIn(0L, clip.timelineEndUs - minDurUs)
        val deltaTimeline = desiredStart - clip.timelineStartUs
        val avgSpeed = SlowMotionEngine.averageSpeed(clip.speed)
        val deltaSource = (deltaTimeline * avgSpeed).toLong()

        val minSourceSpan = (minDurUs * avgSpeed).toLong().coerceAtLeast(1_000L)
        val maxAllowedSourceIn = (clip.sourceOutUs - minSourceSpan).coerceIn(0L, maxSourceDur)
        val clampedSourceIn = (clip.sourceInUs + deltaSource).coerceIn(0L, maxAllowedSourceIn)
        val actualSourceDelta = clampedSourceIn - clip.sourceInUs
        val actualTimelineDelta = (actualSourceDelta / avgSpeed).toLong()
        val finalStart = (clip.timelineStartUs + actualTimelineDelta).coerceAtLeast(0L)
        val finalDur = (clip.timelineDurationUs - actualTimelineDelta).coerceAtLeast(minDurUs)

        val updatedClip = clip.copy(
            timelineStartUs = if (ripple) clip.timelineStartUs else finalStart,
            sourceInUs = clampedSourceIn,
            timelineDurationUs = finalDur
        )

        val linkedIds = setOfNotNull(clip.linkedClipId)
        val newTracks = project.tracks.map { t ->
            if (t.locked) return@map t
            val newClips = t.clips.map { c ->
                when {
                    c.id == clip.id -> updatedClip
                    c.id in linkedIds -> c.copy(
                        timelineStartUs = updatedClip.timelineStartUs,
                        sourceInUs = updatedClip.sourceInUs.coerceIn(0L, c.sourceOutUs - 1_000L),
                        timelineDurationUs = updatedClip.timelineDurationUs
                    )
                    ripple && t.syncLock && c.timelineStartUs >= clip.timelineEndUs ->
                        c.copy(timelineStartUs = (c.timelineStartUs - actualTimelineDelta).coerceAtLeast(0L))
                    else -> c
                }
            }
            t.copy(clips = newClips.sortedBy { it.timelineStartUs })
        }
        return project.copy(tracks = newTracks, updatedAtMs = System.currentTimeMillis())
    }

    fun trimClipOut(project: Project, clipId: String, newTimelineEndUs: Long, ripple: Boolean = false): Project {
        val (track, clip) = project.findClip(clipId) ?: return project
        if (track.locked) return project
        val asset = project.findAsset(clip.assetId)
        val maxSourceDur = when (clip.mediaType) {
            MediaType.IMAGE, MediaType.TEXT, MediaType.COLOR_MATTE -> 3600_000_000L // Unlimited still/title stretch
            else -> asset?.durationUs ?: (clip.sourceOutUs + 60_000_000L)
        }
        val minDurUs = 100_000L
        val desiredEnd = newTimelineEndUs.coerceAtLeast(clip.timelineStartUs + minDurUs)
        val oldEnd = clip.timelineEndUs
        val deltaTimeline = desiredEnd - oldEnd
        val avgSpeed = SlowMotionEngine.averageSpeed(clip.speed)
        val deltaSource = (deltaTimeline * avgSpeed).toLong()

        val clampedSourceOut = (clip.sourceOutUs + deltaSource).coerceIn(
            clip.sourceInUs + (minDurUs * avgSpeed).toLong().coerceAtLeast(1_000L),
            maxSourceDur
        )
        val finalSourceDur = clampedSourceOut - clip.sourceInUs
        val finalTimelineDur = (finalSourceDur / avgSpeed).toLong().coerceAtLeast(minDurUs)
        val actualDelta = finalTimelineDur - clip.timelineDurationUs

        val linkedIds = setOfNotNull(clip.linkedClipId)
        val newTracks = project.tracks.map { t ->
            if (t.locked) return@map t
            val newClips = t.clips.map { c ->
                when {
                    c.id == clip.id -> c.copy(sourceOutUs = clampedSourceOut, timelineDurationUs = finalTimelineDur)
                    c.id in linkedIds -> c.copy(
                        sourceOutUs = clampedSourceOut.coerceAtLeast(c.sourceInUs + 1_000L),
                        timelineDurationUs = finalTimelineDur
                    )
                    ripple && t.syncLock && c.timelineStartUs >= oldEnd ->
                        c.copy(timelineStartUs = (c.timelineStartUs + actualDelta).coerceAtLeast(0L))
                    else -> c
                }
            }
            t.copy(clips = newClips.sortedBy { it.timelineStartUs })
        }
        return project.copy(tracks = newTracks, updatedAtMs = System.currentTimeMillis())
    }

    /**
     * Slip tool: shifts source In/Out inside the clip without moving timeline position or duration.
     */
    fun slipClip(project: Project, clipId: String, deltaSourceUs: Long): Project {
        val (track, clip) = project.findClip(clipId) ?: return project
        if (track.locked) return project
        val asset = project.findAsset(clip.assetId) ?: return project
        if (asset.mediaType == MediaType.IMAGE || asset.mediaType == MediaType.TEXT) return project

        val srcSpan = clip.sourceDurationUs
        val newIn = (clip.sourceInUs + deltaSourceUs).coerceIn(0L, (asset.durationUs - srcSpan).coerceAtLeast(0L))
        val newOut = newIn + srcSpan
        return updateClip(project, clipId) {
            it.copy(sourceInUs = newIn, sourceOutUs = newOut)
        }
    }

    // --- Move & Snap ---

    fun snapTime(
        project: Project,
        candidateUs: Long,
        playheadUs: Long,
        thresholdUs: Long,
        excludeClipIds: Set<String> = emptySet(),
        snapEnabled: Boolean = true
    ): Long {
        if (!snapEnabled) return candidateUs.coerceAtLeast(0L)
        val targets = mutableListOf(0L, playheadUs)
        project.markers.forEach { targets.add(it.timeUs) }
        project.workAreaInUs?.let { targets.add(it) }
        project.workAreaOutUs?.let { targets.add(it) }
        for (t in project.tracks) {
            for (c in t.clips) {
                if (c.id !in excludeClipIds) {
                    targets.add(c.timelineStartUs)
                    targets.add(c.timelineEndUs)
                }
            }
        }
        var best = candidateUs
        var bestDist = thresholdUs + 1L
        for (target in targets) {
            val d = abs(target - candidateUs)
            if (d < bestDist) {
                bestDist = d
                best = target
            }
        }
        return best.coerceAtLeast(0L)
    }

    fun moveClip(
        project: Project,
        clipId: String,
        newStartUs: Long,
        targetTrackId: String? = null
    ): Project {
        val (srcTrack, clip) = project.findClip(clipId) ?: return project
        if (srcTrack.locked) return project
        val dstTrack = project.tracks.firstOrNull {
            it.id == targetTrackId && it.type == srcTrack.type && !it.locked
        } ?: srcTrack

        val clampedStart = newStartUs.coerceAtLeast(0L)
        val delta = clampedStart - clip.timelineStartUs
        val linkedId = clip.linkedClipId

        val updatedTracks = project.tracks.map { t ->
            when {
                t.id == srcTrack.id && t.id == dstTrack.id -> {
                    t.copy(clips = t.clips.map {
                        if (it.id == clip.id) it.copy(timelineStartUs = clampedStart) else it
                    }.sortedBy { it.timelineStartUs })
                }
                t.id == srcTrack.id -> t.copy(clips = t.clips.filterNot { it.id == clip.id })
                t.id == dstTrack.id -> t.copy(
                    clips = (t.clips + clip.copy(timelineStartUs = clampedStart)).sortedBy { it.timelineStartUs }
                )
                linkedId != null && !t.locked && t.clips.any { it.id == linkedId } -> {
                    t.copy(clips = t.clips.map {
                        if (it.id == linkedId) it.copy(timelineStartUs = (it.timelineStartUs + delta).coerceAtLeast(0L))
                        else it
                    }.sortedBy { it.timelineStartUs })
                }
                else -> t
            }
        }
        return project.copy(tracks = updatedTracks, updatedAtMs = System.currentTimeMillis())
    }

    // --- Delete & Ripple Delete & Duplicate & Link ---

    fun deleteClip(project: Project, clipId: String, ripple: Boolean = false): Project {
        val (track, clip) = project.findClip(clipId) ?: return project
        if (track.locked) return project
        val idsToRemove = mutableSetOf(clip.id)
        clip.linkedClipId?.let { lid ->
            project.findClip(lid)?.takeIf { !it.first.locked }?.let { idsToRemove.add(lid) }
        }
        val gapStart = clip.timelineStartUs
        val gapDur = clip.timelineDurationUs

        val newTracks = project.tracks.map { t ->
            if (t.locked) return@map t
            val kept = t.clips.filterNot { it.id in idsToRemove }
            val shifted = if (ripple && t.syncLock) {
                kept.map { c ->
                    if (c.timelineStartUs >= gapStart + gapDur) {
                        c.copy(timelineStartUs = (c.timelineStartUs - gapDur).coerceAtLeast(0L))
                    } else c
                }
            } else kept
            t.copy(clips = shifted.sortedBy { it.timelineStartUs })
        }
        return project.copy(tracks = newTracks, updatedAtMs = System.currentTimeMillis())
    }

    fun duplicateClip(project: Project, clipId: String): Pair<Project, String?> {
        val (track, clip) = project.findClip(clipId) ?: return project to null
        if (track.locked) return project to null
        val newClipId = newId()
        val copyStart = resolveNonOverlappingStart(track, clip.timelineEndUs, clip.timelineDurationUs)
        val duplicated = clip.copy(id = newClipId, timelineStartUs = copyStart, linkedClipId = null)
        return project.copy(
            tracks = project.tracks.map {
                if (it.id == track.id) it.copy(clips = (it.clips + duplicated).sortedBy { c -> c.timelineStartUs }) else it
            },
            updatedAtMs = System.currentTimeMillis()
        ) to newClipId
    }

    fun toggleLink(project: Project, clipId: String): Project {
        val (_, clip) = project.findClip(clipId) ?: return project
        val lid = clip.linkedClipId ?: return project
        return project.copy(
            tracks = project.tracks.map { t ->
                t.copy(clips = t.clips.map { c ->
                    if (c.id == clip.id || c.id == lid) c.copy(linkedClipId = null) else c
                })
            },
            updatedAtMs = System.currentTimeMillis()
        )
    }

    // --- Clip property updates ---

    fun updateClip(
        project: Project,
        clipId: String,
        transform: (TimelineClip) -> TimelineClip
    ): Project = project.copy(
        tracks = project.tracks.map { t ->
            t.copy(clips = t.clips.map { c -> if (c.id == clipId) transform(c) else c })
        },
        updatedAtMs = System.currentTimeMillis()
    )

    fun updateClipSpeed(project: Project, clipId: String, newSpeed: SpeedSettings): Project {
        val (_, clip) = project.findClip(clipId) ?: return project
        val newDurationUs = SlowMotionEngine.computeTimelineDurationUs(clip.sourceDurationUs, newSpeed)
        val linkedId = clip.linkedClipId
        return project.copy(
            tracks = project.tracks.map { t ->
                t.copy(clips = t.clips.map { c ->
                    when {
                        c.id == clipId || c.id == linkedId -> c.copy(
                            speed = newSpeed,
                            timelineDurationUs = newDurationUs
                        )
                        else -> c
                    }
                })
            },
            updatedAtMs = System.currentTimeMillis()
        )
    }

    fun applyAttributes(project: Project, clipId: String, attrs: CopiedAttributes): Project =
        updateClip(project, clipId) { clip ->
            val newDur = SlowMotionEngine.computeTimelineDurationUs(clip.sourceDurationUs, attrs.speed)
            clip.copy(
                transform = attrs.transform,
                colorGrade = attrs.colorGrade,
                effects = attrs.effects,
                audio = attrs.audio,
                speed = attrs.speed,
                timelineDurationUs = newDur
            )
        }

    fun applyColorLookPreset(
        project: Project,
        clipId: String,
        preset: ColorLookPreset
    ): Project = updateClip(project, clipId) { clip ->
        val grade = when (preset) {
            ColorLookPreset.NONE -> clip.colorGrade.copy(
                preset = preset, exposure = 0f, contrast = 0f, highlights = 0f,
                shadows = 0f, whites = 0f, blacks = 0f, saturation = 1f,
                temperature = 0f, tint = 0f, vignette = 0f
            )
            ColorLookPreset.CINEMATIC_TEAL_ORANGE -> clip.colorGrade.copy(
                preset = preset, contrast = 0.28f, highlights = -0.2f, shadows = -0.15f,
                saturation = 1.18f, temperature = 0.22f, tint = -0.06f, vignette = 0.25f
            )
            ColorLookPreset.MOODY_FILM -> clip.colorGrade.copy(
                preset = preset, exposure = -0.22f, contrast = 0.35f, blacks = 0.12f,
                saturation = 0.72f, temperature = -0.15f, vignette = 0.42f
            )
            ColorLookPreset.VIVID_POP -> clip.colorGrade.copy(
                preset = preset, exposure = 0.1f, contrast = 0.22f,
                saturation = 1.55f, vibrance = 0.35f, sharpen = 0.28f
            )
            ColorLookPreset.WARM_SUNSET -> clip.colorGrade.copy(
                preset = preset, exposure = 0.12f, highlights = -0.1f,
                saturation = 1.25f, temperature = 0.52f, tint = 0.12f, vignette = 0.18f
            )
            ColorLookPreset.COLD_THRILLER -> clip.colorGrade.copy(
                preset = preset, exposure = -0.15f, contrast = 0.32f,
                saturation = 0.65f, temperature = -0.48f, tint = -0.1f, vignette = 0.38f
            )
            ColorLookPreset.BLACK_AND_WHITE -> clip.colorGrade.copy(
                preset = preset, contrast = 0.45f, highlights = 0.15f, shadows = -0.2f,
                saturation = 0f, vignette = 0.3f
            )
            ColorLookPreset.VINTAGE_FADED -> clip.colorGrade.copy(
                preset = preset, contrast = -0.18f, blacks = 0.28f,
                saturation = 0.78f, temperature = 0.25f, vignette = 0.35f
            )
        }
        clip.copy(colorGrade = grade)
    }

    // --- Markers & Work Area ---

    fun addMarker(
        project: Project,
        timeUs: Long,
        label: String = "Marker ${project.markers.size + 1}",
        color: MarkerColor = MarkerColor.GREEN
    ): Project = project.copy(
        markers = (project.markers + TimelineMarker(timeUs = timeUs.coerceAtLeast(0L), label = label, color = color))
            .sortedBy { it.timeUs },
        updatedAtMs = System.currentTimeMillis()
    )

    fun removeMarker(project: Project, markerId: String): Project =
        project.copy(
            markers = project.markers.filterNot { it.id == markerId },
            updatedAtMs = System.currentTimeMillis()
        )

    private fun resolveNonOverlappingStart(track: TimelineTrack, desiredStart: Long, duration: Long): Long {
        var candidate = desiredStart
        val sorted = track.clips.sortedBy { it.timelineStartUs }
        for (c in sorted) {
            if (candidate + duration <= c.timelineStartUs) break
            if (candidate < c.timelineEndUs && candidate + duration > c.timelineStartUs) {
                candidate = c.timelineEndUs
            }
        }
        return candidate
    }
}
