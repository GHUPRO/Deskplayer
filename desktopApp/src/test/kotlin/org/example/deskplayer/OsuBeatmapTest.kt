package org.example.deskplayer

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OsuBeatmapTest {
    @Test
    fun parsesUnicodeAndUninheritedTiming() {
        val file = Files.createTempFile("deskplayer-test", ".osu").toFile()
        try {
            file.writeText("""
                osu file format v14
                [General]
                AudioFilename: song.mp3
                [Metadata]
                Title: Song
                TitleUnicode: 音楽
                Artist: Artist
                [Events]
                0,0,"cover, image.jpg",0,0
                [TimingPoints]
                1000,500,4,2,0,100,1,0
                1250,-100,4,2,0,100,0,0
                2000,400,4,2,0,100,1,0
            """.trimIndent())
            val map = OsuBeatmap.read(file)
            assertEquals("音楽", map.title)
            assertEquals("song.mp3", map.audioFile)
            assertEquals("cover, image.jpg", map.backgroundFile)
            assertEquals(listOf(OsuTimingPoint(1000.0, 500.0), OsuTimingPoint(2000.0, 400.0)), map.timing)
            assertEquals(0f, map.pulseAt(900.0))
            assertEquals(1f, map.pulseAt(1500.0))
            assertEquals(1f, map.pulseAt(2400.0))
            assertTrue(map.pulseAt(2500.0) < 0.5f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun menuBeatMeterAndTempoChanges() {
        val map = OsuBeatmap("title", "artist", "song.mp3", null,
            listOf(OsuTimingPoint(1000.0, 500.0, 3), OsuTimingPoint(2500.0, 400.0, 4, true)))
        assertEquals(OsuMenuBeat(1000.0, true), map.nextMenuBeat(900.0))
        assertEquals(OsuMenuBeat(1500.0, false), map.nextMenuBeat(1001.0))
        assertEquals(OsuMenuBeat(2000.0, false), map.nextMenuBeat(1501.0))
        assertEquals(OsuMenuBeat(2900.0, true), map.nextMenuBeat(2001.0))
        assertEquals(0f, map.menuFlashAt(2500.0))
        assertEquals(1f, map.menuFlashAt(2900.0))
    }

    @Test
    fun kiaiUsesInheritedPointsWithoutMovingTheBeatGrid() {
        val file = Files.createTempFile("deskplayer-kiai", ".osu").toFile()
        try {
            file.writeText("""
                [General]
                AudioFilename: test.wav
                [TimingPoints]
                0,500,4,2,0,100,1,0
                750,-100,4,2,0,100,0,1
                1200,-50,4,2,0,100,0,1
                1750,-100,4,2,0,100,0,0
                3000,400,4,2,0,100,1,9
            """.trimIndent())
            val map = OsuBeatmap.read(file)
            assertEquals(listOf(750.0, 1750.0, 3000.0), map.kiaiTransitions)
            assertEquals(1f, map.sideFlashAt(750.0))
            assertTrue(map.sideFlashAt(1000.0) > map.sideFlashAt(1200.0))
            assertTrue(map.sideFlashAt(1800.0) > 0f)
            assertEquals(0f, map.sideFlashAt(2100.0))
            assertEquals(1f, map.sideFlashAt(3000.0))
            assertEquals(0f, map.sideFlashAt(500.0))
            assertEquals(1f, map.pulseAt(1500.0))
        } finally {
            file.delete()
        }
    }

    @Test
    fun pauseRampHandlesPartialWritesAndResume() {
        val ramp = PauseRamp()
        val bytes = 44100 * 120 / 1000 * 4
        val pcm = ByteArray(bytes) { byteArrayOf(0, 64, 0, -64)[it % 4] }
        val output = ByteArray(bytes)
        assertTrue(ramp.full)
        assertEquals(bytes, ramp.render(pcm, 0, output, bytes, true))
        ramp.advance(bytes / 2, true)
        assertTrue(!ramp.silent)
        assertTrue(output.copyOfRange(bytes / 2 - 4, bytes / 2)
            .contentEquals(byteArrayOf(0, 32, 0, -32)))
        assertEquals(bytes / 2, ramp.render(pcm, 0, output, bytes, true))
        assertTrue(output.copyOfRange(bytes / 2 - 4, bytes / 2).all { it == 0.toByte() })
        ramp.advance(bytes / 2, true)
        assertTrue(ramp.silent)
        assertEquals(0, ramp.render(pcm, 0, output, bytes, true))
        ramp.render(pcm, 0, output, bytes, false)
        ramp.advance(bytes, false)
        assertTrue(ramp.full)
        assertTrue(output.takeLast(4) == pcm.takeLast(4))
    }

    @Test
    fun rotationBoostFollowsOnlyBeatsInsideKiai() {
        val map = OsuBeatmap("", "", "song.wav", null,
            listOf(OsuTimingPoint(0.0, 500.0), OsuTimingPoint(2000.0, 200.0)),
            listOf(475.0, 2050.0, 2200.0))
        assertEquals(0f, map.rotationBoostAt(490.0))
        assertEquals(1f, map.rotationBoostAt(500.0))
        assertEquals(0.5f, map.rotationBoostAt(680.0))
        assertEquals(0f, map.rotationBoostAt(860.0))
        assertEquals(1f, map.rotationBoostAt(1000.0))
        assertEquals(1f, map.rotationBoostAt(2000.0))
        assertEquals(0f, map.rotationBoostAt(2050.0))
        assertEquals(0.5f, map.rotationBoostAt(2380.0))
        assertTrue(map.rotationBoostAt(2399.0) > 0f)
        assertEquals(1f, map.rotationBoostAt(2400.0))
    }

    @Test
    fun ringKeepsItsAngleWhenBoostEnds() {
        val step = advanceRingAngle(0f, 0.02f, 0f)
        assertEquals((2 * Math.PI / 32 * 1.5 * 0.02).toFloat(), step, 1e-6f)
        val peak = advanceRingAngle(0f, 0.02f, 1f)
        assertEquals(step * 2.5f, peak, 1e-6f)
        assertEquals(peak + step, advanceRingAngle(peak, 0.02f, 0f), 1e-6f)
    }
}
