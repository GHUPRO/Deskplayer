package org.example.deskplayer

import kotlin.math.ln
import kotlin.math.ln1p

data class AudioAnalysisFrame(val rms: Float, val spectrum: FloatArray, val beatStrength: Float)

object AudioAnalyzer {
    private const val BANDS = 200
    private val boundaries = IntArray(BANDS + 1) {
        (1.0 + 511 * Math.pow(it.toDouble() / BANDS, 1.35)).toInt()
    }
    private val previous = FloatArray(BANDS)

    // BASS returns normalized Hann-window magnitudes. Keep the desktop ray mapping
    // and recover the old unnormalized magnitude only for the onset envelope.
    fun process(fft: FloatArray, rms: Float): AudioAnalysisFrame {
        val spectrum = FloatArray(BANDS)
        var flux = 0f
        for (band in spectrum.indices) {
            val start = boundaries[band]
            val end = maxOf(start + 1, boundaries[band + 1])
            var sum = 0.0
            for (bin in start until end) sum += fft[bin]
            val average = sum / (end - start)
            spectrum[band] = ln1p(8.0 * average).toFloat()
            val beat = (ln1p(average * 255.75 * 0.08) / ln(2.0)).toFloat().coerceIn(0f, 1f)
            flux += maxOf(0f, beat - previous[band])
            previous[band] = beat
        }
        return AudioAnalysisFrame(rms, spectrum, (flux / BANDS).coerceIn(0f, 1f))
    }

    fun reset() = previous.fill(0f)
}
