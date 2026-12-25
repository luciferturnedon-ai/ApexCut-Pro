package com.apexcut.editor

import com.apexcut.editor.engine.TimelineEngine
import com.apexcut.editor.model.MediaAsset
import com.apexcut.editor.model.MediaType
import com.apexcut.editor.model.Project
import com.apexcut.editor.model.SpeedSettings
import com.apexcut.editor.model.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEngineTest {

    private fun sampleProject(): Project {
        val asset = MediaAsset(
            id = "a1",
            name = "clip.mp4",
            uri = "file:///clip.mp4",
            mimeType = "video/mp4",
            extension = "mp4",
            mediaType = MediaType.VIDEO,
            durationUs = 10_000_000L,
            width = 1920,
            height = 1080,
            hasAudio = true
        )
        return Project(assets = listOf(asset))
    }

    @Test
    fun addAssetLinksVideoAndAudioTracks() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        val (p1, clipId) = engine.addAssetToTimeline(p0, p0.assets.first(), 0L)
        assertNotNull(clipId)
        val (vTrack, vClip) = p1.findClip(clipId!!)!!
        assertEquals(TrackType.VIDEO, vTrack.type)
        assertNotNull(vClip.linkedClipId)
        val (aTrack, aClip) = p1.findClip(vClip.linkedClipId!!)!!
        assertEquals(TrackType.AUDIO, aTrack.type)
        assertEquals(vClip.timelineDurationUs, aClip.timelineDurationUs)
    }

    @Test
    fun splitAtPreservesLinkedAudioVideoSync() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        val (p1, clipId) = engine.addAssetToTimeline(p0, p0.assets.first(), 0L)
        val p2 = engine.splitAt(p1, 4_000_000L, clipId)

        val vClips = p2.tracks.first { it.name == "V1" }.clips
        val aClips = p2.tracks.first { it.name == "A1" }.clips
        assertEquals(2, vClips.size)
        assertEquals(2, aClips.size)
        assertEquals(4_000_000L, vClips[0].timelineDurationUs)
        assertEquals(6_000_000L, vClips[1].timelineDurationUs)
        assertEquals(vClips[1].id, aClips[1].linkedClipId)
        assertEquals(aClips[1].id, vClips[1].linkedClipId)
    }

    @Test
    fun rippleDeleteShiftsDownstreamClips() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        val (p1, id1) = engine.addAssetToTimeline(p0, p0.assets.first(), 0L)
        val (p2, id2) = engine.addAssetToTimeline(p1, p1.assets.first(), 10_000_000L)
        val p3 = engine.deleteClip(p2, id1!!, ripple = true)

        val (_, shifted) = p3.findClip(id2!!)!!
        assertEquals(0L, shifted.timelineStartUs)
    }

    @Test
    fun undoRedoRestoresExactState() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        engine.pushHistory(p0)
        val (p1, _) = engine.addAssetToTimeline(p0, p0.assets.first(), 0L)
        assertTrue(engine.canUndo)

        val undone = engine.undo(p1)!!
        assertEquals(0L, undone.durationUs)
        assertTrue(engine.canRedo)

        val redone = engine.redo(undone)!!
        assertEquals(10_000_000L, redone.durationUs)
    }

    @Test
    fun updateSpeedRecomputesTimelineDurationForSlowMotion() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        val (p1, id1) = engine.addAssetToTimeline(p0, p0.assets.first(), 0L)
        val p2 = engine.updateClipSpeed(p1, id1!!, SpeedSettings(speed = 0.25f))
        val (_, clip) = p2.findClip(id1)!!
        assertEquals(40_000_000L, clip.timelineDurationUs)
    }

    @Test
    fun addAndRemoveTracksMaintainsMinimumOnePerType() {
        val engine = TimelineEngine()
        var p = sampleProject()
        val initV = p.tracks.count { it.type == TrackType.VIDEO }
        p = engine.addTrack(p, TrackType.VIDEO)
        assertEquals(initV + 1, p.tracks.count { it.type == TrackType.VIDEO })

        // Try deleting all video tracks - should preserve at least 1
        repeat(10) {
            val vTrack = p.tracks.firstOrNull { it.type == TrackType.VIDEO }
            if (vTrack != null) p = engine.removeTrack(p, vTrack.id)
        }
        assertEquals(1, p.tracks.count { it.type == TrackType.VIDEO })
    }

    @Test
    fun magneticSnapPullsToMarkerWithinThreshold() {
        val engine = TimelineEngine()
        val p = engine.addMarker(sampleProject(), 5_000_000L)
        val snapped = engine.snapTime(p, 5_080_000L, 0L, thresholdUs = 150_000L, snapEnabled = true)
        assertEquals(5_000_000L, snapped)
        // Moving far past threshold breaks free cleanly
        val free = engine.snapTime(p, 5_350_000L, 0L, thresholdUs = 150_000L, snapEnabled = true)
        assertEquals(5_350_000L, free)
    }

    @Test
    fun moveClipAcrossVideoTracksPreservesLinkedAudioOffset() {
        val engine = TimelineEngine()
        val p0 = sampleProject()
        val (p1, clipId) = engine.addAssetToTimeline(p0, p0.assets.first(), 1_000_000L)
        val v2 = p1.tracks.first { it.name == "V2" }
        val p2 = engine.moveClip(p1, clipId!!, 3_500_000L, targetTrackId = v2.id)
        val (newTrack, movedClip) = p2.findClip(clipId)!!
        assertEquals("V2", newTrack.name)
        assertEquals(3_500_000L, movedClip.timelineStartUs)
        val (_, linkedAudio) = p2.findClip(movedClip.linkedClipId!!)!!
        assertEquals(3_500_000L, linkedAudio.timelineStartUs)
    }
}
