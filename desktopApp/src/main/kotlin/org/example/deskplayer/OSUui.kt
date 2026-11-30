package org.example.deskplayer

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.animation.core.animateFloatAsState
import kotlin.math.pow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import kotlin.math.exp

private val OsuPink = Color(0xFFFFFFFF)
private val OsuBlue = Color(0xFFFFFFFF)
private val OsuPurple = Color(0xFFFFFFFF)

// 主入口
@Composable
fun OsuMenuVisual(
    modifier: Modifier = Modifier,
    amplitudes: FloatArray,
    rms: Float,
    beatStrength: Float,
    isPlaying: Boolean = true
) {
    // A single animation clock, retained across pause/resume.
    val elapsed = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            elapsed.floatValue = (elapsed.floatValue +
                ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)) % 288f
            last = now
        }
    }

    // Logo 呼吸
    // 节拍响应：圆球和射线圈共用同一个值
    val beatPulse by animateFloatAsState(
        targetValue = if (isPlaying) beatStrength.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(
            durationMillis = 70,
            easing = LinearEasing
        ),
        label = "beat_pulse"
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        BackgroundLayer(
            elapsed = elapsed,
            modifier = Modifier.fillMaxSize()
        )

        SpectrumLayer(
            amplitudes = amplitudes,
            rms = rms,
            beatStrength = beatPulse,
            elapsed = elapsed,
            isPlaying = isPlaying,
            modifier = Modifier.fillMaxSize()
        )

        LogoLayer(
            beatStrength = beatPulse,
            rms = if (isPlaying) rms else 0f,
            modifier = Modifier.fillMaxSize(),
        )

//        Text(
//            text = "osu!",
//            color = Color.White,
//            fontSize = 48.sp,
//            fontWeight = FontWeight.Bold
//        )
    }
}

// 背景：渐变 + 漂浮三角形
@Composable
private fun BackgroundLayer(
    elapsed: androidx.compose.runtime.FloatState,
    modifier: Modifier = Modifier
) {
    val triangles = remember {
        List(32) { index ->
            Triple(
                (index * 73 % 100) / 100f,
                (index * 37 % 100) / 100f,
                12f + (index * 17 % 30)
            )
        }
    }

    Canvas(modifier = modifier) {
        val phase = elapsed.floatValue * (2f * PI.toFloat() / 18f)
        val w = size.width
        val h = size.height

        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFF17172F),
                    Color(0xFF20204B),
                    Color(0xFF30204D)
                ),
                start = Offset(
                    w * (0.3f + 0.1f * sin(phase)),
                    0f
                ),
                end = Offset(w, h)
            )
        )

        triangles.forEachIndexed { index, triangle ->
            val x = triangle.first * w
            val y = triangle.second * h
            val radius = triangle.third

            val offset = sin(phase + index * 0.7f) * 12f

            val path = Path().apply {
                moveTo(x + offset, y - radius)
                lineTo(x + radius + offset, y + radius)
                lineTo(x - radius + offset, y + radius)
                close()
            }

            drawPath(
                path = path,
                color = if (index % 2 == 0) {
                    OsuPink.copy(alpha = 0.12f)
                } else {
                    OsuBlue.copy(alpha = 0.10f)
                },
                style = Stroke(width = 1.2f)
            )
        }
    }
}

// 多层复合音频光环
@Composable
private fun SpectrumLayer(
    amplitudes: FloatArray,
    rms: Float,
    beatStrength: Float,
    elapsed: androidx.compose.runtime.FloatState,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    // 始终获取最新音频频谱
    val targetAmplitudes = rememberUpdatedState(amplitudes)

// 保存逐帧插值后的频谱
    val animatedAmplitudes = remember {
        mutableStateOf(FloatArray(amplitudes.size))
    }

// 独立的逐帧插值循环
    LaunchedEffect(isPlaying) {
        if (!isPlaying) {
            animatedAmplitudes.value = FloatArray(targetAmplitudes.value.size)
            return@LaunchedEffect
        }
        var current = animatedAmplitudes.value.copyOf()
        var lastFrameTime = 0L

        while (true) {
            val frameTime = withFrameNanos { it }

            val deltaTime = if (lastFrameTime == 0L) {
                0f
            } else {
                ((frameTime - lastFrameTime) / 1_000_000_000f)
                    .coerceIn(0f, 0.05f)
            }

            lastFrameTime = frameTime

            val target = targetAmplitudes.value

            if (current.size != target.size) {
                current = FloatArray(target.size)
            }

            val attack = 1f - exp(-deltaTime / 0.025f)
            val release = 1f - exp(-deltaTime / 0.09f)
            for (i in current.indices) {
                val difference = target[i] - current[i]

                // 上升快速，下降缓慢
                val factor = if (difference > 0f) attack else release

                current[i] += difference * factor
            }

            // 更新绘制数据，不直接替换音频目标数据
            animatedAmplitudes.value = current.copyOf()
        }
    }

    val rayCount = 180
    val directions = remember { Array(rayCount) { i ->
        val angle = 2.0 * PI * i / rayCount
        Offset(cos(angle).toFloat(), sin(angle).toFloat())
    } }
    val strengths = remember { FloatArray(rayCount) }
    val lengths = remember { FloatArray(rayCount) }
    val ringAlpha = remember { floatArrayOf(0.95f, 0.65f, 0.55f, 0.40f) }
    val ringColors = remember { listOf(OsuPink, OsuBlue, OsuPurple, Color.White) }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val minSide = size.minDimension

        val beat = beatStrength.coerceIn(0f, 1f)

        // 与中心圆球使用相同的节拍缩放
        val radius = minSide * 0.16f * (1f + beat * 0.8f)

        val safeRms = if (isPlaying) rms.coerceIn(0f, 1f) else 0f
        val safeBeat = beatStrength.coerceIn(0f, 1f)
        val currentAmplitudes = animatedAmplitudes.value
        val rotation = elapsed.floatValue * (2f * PI.toFloat() / 32f)
        val c = cos(rotation)
        val s = sin(rotation)

        // Interpolate once and reuse the same ray geometry for all four rings.
        for (i in 0 until rayCount) {
            val raw = if (currentAmplitudes.isEmpty()) 0f else {
                val index = i % currentAmplitudes.size
                val prev = (index - 1 + currentAmplitudes.size) % currentAmplitudes.size
                val next = (index + 1) % currentAmplitudes.size
                (currentAmplitudes[prev] * 0.2f + currentAmplitudes[index] * 0.6f +
                    currentAmplitudes[next] * 0.2f).coerceIn(0f, 1f)
            }
            val amplitude = raw * raw * 1.8f
            strengths[i] = amplitude
            lengths[i] = minSide * 2f *
                (0.005f + sqrt(amplitude).pow(1.5f) * 0.045f + safeRms * 0.006f) *
                (1f + beat * 0.30f)
        }

        for (ringIndex in 0 until 4) {
            val color = ringColors[ringIndex]
            val alpha = ringAlpha[ringIndex]

            // 柔光底层
            drawCircle(
                color = color.copy(alpha = alpha * 0.12f),
                radius = radius,
                center = center,
                style = Stroke(width = 8f)
            )

            for (i in 0 until rayCount) {
                val dir = directions[(i + ringIndex * (rayCount / 4)) % rayCount]
                val dx = dir.x * c - dir.y * s
                val dy = dir.x * s + dir.y * c
                val amplitude = strengths[i]
                val endRadius = radius + lengths[i]
                val start = Offset(center.x + dx * radius, center.y + dy * radius)
                val end = Offset(center.x + dx * endRadius, center.y + dy * endRadius)

                // 外层柔光
                drawLine(
                    color = color.copy(
                        alpha = alpha * (0.10f + amplitude * 0.18f)
                    ),
                    start = start,
                    end = end,
                    strokeWidth = 5f,
                    cap = StrokeCap.Round
                )

                // 射线主体
                drawLine(
                    color = color.copy(
                        alpha = (alpha * (0.35f + amplitude * 0.65f)).coerceIn(0f, 1f)
                    ),
                    start = start,
                    end = end,
                    strokeWidth = 1.5f,
                    cap = StrokeCap.Round
                )
            }
        }

        // 四圈共用的基础圆环
        drawCircle(
            color = Color.White.copy(alpha = 0.12f + safeBeat * 0.08f),
            radius = radius,
            center = center,
            style = Stroke(width = 1f)
        )
    }
}

// 中心 Logo
@Composable
private fun LogoLayer(
    beatStrength: Float,
    rms: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val minSide = size.minDimension

        val beat = beatStrength.coerceIn(0f, 1f)
        val volume = rms.coerceIn(0f, 1f)

        val baseRadius = minSide * 0.155f

        // 节拍造成明显放大，音量提供轻微变化
        val beatScale = 1f + beat * 0.8f
        val volumeScale = 1f + volume * 0.025f

        val radius = baseRadius * beatScale * volumeScale

        // 节拍扩散光环
        drawCircle(
            color = OsuPink.copy(
                alpha = 0.10f + beat * 0.28f
            ),
            radius = radius * (1.3f + beat * 0.25f),
            center = center,
            style = Stroke(
                width = 7f + beat * 9f
            )
        )

        // 第二层柔光
        drawCircle(
            color = OsuPink.copy(
                alpha = 0.12f + beat * 0.20f
            ),
            radius = radius * 1.15f,
            center = center,
            style = Stroke(width = 4f)
        )

        // 球体渐变
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF65CEDB),
                    Color(0xFF31C6C6),
                    Color(0xFF1498B3)
                ),
                center = Offset(
                    center.x - radius * 0.3f,
                    center.y - radius * 0.4f
                ),
                radius = radius * 1.8f
            ),
            radius = radius,
            center = center
        )

        // 外边框
        drawCircle(
            color = Color.White.copy(
                alpha = 0.75f + beat * 0.25f
            ),
            radius = radius,
            center = center,
            style = Stroke(width = 2f + beat * 1.5f)
        )

        // 高光
        drawCircle(
            color = Color.White.copy(alpha = 0.18f),
            radius = radius * 0.72f,
            center = Offset(
                center.x - radius * 0.22f,
                center.y - radius * 0.25f
            )
        )
    }
}
