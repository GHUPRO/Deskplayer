package org.example.deskplayer

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

data class AudioAnalysisFrame(
    val rms: Float,
    val spectrum: FloatArray,
    val beatStrength: Float
)

object AudioAnalyzer {

    private const val FFT_SIZE = 1024
    private const val HOP_SIZE = 256
    private const val OUTPUT_BANDS = 200
    private const val CHANNELS = 2

    // 缓存单声道采样，避免每个解码帧都单独执行 FFT
    private val samples = FloatArray(FFT_SIZE)
    private var sampleIndex = 0

    // Scratch buffers are owned by the synchronized analyzer.
    private val real = DoubleArray(FFT_SIZE)
    private val imag = DoubleArray(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE) { i ->
        0.5 - 0.5 * cos(2.0 * PI * i / (FFT_SIZE - 1))
    }
    private val bandStarts = IntArray(OUTPUT_BANDS) { band ->
        (1.0 + (FFT_SIZE / 2 - 1) * Math.pow(band.toDouble() / OUTPUT_BANDS, 1.35))
            .toInt().coerceIn(1, FFT_SIZE / 2 - 1)
    }
    private val bandEnds = IntArray(OUTPUT_BANDS) { band ->
        (1.0 + (FFT_SIZE / 2 - 1) * Math.pow((band + 1).toDouble() / OUTPUT_BANDS, 1.35))
            .toInt().coerceIn(bandStarts[band] + 1, FFT_SIZE / 2)
    }
    private val twiddleReal = DoubleArray(FFT_SIZE / 2) { cos(-2.0 * PI * it / FFT_SIZE) }
    private val twiddleImag = DoubleArray(FFT_SIZE / 2) { kotlin.math.sin(-2.0 * PI * it / FFT_SIZE) }
    private val bitReverse = IntArray(FFT_SIZE) {
        Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(FFT_SIZE))
    }
    private val previousSpectrum = FloatArray(OUTPUT_BANDS)
    private val amplitudeScale = 2.0 / hann.sum()

    @Volatile
    var latestFrame = AudioAnalysisFrame(
        0f,
        FloatArray(OUTPUT_BANDS),
        0f
    )
        private set

    /**
     * 接收 FFmpeg 解码得到的 16-bit 双声道 PCM
     */

    @Synchronized
    fun process(buffer: ShortBuffer): AudioAnalysisFrame? {
        val input = buffer.duplicate()
        var result: AudioAnalysisFrame? = null

        while (input.remaining() >= CHANNELS) {
            val left = input.get().toFloat()
            val right = input.get().toFloat()

            samples[sampleIndex++] =
                ((left + right) * 0.5f) / 32768f

            if (sampleIndex >= FFT_SIZE) {
                result = analyzeWindow()
                latestFrame = result

                // 保留最后 768 个采样点
                System.arraycopy(
                    samples,
                    HOP_SIZE,
                    samples,
                    0,
                    FFT_SIZE - HOP_SIZE
                )

                // 下次只需再收集 256 个采样点
                sampleIndex = FFT_SIZE - HOP_SIZE
            }
        }

        return result
    }


    private fun analyzeWindow(): AudioAnalysisFrame {

        imag.fill(0.0)

        var energy = 0.0

        // Hann 窗，减少 FFT 频谱泄漏
        for (i in 0 until FFT_SIZE) {

            val value = samples[i].toDouble()

            energy += value * value

            real[i] = value * hann[i]
        }

        fft(real, imag)

        val rms = sqrt(energy / FFT_SIZE).toFloat()

        val spectrum = FloatArray(OUTPUT_BANDS)

        // Mildly nonlinear bands, with an amplitude calibration independent of window size.
        var flux = 0f
        for (band in 0 until OUTPUT_BANDS) {
            val start = bandStarts[band]
            val end = bandEnds[band]

            var sum = 0.0

            for (bin in start until end) {
                val magnitude = sqrt(
                    real[bin] * real[bin] +
                            imag[bin] * imag[bin]
                )

                sum += magnitude
            }

            val average = sum / (end - start)

            // A continuous soft transfer, NOT hard clipping to 1.0.
            // Keep absolute spectral dynamics across tracks.
            spectrum[band] = kotlin.math.ln1p(8.0 * average * amplitudeScale).toFloat()

            // A separate bounded envelope for the centre ball.
            val beatAmplitude = (ln(1.0 + average * 0.08) / ln(2.0))
                .toFloat().coerceIn(0f, 1f)
            flux += maxOf(0f, beatAmplitude - previousSpectrum[band])
            previousSpectrum[band] = beatAmplitude
        }

        return AudioAnalysisFrame(
            rms = rms,
            spectrum = spectrum,
            beatStrength = (flux / OUTPUT_BANDS)
                .coerceIn(0f, 1f)
        )
    }

    /**
     * 原地基 2 FFT
     */
    private fun fft(real: DoubleArray, imag: DoubleArray) {

        val n = real.size

        for (i in 1 until n) {
            val j = bitReverse[i]

            if (i < j) {
                val tempReal = real[i]
                real[i] = real[j]
                real[j] = tempReal

                val tempImag = imag[i]
                imag[i] = imag[j]
                imag[j] = tempImag
            }
        }

        var length = 2

        while (length <= n) {

            val stride = n / length

            var i = 0

            while (i < n) {

                for (k in 0 until length / 2) {
                    val wReal = twiddleReal[k * stride]
                    val wImag = twiddleImag[k * stride]

                    val even = i + k
                    val odd = even + length / 2

                    val oddReal =
                        real[odd] * wReal - imag[odd] * wImag

                    val oddImag =
                        real[odd] * wImag + imag[odd] * wReal

                    real[odd] = real[even] - oddReal
                    imag[odd] = imag[even] - oddImag

                    real[even] += oddReal
                    imag[even] += oddImag

                }

                i += length
            }

            length = length shl 1
        }
    }

    fun reset() {
        synchronized(this) {
            sampleIndex = 0
            samples.fill(0f)
            previousSpectrum.fill(0f)

            latestFrame = AudioAnalysisFrame(
                0f,
                FloatArray(OUTPUT_BANDS),
                0f
            )
        }
    }
}
