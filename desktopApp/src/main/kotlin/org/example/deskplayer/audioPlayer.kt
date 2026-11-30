package org.example.deskplayer

import androidx.compose.runtime.mutableStateOf
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.example.deskplayer.PlayerState.currentPlayMode
import java.io.File
import java.nio.ShortBuffer
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicLong

object AudioPlayer {

    // 输出设备
    private var audioLine: SourceDataLine? = null

    // FFmpeg 解码器
    private var grabber: FFmpegFrameGrabber? = null

    // 播放线程
    private var playbackThread: Thread? = null

    // 用于识别过期的播放任务
    @Volatile
    private var playId = 0

    // 播放状态
    val isPlaying = mutableStateOf(false)

    // 当前播放进度（秒）
    val currentPosition = mutableStateOf(0L)

    // 音频总时长（秒）
    val duration = mutableStateOf(0L)

    // 进度比例 0.0 ~ 1.0
    val progress = mutableStateOf(0f)

    // 当前播放文件
    val currentPath = mutableStateOf("")

    // 当前音频分析结果
    val spectrum = mutableStateOf(FloatArray(200))
    val audioRms = mutableStateOf(0f)
    val beatStrength = mutableStateOf(0f)

    // 暂停状态
    @Volatile
    private var isPaused = false

    // 统一输出格式
    private val outputFormat = AudioFormat(
        44100f,  // 采样率
        16,      // 位深
        2,       // 声道
        true,    // 有符号 PCM
        false    // 小端序
    )


    // 播放文件
    fun play(path: String) {

        stop()

        val thisPlayId = playId
        val osuMap = MusicLibrary.musicList.firstOrNull { it.path == path }?.osuBeatmap
            ?.takeIf { it.timing.isNotEmpty() }

        thread(name = "AudioPlayback") {

            var currentGrabber: FFmpegFrameGrabber? = null
            var currentLine: SourceDataLine? = null
            var completed = false
            AudioAnalyzer.reset()

            spectrum.value = FloatArray(200)
            audioRms.value = 0f
            beatStrength.value = 0f

            try {
                val file = File(path)

                if (!file.exists()) {
                    println("音乐文件不存在：$path")
                    return@thread
                }

                // 1. 创建 FFmpeg 解码器
                currentGrabber = FFmpegFrameGrabber(file)

                // 设置统一输出格式
                currentGrabber.setSampleRate(44100)
                currentGrabber.setAudioChannels(2)
                currentGrabber.setSampleFormat(AV_SAMPLE_FMT_S16)

                // 2. 启动解码器
                currentGrabber.start()

                if (thisPlayId != playId) return@thread

                // 获取音频时长
                duration.value =
                    currentGrabber.lengthInTime / 1_000_000L
                durationUs = currentGrabber.lengthInTime
                currentPosition.value = 0L
                progress.value = 0f
                currentPath.value = path

                // 3. 创建音频输出设备
                currentLine = AudioSystem.getSourceDataLine(outputFormat)
                currentLine.open(outputFormat)
                currentLine.start()

                grabber = currentGrabber
                audioLine = currentLine

                isPaused = false
                isPlaying.value = true

                // 4. 循环解码音频帧
                while (thisPlayId == playId) {
                    val requestedTime = seekRequest.getAndSet(-1L)

                    if (requestedTime >= 0L) {
                        // 清除声卡中尚未播放的旧音频
                        currentLine.flush()

                        // FFmpeg 解码器跳转到目标时间
                        currentGrabber.setTimestamp(requestedTime)

                        // 更新播放进度
                        currentPosition.value = requestedTime / 1_000_000L
                        progress.value = requestedTime.toFloat() / durationUs
                    }
                    // 暂停时等待
                    while (isPaused && thisPlayId == playId) {
                        Thread.sleep(50)
                    }

                    if (thisPlayId != playId) break

                    val frame = currentGrabber.grabSamples()

                    // 没有更多音频数据
                    if (frame == null) {
                        completed = true
                        break
                    }

                    val samples = frame.samples ?: continue

                    if (samples.isEmpty()) continue



                    // 5. 获取 PCM 采样数据
                    val shortBuffer = samples[0] as? ShortBuffer
                        ?: throw IllegalStateException(
                            "FFmpeg 输出的采样缓冲区不是 ShortBuffer"
                        )

                    // 音频分析：读取当前解码帧的 PCM
                    val analysis = AudioAnalyzer.process(shortBuffer)

                    if (analysis != null) {
                        spectrum.value = analysis.spectrum
                        audioRms.value = analysis.rms
                        if (osuMap == null) beatStrength.value = analysis.beatStrength
                    }

                    val sampleCount = shortBuffer.remaining()
                    val pcmBytes = ByteArray(sampleCount * 2)

                    // Short 转换为小端序 PCM 字节
                    for (i in 0 until sampleCount) {
                        val sample = shortBuffer.get().toInt()

                        pcmBytes[i * 2] =
                            (sample and 0xFF).toByte()

                        pcmBytes[i * 2 + 1] =
                            ((sample shr 8) and 0xFF).toByte()
                    }

                    // 6. 将 PCM 数据写入音频设备
                    var offset = 0

                    while (offset < pcmBytes.size &&
                        thisPlayId == playId
                    ) {
                        offset += currentLine.write(
                            pcmBytes,
                            offset,
                            pcmBytes.size - offset
                        )
                    }

                    // 7. 更新播放进度
                    val position = currentGrabber.timestamp
                    // Decoder timestamps are in microseconds; .osu timing is in milliseconds.
                    if (osuMap != null && thisPlayId == playId) {
                        beatStrength.value = osuMap.pulseAt(position / 1000.0)
                    }

                    currentPosition.value =
                        position / 1_000_000L

                    val total = currentGrabber.lengthInTime

                    if (total > 0) {
                        progress.value =
                            (position.toFloat() / total)
                                .coerceIn(0f, 1f)
                    }
                }

            } catch (e: Exception) {

                if (thisPlayId == playId) {
                    e.printStackTrace()
                    isPlaying.value = false
                }

            } finally {

                // 释放音频设备
                try {
                    currentLine?.stop()
                    currentLine?.flush()
                    currentLine?.close()
                } catch (_: Exception) {
                }

                // 释放 FFmpeg 解码器
                try {
                    currentGrabber?.stop()
                    currentGrabber?.release()
                } catch (_: Exception) {
                }

                // 只允许当前播放任务更新状态
                if (thisPlayId == playId) {

                    audioLine = null
                    grabber = null
                    isPlaying.value = false

                    if (completed) {
                        currentPosition.value = duration.value
                        progress.value = 1f
                    }
                }
            }

            // 播放自然结束后，执行播放模式
            if (completed && thisPlayId == playId) {
                when (currentPlayMode) {
                    "顺序" -> nextMusicPlay()
                    "单曲" -> stillMusicPlay()
                    "随机" -> randomMusicPlay()
                }
            }
        }
    }

    // 暂停 / 继续
    fun togglePlay() {

        val line = audioLine ?: return

        if (isPaused) {
            isPaused = false
            line.start()
            isPlaying.value = true
        } else {
            isPaused = true
            line.stop()
            isPlaying.value = false
        }
    }

    // 接收进度条的跳转请求
    private val seekRequest = AtomicLong(-1L)

    @Volatile
    private var durationUs = 0L

    fun seekTo(progress: Float) {
        if (durationUs <= 0L) return

        val targetTime = (
                progress.coerceIn(0f, 1f) * durationUs
                ).toLong()

        seekRequest.set(targetTime)
    }
    // 停止
    fun stop() {

        // 让旧播放线程退出
        playId++

        isPaused = false

        try {
            audioLine?.stop()
            audioLine?.flush()
            audioLine?.close()
        } catch (_: Exception) {
        }

        try {
            grabber?.stop()
            grabber?.release()
        } catch (_: Exception) {
        }

        audioLine = null
        grabber = null

        isPlaying.value = false

        AudioAnalyzer.reset()

        spectrum.value = FloatArray(200)
        audioRms.value = 0f
        beatStrength.value = 0f
    }

    // 更新进度
    fun updateProgress() {
        // 进度在解码线程中更新
        // 这里保留接口，兼容原来的 PlayerBar 调用
    }
}