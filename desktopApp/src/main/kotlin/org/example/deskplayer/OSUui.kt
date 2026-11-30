package org.example.deskplayer

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.runtime.remember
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
    beatStrength: Float
) {
    val transition = rememberInfiniteTransition(label = "osu_animation")

    // 背景缓慢运动
    val backgroundPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "background_phase"
    )

    // 光环持续旋转
    val ringPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_phase"
    )

    // Logo 呼吸
    // 节拍响应：圆球和射线圈共用同一个值
    val beatPulse by animateFloatAsState(
        targetValue = beatStrength.coerceIn(0f, 1f),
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
            phase = backgroundPhase,
            modifier = Modifier.fillMaxSize()
        )

        SpectrumLayer(
            amplitudes = amplitudes,
            rms = rms,
            beatStrength = beatPulse,
            phase = ringPhase,
            modifier = Modifier.fillMaxSize()
        )

        LogoLayer(
            beatStrength = beatPulse,
            rms = rms,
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
    phase: Float,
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
    phase: Float,
    modifier: Modifier = Modifier
) {
    // 始终获取最新音频频谱
    val targetAmplitudes = rememberUpdatedState(amplitudes)

// 保存逐帧插值后的频谱
    val animatedAmplitudes = remember {
        mutableStateOf(FloatArray(amplitudes.size))
    }

// 独立的逐帧插值循环
    LaunchedEffect(Unit) {
        var current = FloatArray(amplitudes.size)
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

            for (i in current.indices) {
                val difference = target[i] - current[i]

                // 上升快速，下降缓慢
                val timeConstant = if (difference > 0f) {
                    0.025f
                } else {
                    0.09f
                }

                val factor = 1f - exp(-deltaTime / timeConstant)

                current[i] += difference * factor
            }

            // 更新绘制数据，不直接替换音频目标数据
            animatedAmplitudes.value = current.copyOf()
        }
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val minSide = size.minDimension

        val beat = beatStrength.coerceIn(0f, 1f)

        // 与中心圆球使用相同的节拍缩放
        val radius = minSide * 0.16f * (1f + beat * 0.8f)
        val rayCount = 180

        val safeRms = rms.coerceIn(0f, 1f)
        val safeBeat = beatStrength.coerceIn(0f, 1f)

        // 四圈的视觉样式：半径和射线长度完全一致
        val ringColors = listOf(
            OsuPink,
            OsuBlue,
            OsuPurple,
            Color(0xFFFFFFFF)
        )

        val ringAlpha = listOf(
            0.95f,
            0.65f,
            0.55f,
            0.40f
        )

        // 四个射线圈的起始角度
        val startAngles = listOf(
            0f,
            90f,
            180f,
            270f
        )

        // 四圈同步旋转
        val rotation = phase * 0.25f

        // 读取同一份频谱数据
        fun getAmplitude(index: Int): Float {
            if (amplitudes.isEmpty()) return 0f

            val i = index % amplitudes.size
            val prev = (i - 1 + amplitudes.size) % amplitudes.size
            val next = (i + 1) % amplitudes.size

            return (
                    amplitudes[prev] * 0.2f +
                            amplitudes[i] * 0.6f +
                            amplitudes[next] * 0.2f
                    ).coerceIn(0f, 1f)
        }

        // 绘制四个完整射线圈
        for (ringIndex in 0 until 4) {
            val baseAngle = Math.toRadians(
                startAngles[ringIndex].toDouble()
            ).toFloat()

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
                val angle = (
                        2.0 * PI * i / rayCount
                        ).toFloat() + baseAngle + rotation

                //val amplitude = getAmplitude(i)
                val currentAmplitudes = animatedAmplitudes.value
                val rawAmplitude = getAmplitude(i).coerceIn(0f, 1f)
                val amplitude = rawAmplitude * rawAmplitude * 1.8f
                val visualAmplitude = kotlin.math.sqrt(amplitude)

                val rayLength = minSide * 2f * (0.005f + visualAmplitude.pow(1.5f) * 0.045f + safeRms * 0.006f) * (1f + beat * 0.30f)

                // 四圈射线起点半径完全相同
                val startRadius = radius
                val endRadius = radius + rayLength

                val start = Offset(
                    center.x + kotlin.math.cos(angle) * startRadius,
                    center.y + kotlin.math.sin(angle) * startRadius
                )

                val end = Offset(
                    center.x + kotlin.math.cos(angle) * endRadius,
                    center.y + kotlin.math.sin(angle) * endRadius
                )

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
                        alpha = alpha * (0.35f + amplitude * 0.65f)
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
