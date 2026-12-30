package org.example.deskplayer

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

// Fractions of the full canvas. Origins are mirrored at the bottom corners.
internal const val FOUNTAIN_HEIGHT = 0.77f       // maximum rise / height
internal const val FOUNTAIN_WIDTH = 0.32f        // maximum inward travel / width at apex
internal const val FOUNTAIN_INSET = 0.105f       // nozzle centre from each edge / width
internal const val FOUNTAIN_SWAY = 0.036f        // nozzle oscillation amplitude / width
internal const val FOUNTAIN_TAIL = 0.105f        // initial streak length / height
internal const val FOUNTAIN_EMIT_MS = 680f
internal const val FOUNTAIN_WINDOW_MS = 2200f

// A single deterministic bank is reused on both sides and across tracks.
internal object FountainBank {
    const val STEP = 1000f / 120f
    const val STRIDE = 5 // head x, y, tail x, y, opacity
    class Jet(val delay: Float, val width: Float, val frames: FloatArray)
    val jets: Array<Jet> = run {
        val r = Random(7321)
        Array(96) { i ->
            val phase = i / 96f
            val sweep = sin(phase * 2.0 * PI * 1.35 + 0.55).toFloat()
            val origin = FOUNTAIN_INSET + FOUNTAIN_SWAY * sweep + (r.nextFloat() - 0.5f) * 0.014f
            val dx = FOUNTAIN_WIDTH * (0.415f + 0.44f * sweep + 0.28f * (r.nextFloat() - 0.5f))
            val rise = FOUNTAIN_HEIGHT * (0.52f + 0.48f * r.nextFloat())
            val apex = 485f + 255f * r.nextFloat()
            val tail = FOUNTAIN_TAIL * (0.45f + 0.55f * r.nextFloat())
            val frames = FloatArray((kotlin.math.ceil(2f * apex / STEP).toInt() + 1) * STRIDE)
            for (k in frames.indices step STRIDE) {
                val t = (k / STRIDE * STEP / apex).coerceAtMost(2f)
                val up = (1f - t).coerceAtLeast(0f)
                val fall = (t - 1f).coerceAtLeast(0f)
                // Both endpoints use the same transform so the streak stays tangent on wide screens.
                val lag = tail * up * up / (2f * rise)
                frames[k] = origin + dx * t
                frames[k + 1] = rise * t * (2f - t)
                frames[k + 2] = frames[k] - dx * lag
                frames[k + 3] = frames[k + 1] - 2f * rise * up * lag
                frames[k + 4] = 1f - fall * fall * (3f - 2f * fall)
            }
            Jet(phase * FOUNTAIN_EMIT_MS, 0.65f + r.nextFloat() * 0.8f, frames)
        }
    }
}

// All decisions use song time, not the worker polling interval. Each rapid run
// has one attack and at most one sustained voice, capped at the next attack.
internal class FountainSounds(map: OsuBeatmap) {
    data class Cue(val start: Double, val stop: Double, val loop: Boolean)
    private val starts = map.kiaiTransitions.filterIndexed { index, _ -> index % 2 == 0 }
    private var next = 0
    private var lastAttack = Double.NEGATIVE_INFINITY
    private var loopVoice = 0
    private var fadeAt = 0.0
    private var stopAt = 0.0
    private var lastGain = -1f

    fun reset(ms: Double) {
        next = starts.indexOfFirst { it >= ms }.let { if (it < 0) starts.size else it }
        lastAttack = Double.NEGATIVE_INFINITY
        loopVoice = 0
        lastGain = -1f
    }

    fun schedule(now: Double, end: Double, enabled: Boolean, volume: Float,
                 enqueue: (Cue) -> Int, gain: (Int, Float) -> Unit) {
        if (loopVoice != 0) {
            if (now >= stopAt) loopVoice = 0
            else {
                val level = if (enabled) volume * (1.0 - (now - fadeAt) / 500.0).coerceIn(0.0, 1.0).toFloat() else 0f
                if (level != lastGain) gain(loopVoice, level)
                lastGain = level
            }
        }
        if (!enabled) {
            lastAttack = Double.NEGATIVE_INFINITY
            while (next < starts.size && starts[next] <= now) next++
            return
        }
        while (next < starts.size && starts[next] < minOf(now + 180.0, end)) {
            val i = next++
            val start = starts[i]
            if (start < now - 10) continue
            if (start - lastAttack > 500) {
                lastAttack = start
                enqueue(Cue(start, end, false))
            } else {
                while (next < starts.size && starts[next] - starts[next - 1] <= 500) next++
                lastAttack = starts[next - 1]
                fadeAt = lastAttack + 500.0
                stopAt = minOf(end, fadeAt + 500.0, starts.getOrNull(next) ?: end)
                loopVoice = enqueue(Cue(start, stopAt, true))
                lastGain = volume
            }
        }
    }
}
