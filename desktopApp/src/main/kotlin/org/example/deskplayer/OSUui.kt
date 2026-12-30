package org.example.deskplayer

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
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

// Radius multiplier at a full-strength beat: 1.25 instead of 1.80.
// Shared by the logo and ray ring so their edges remain aligned.
private const val LOGO_BEAT_SCALE = 0.25f

private fun kiaiSpeed(boost: Float) = 1f + 1.5f * boost

internal fun advanceTriangleScroll(position: Float, dt: Float, beat: Float, boost: Float): Float =
    (position + dt * (0.035f + 0.15f * beat) * kiaiSpeed(boost)) % 4f

internal fun advanceRingAngle(angle: Float, dt: Float, boost: Float): Float {
    val turn = 2f * PI.toFloat()
    val baseSpeed = turn / 32f * 1.5f
    return (angle + dt * baseSpeed * kiaiSpeed(boost)) % turn
}

// 主入口
@Composable
fun OsuMenuVisual(
    modifier: Modifier = Modifier,
    amplitudes: FloatArray,
    rms: Float,
    beatStrength: Float,
    isPlaying: Boolean = true,
    renderActive: Boolean = true,
    soundEnabled: Boolean = false,
    rotationBoost: Float = 0f,
    sideFlash: Float = 0f,
    paused: Boolean = false,
    flashStrength: Float = 0f,
    onToggleSound: () -> Unit = {}
) {
    // A single animation clock, retained across pause/resume.
    val elapsed = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val ringAngle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val intensity by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(if (paused) 420 else if (isPlaying) 90 else 0, easing = LinearEasing),
        label = "visual_release"
    )
    val edge by animateFloatAsState(
        targetValue = if (isPlaying) sideFlash else 0f,
        animationSpec = tween(if (paused) 220 else if (isPlaying) 45 else 0, easing = LinearEasing),
        label = "kiai_edges"
    )
    // 节拍响应：圆球和射线圈共用同一个值
    val beatPulse by animateFloatAsState(
        targetValue = if (isPlaying) beatStrength.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(
            durationMillis = if (paused) 420 else 70,
            easing = LinearEasing
        ),
        label = "beat_pulse"
    )

    val scroll = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val latestBeat = rememberUpdatedState(beatPulse * intensity)
    val latestBoost = rememberUpdatedState(rotationBoost)
    LaunchedEffect(isPlaying, renderActive) {
        if (!isPlaying || !renderActive) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            scroll.floatValue = advanceTriangleScroll(scroll.floatValue, dt, latestBeat.value, latestBoost.value)
            elapsed.floatValue = (elapsed.floatValue + dt) % 288f
            ringAngle.floatValue = advanceRingAngle(ringAngle.floatValue, dt, latestBoost.value)
            last = now
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        PlayerBackdrop {
            BackgroundLayer(elapsed, scroll, latestBeat, Modifier.fillMaxSize())
        }

        if (edge > 0f) {
            Canvas(Modifier.fillMaxSize()) {
                val light = Color.White.copy(alpha = 0.46f * edge * intensity)
                val width = size.width * 0.24f
                val strip = Size(width, size.height)
                drawRect(Brush.horizontalGradient(listOf(light, Color.Transparent), 0f, width),
                    size = strip)
                val right = size.width - width
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, light), right, size.width),
                    topLeft = Offset(right, 0f), size = strip)
            }
        }

        if (renderActive && intensity > 0f) FountainLayer(elapsed, intensity)

        SpectrumLayer(
            amplitudes = amplitudes,
            rms = rms * intensity,
            beatStrength = beatPulse * intensity,
            ringAngle = ringAngle,
            intensity = intensity,
            renderActive = renderActive,
            modifier = Modifier.fillMaxSize()
        )

        LogoLayer(
            beatStrength = beatPulse * intensity,
            rms = rms * intensity,
            soundEnabled = soundEnabled,
            flashStrength = if (isPlaying && soundEnabled) flashStrength * intensity else 0f,
            onToggleSound = onToggleSound,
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

// Only the backdrop fades. Keep the last decoded frame until the screen is black.
@Composable
private fun PlayerBackdrop(defaultLayer: @Composable () -> Unit) {
    val song = if (PlayerState.songBackground) MusicLibrary.musicList.getOrNull(PlayerState.currentMusicIndex) else null
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    val black = remember { Animatable(0f) }
    LaunchedEffect(song) {
        val next = async(Dispatchers.IO) { song?.let(MusicLibrary::songBackground) }
        if (song != null || image != null) black.animateTo(1f, tween(180))
        image = next.await()
        if (black.value > 0f) black.animateTo(0f, tween(320))
    }
    val current = image
    if (current == null) defaultLayer()
    else Image(current, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Canvas(Modifier.fillMaxSize()) {
        val dim = PlayerState.backgroundDim
        drawRect(Color.Black.copy(alpha = dim + (1f - dim) * black.value))
    }
}

// 背景：渐变 + 漂浮三角形
@Composable
private fun BackgroundLayer(
    elapsed: androidx.compose.runtime.FloatState,
    scroll: androidx.compose.runtime.FloatState,
    beat: androidx.compose.runtime.State<Float>,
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

    val path = remember { Path() }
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
            // Quarter-step speeds wrap seamlessly when the shared scroll counter resets.
            val speed = 0.75f + (index % 3) * 0.25f
            val base = triangle.third * (size.minDimension / 720f).coerceIn(0.55f, 2f)
            val margin = base * 1.5f
            val fraction = (triangle.second + 6f - scroll.floatValue * speed) % 1f
            val y = fraction * (h + 2f * margin) - margin
            val radius = base * (1f + 0.38f * beat.value)

            val offset = sin(phase + index * 0.7f) * 12f

            path.apply {
                reset()
                moveTo(x + offset, y - radius)
                lineTo(x + radius + offset, y + radius)
                lineTo(x - radius + offset, y + radius)
                close()
            }

            drawPath(
                path = path,
                color = if (index % 2 == 0) {
                    OsuPink.copy(alpha = 0.20f)
                } else {
                    OsuBlue.copy(alpha = 0.16f)
                },
                style = Stroke(width = 1.2f)
            )
        }
    }
}

// 多层复合音频光环
// Inspired by osu!lazer LogoVisualisation: logical bar lengths, low-opacity
// additive layers, a dead zone and time-based decay (independent implementation).
// https://github.com/ppy/osu/blob/master/osu.Game/Screens/Menu/LogoVisualisation.cs
private const val RAY_COUNT = 200
internal val LocalRayLengthScale = androidx.compose.runtime.staticCompositionLocalOf { 1f }
private const val RAY_LENGTH_DP = 420f
private const val RAY_DEAD_ZONE = 0.012f
private const val RAY_COMPRESSION_KNEE = 0.12f
private const val RAY_COMPRESSION_STRENGTH = 0.45f

@Composable
private fun SpectrumLayer(
    amplitudes: FloatArray,
    rms: Float,
    beatStrength: Float,
    ringAngle: androidx.compose.runtime.FloatState,
    intensity: Float,
    renderActive: Boolean,
    modifier: Modifier = Modifier
) {
    val rayLength = (RAY_LENGTH_DP * LocalRayLengthScale.current).dp
    val targetAmplitudes = rememberUpdatedState(amplitudes)
    val animatedAmplitudes = remember { mutableStateOf(FloatArray(RAY_COUNT)) }
    val visible = intensity > 0f
    LaunchedEffect(visible, renderActive) {
        if (!visible) {
            animatedAmplitudes.value = FloatArray(RAY_COUNT)
            return@LaunchedEffect
        }
        if (!renderActive) return@LaunchedEffect
        // Continue from the last drawn spectrum when scrolling finishes.
        val current = animatedAmplitudes.value.copyOf()
        var lastFrame = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrame = now
            val target = targetAmplitudes.value
            val attack = 1f - exp(-dt / 0.018f)
            val release = 1f - exp(-dt / 0.12f)
            for (i in current.indices) {
                val raw = target.getOrElse(i) { 0f }
                val value = if (raw.isFinite()) raw.coerceAtLeast(0f) else 0f
                val diff = value - current[i]
                current[i] += diff * if (diff > 0f) attack else release
            }
            animatedAmplitudes.value = current.copyOf()
        }
    }

    val directions = remember {
        Array(RAY_COUNT) { i ->
            val angle = 2.0 * PI * i / RAY_COUNT
            Offset(cos(angle).toFloat(), sin(angle).toFloat())
        }
    }
    val lengths = remember { FloatArray(RAY_COUNT) }
    val levels = remember { FloatArray(RAY_COUNT) }
    val sorted = remember { FloatArray(RAY_COUNT) }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val beat = beatStrength.coerceIn(0f, 1f)
        // Match the logo's instantaneous radius, including its RMS scaling.
        val radius = size.minDimension * 0.155f * (1f + beat * LOGO_BEAT_SCALE) *
            (1f + rms.coerceIn(0f, 1f) * 0.025f)
        // Scale the base length only. Peaks can still extend beyond the viewport.
        val lengthScale = intensity * rayLength.toPx() * (1f + beat * 0.30f)
        val spectrum = animatedAmplitudes.value
        spectrum.copyInto(sorted)
        sorted.sort()
        // Suppress the broad spectral floor; retain peaks without normalizing them
        // to the maximum. Loud passages can still extend beyond the viewport.
        val floor = sorted[RAY_COUNT / 2] * 0.90f + RAY_DEAD_ZONE
        val rotation = ringAngle.floatValue
        val c = cos(rotation)
        val s = sin(rotation)
        // Leave a visible gap between bars even in a small window.
        val width = minOf(2f.dp.toPx(), radius * (2f * PI.toFloat() / RAY_COUNT) * 0.55f)

        for (i in 0 until RAY_COUNT) {
            val level = (spectrum[i] - floor).coerceAtLeast(0f)
            levels[i] = level
            // Soft-knee compression: preserve zero and ordering, lift weak rays
            // slightly and reduce strong peaks without imposing a maximum length.
            val compressed = level * ((1f + level / RAY_COMPRESSION_KNEE) * 0.5f)
                .pow(-RAY_COMPRESSION_STRENGTH)
            lengths[i] = compressed * lengthScale
        }

        // Four complete rings, identical radius and geometry, 90-degree offsets.
        // Low opacity avoids a white disc when the four layers overlap.
        for (ring in 0 until 4) {
            for (i in 0 until RAY_COUNT) {
                val length = lengths[i]
                if (length < 1f || width <= 0f) continue
                val dir = directions[(i + ring * (RAY_COUNT / 4)) % RAY_COUNT]
                val dx = dir.x * c - dir.y * s
                val dy = dir.x * s + dir.y * c
                val endRadius = radius + length
                val level = levels[i]
                val alpha = 0.6f + 0.14f * (level / (level + 0.15f))
                drawLine(
                    color = Color.White.copy(alpha = alpha * intensity),
                    start = Offset(center.x + dx * radius, center.y + dy * radius),
                    end = Offset(center.x + dx * endRadius, center.y + dy * endRadius),
                    strokeWidth = width,
                    cap = StrokeCap.Butt,
                    blendMode = androidx.compose.ui.graphics.BlendMode.Plus
                )
            }
        }
        drawCircle(
            color = Color.White.copy(alpha = 0.10f + beat * 0.08f),
            radius = radius,
            center = center,
            style = Stroke(width = 1f.dp.toPx())
        )
    }
}

// 中心 Logo
@Composable
private fun LogoLayer(
    beatStrength: Float,
    rms: Float,
    soundEnabled: Boolean,
    flashStrength: Float,
    onToggleSound: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestBeat = rememberUpdatedState(beatStrength)
    val latestRms = rememberUpdatedState(rms)
    val latestToggle = rememberUpdatedState(onToggleSound)
    Canvas(modifier = modifier.pointerInput(Unit) {
        detectTapGestures { position ->
            val radius = minOf(size.width, size.height) * 0.155f *
                (1f + latestBeat.value.coerceIn(0f, 1f) * LOGO_BEAT_SCALE) *
                (1f + latestRms.value.coerceIn(0f, 1f) * 0.025f)
            val dx = position.x - size.width / 2f
            val dy = position.y - size.height / 2f
            if (dx * dx + dy * dy <= radius * radius) latestToggle.value()
        }
    }) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val minSide = size.minDimension

        val beat = beatStrength.coerceIn(0f, 1f)
        val volume = rms.coerceIn(0f, 1f)

        val baseRadius = minSide * 0.155f

        // 节拍造成明显放大，音量提供轻微变化
        val beatScale = 1f + beat * LOGO_BEAT_SCALE
        val volumeScale = 1f + volume * 0.025f

        val radius = baseRadius * beatScale * volumeScale

        // 节拍扩散光环
        drawCircle(
            color = OsuPink.copy(
                alpha = 0.10f + beat * 0.28f
            ),
            radius = radius * (1.3f + beat * 0.10f),
            center = center,
            style = Stroke(
                width = 7f + beat * 4f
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

        // White flash follows the audible beat grid, independent of radius tween.
        val flash = flashStrength.coerceIn(0f, 1f)
        if (soundEnabled && flash > 0.005f) {
            drawCircle(Color.White.copy(alpha = 0.78f * flash), radius, center)
            drawCircle(
                color = Color.White.copy(alpha = 0.48f * flash),
                radius = radius * 1.07f,
                center = center,
                style = Stroke(width = 4f.dp.toPx() * flash)
            )
        }

        // 外边框
        drawCircle(
            color = Color.White.copy(
                alpha = if (soundEnabled) 1f else 0.75f + beat * 0.25f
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

@Composable
private fun FountainLayer(clock: androidx.compose.runtime.FloatState, intensity: Float) {
    var bank by remember { mutableStateOf<FountainBank?>(null) }
    LaunchedEffect(Unit) {
        bank = kotlinx.coroutines.withContext(Dispatchers.Default) { FountainBank }
    }
    val ready = bank ?: return
    Canvas(Modifier.fillMaxSize()) {
        // Sample the audio playhead on the existing ring clock, including after seeks.
        @Suppress("UNUSED_VARIABLE") val tick = clock.floatValue
        val width = size.width
        val height = size.height
        val unit = (size.minDimension / 440f).coerceIn(1f, 5f)
        // Keep recent tails alive across closely spaced Kiai entries.
        for (previous in 0..2) {
            val age = AudioPlayer.fountainAgeMs(previous)
            if (age < 0f || age >= FOUNTAIN_WINDOW_MS) break
            for (jet in ready.jets) {
                val frame = (age - jet.delay) / FountainBank.STEP
                if (frame < 0f) break
                val index = frame.toInt()
                val k = index * FountainBank.STRIDE
                val data = jet.frames
                if (k + FountainBank.STRIDE >= data.size) continue
                val fraction = frame - index
                fun sample(offset: Int): Float {
                    val a = data[k + offset]
                    return a + (data[k + offset + FountainBank.STRIDE] - a) * fraction
                }
                val x = sample(0) * width
                val y = height * (1f - sample(1))
                val tx = sample(2) * width
                val ty = height * (1f - sample(3))
                val alpha = (sample(4) * intensity).coerceIn(0f, 1f)
                val stroke = unit * jet.width
                val dot = kotlin.math.abs(y - ty) + kotlin.math.abs(x - tx) < stroke
                for (side in 0..1) {
                    val head = Offset(if (side == 0) x else width - x, y)
                    val tail = Offset(if (side == 0) tx else width - tx, ty)
                    for (layer in 0..2) {
                        val w = stroke * when (layer) { 0 -> 6f; 1 -> 3f; else -> 1f }
                        val opacity = when (layer) { 0 -> 0.055f; 1 -> 0.17f; else -> 0.95f }
                        val color = Color.White.copy(alpha = opacity * alpha)
                        if (dot) drawCircle(color, w / 2f, head)
                        else drawLine(color, tail, head, w, StrokeCap.Round)
                    }
                }
            }
        }
    }
}
