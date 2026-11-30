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
}
