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

    private val previousSpectrum = FloatArray(OUTPUT_BANDS)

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

        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)

        var energy = 0.0

        // Hann 窗，减少 FFT 频谱泄漏
        for (i in 0 until FFT_SIZE) {

            val value = samples[i].toDouble()

            energy += value * value

            val window =
                0.5 - 0.5 * cos(2.0 * PI * i / (FFT_SIZE - 1))

            real[i] = value * window
        }

        fft(real, imag)

        val rms = sqrt(energy / FFT_SIZE).toFloat()

        val spectrum = FloatArray(OUTPUT_BANDS)

        // 频率范围映射为 200 个对数频段
        val maxBin = FFT_SIZE / 2

        for (band in 0 until OUTPUT_BANDS) {

            val start = (
                    1.0 * Math.pow(
                        maxBin.toDouble(),
                        band.toDouble() / OUTPUT_BANDS
                    )
                    ).toInt().coerceIn(1, maxBin - 1)

            val end = (
                    1.0 * Math.pow(
                        maxBin.toDouble(),
                        (band + 1).toDouble() / OUTPUT_BANDS
                    )
                    ).toInt().coerceIn(start + 1, maxBin)

            var sum = 0.0

            for (bin in start until end) {
                val magnitude = sqrt(
                    real[bin] * real[bin] +
                            imag[bin] * imag[bin]
                )

                sum += magnitude
            }

            val average = sum / (end - start)

            // 压缩动态范围，避免少数频段过强
            spectrum[band] =
                (ln(1.0 + average * 0.08) / ln(2.0))
                    .toFloat()
                    .coerceIn(0f, 1f)
        }

        // 计算频谱正向变化量，作为节拍候选强度
        var flux = 0f

        for (i in spectrum.indices) {
            flux += maxOf(
                0f,
                spectrum[i] - previousSpectrum[i]
            )
        }

        for (i in spectrum.indices) {
            previousSpectrum[i] = spectrum[i]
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

        var j = 0

        for (i in 1 until n) {

            var bit = n shr 1

            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }

            j = j xor bit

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

            val angle = -2.0 * PI / length

            val wLengthReal = cos(angle)
            val wLengthImag = kotlin.math.sin(angle)

            var i = 0

            while (i < n) {

                var wReal = 1.0
                var wImag = 0.0

                for (k in 0 until length / 2) {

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

                    val nextWReal =
                        wReal * wLengthReal - wImag * wLengthImag

                    wImag =
                        wReal * wLengthImag + wImag * wLengthReal

                    wReal = nextWReal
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
