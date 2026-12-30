package org.example.deskplayer

import com.sun.jna.Memory
import kotlin.random.Random

// Keep the original WAV resources intact. BASS decodes a private copy per voice.
internal object OsuLogoSamples {
    val shoot by lazy { load("fountain-shoot.wav") }
    val loop by lazy { load("fountain-loop.wav") }
    val heartbeat by lazy { load("osu-logo-heartbeat.wav") }
    val downbeat by lazy { load("osu-logo-downbeat.wav") }

    private fun load(name: String): Memory? {
        val bytes = javaClass.getResourceAsStream("/beat-samples/$name")?.use { it.readBytes() }
        if (bytes == null || bytes.isEmpty()) {
            System.err.println("DeskPlayer: missing beat sample $name")
            return null
        }
        return Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
    }
}

internal class OsuLogoSampleMixer(private val map: OsuBeatmap) {
    private var cursor = 0.0
    fun reset(positionMs: Double) { cursor = positionMs }

    fun schedule(positionMs: Double, durationMs: Double, enabled: Boolean,
                 enqueue: (Double, Memory, Float) -> Unit) {
        // Stay ahead of the 100 ms output buffer, without queuing a whole song.
        val limit = minOf(positionMs + 180.0, durationMs)
        if (!enabled) {
            cursor = maxOf(cursor, positionMs)
            return
        }
        while (cursor < limit) {
            val beat = map.nextMenuBeat(cursor) ?: return
            if (beat.timeMs >= limit) return
            cursor = beat.timeMs + 0.001
            if (beat.timeMs < positionMs - 10.0) continue
            val sample = if (beat.downbeat) OsuLogoSamples.downbeat else OsuLogoSamples.heartbeat
            if (sample != null) enqueue(beat.timeMs, sample,
                if (beat.downbeat) 1f else Random.nextDouble(0.95, 1.05).toFloat())
        }
    }
}
