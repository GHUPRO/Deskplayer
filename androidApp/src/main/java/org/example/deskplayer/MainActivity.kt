package org.example.deskplayer

import android.content.*
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var renderPlayer by mutableStateOf(false)
    private var started = false
    private fun refresh() {
        renderPlayer = started && getSystemService(PowerManager::class.java).isInteractive
        AudioPlayer.visualsEnabled = renderPlayer
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(navy).safeDrawingPadding()) {
                    if (renderPlayer) PlayerScreen()
                }
            }
        }
    }
    override fun onStart() {
        super.onStart()
        started = true
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screen, filter)
        refresh()
    }
    override fun onStop() {
        started = false
        refresh()
        unregisterReceiver(screen)
        super.onStop()
    }
}

private val navy = Color(0xFF20204B)
private val cyan = Color(0xFF00BCFF)

@Composable
private fun Control(label: String, action: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = action, modifier = modifier, colors = ButtonDefaults.buttonColors(cyan, contentColor = navy),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        Text(label, fontSize = 13.sp, maxLines = 1)
    }
}

private const val IDLE_TIMEOUT_MS = 10_000L

@Composable
private fun PlayerScreen() {
    val list = rememberLazyListState()
    val view = remember { LibraryViewState() }
    var sync by remember { mutableStateOf(false) }
    var volumeOpen by remember { mutableStateOf(false) }
    val shown = PlayerState.SongListShown
    var visible by remember { mutableStateOf(true) }
    var touching by remember { mutableStateOf(false) }
    var interactions by remember { mutableIntStateOf(0) }
    val keepVisible = shown || sync || volumeOpen || MusicLibrary.musicList.isEmpty() ||
        AudioPlayer.playbackError.value.isNotBlank()

    LaunchedEffect(keepVisible, touching, interactions, visible) {
        if (keepVisible) visible = true
        else if (visible && !touching) {
            delay(IDLE_TIMEOUT_MS)
            if (!touching) visible = false
        }
    }
    BackHandler(shown) { PlayerState.SongListShown = false }
    BackHandler(volumeOpen) { volumeOpen = false }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        // Observe before sliders/buttons consume events. Count even taps shorter than a frame.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            try {
                while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) {
                    // Wait for the last finger to lift.
                }
            } finally {
                touching = false
                interactions++
            }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val rayScale = (minOf(maxWidth, maxHeight).value / 540f).coerceIn(0.60f, 0.90f)
            CompositionLocalProvider(LocalRayLengthScale provides rayScale) { PlayerVisual(list) }
        }
        androidx.compose.animation.AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            TopBar(onSync = { sync = true }, onVolume = { volumeOpen = true })
        }
        androidx.compose.animation.AnimatedVisibility(visible, modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(), exit = fadeOut()) { Controls() }
        if (!visible || volumeOpen) {
            // A wake-up tap must not toggle the logo sound or activate a fading control.
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = if (volumeOpen) "关闭音效设置" else "显示播放控件"
            ) {
                volumeOpen = false
                visible = true
            })
        }
        if (volumeOpen) VolumePanel()
        androidx.compose.animation.AnimatedVisibility(visible = shown,
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable { PlayerState.SongListShown = false })
        }
        LibraryPanel(shown) { SongList(list, view, shown) }
        if (sync) SyncDialog { sync = false }
    }
}

@Composable
private fun TopBar(onSync: () -> Unit, onVolume: () -> Unit) {
    val button = Modifier.size(width = 100.dp, height = 48.dp)
    val percent = kotlin.math.round(AudioPlayer.logoSoundVolume.floatValue * 100).toInt()
    Row(Modifier.fillMaxWidth().height(56.dp).background(navy).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Control("列表", ::changeSongListShown, button)
        Control("同步", onSync, button)
        Control("音效 $percent%", onVolume, button)
        Text(AudioPlayer.playbackError.value.ifBlank {
            if (MusicLibrary.musicList.isEmpty()) "点击同步，从电脑接收曲库"
            else "${MusicLibrary.musicList.size} 首"
        }, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun VolumePanel() {
    Surface(Modifier.padding(top = 56.dp, start = 8.dp).width(312.dp),
        color = navy, contentColor = Color.White, elevation = 8.dp) {
        Column(Modifier.padding(16.dp)) {
            Text("打击音效音量")
            Slider(AudioPlayer.logoSoundVolume.floatValue, AudioPlayer::setLogoSoundVolume,
                colors = SliderDefaults.colors(thumbColor = cyan, activeTrackColor = cyan,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0%")
                Text("100%")
            }
        }
    }
}

@Composable
private fun Controls() {
    val song = MusicLibrary.musicList.getOrNull(PlayerState.currentMusicIndex)
    val art by produceState<ImageBitmap?>(null, song) {
        value = null
        if (song != null) value = withContext(Dispatchers.IO) { MusicLibrary.cover(song) }
    }
    Row(Modifier.fillMaxWidth().background(Color(0xFFD9FAFF)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(54.dp).background(navy), contentAlignment = Alignment.Center) {
            val image = art
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text("♫", color = cyan, fontSize = 24.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(PlayerState.currentMusicName.ifBlank { "DeskPlayer" }, color = navy, maxLines = 1,
                fontSize = 14.sp, overflow = TextOverflow.Ellipsis)
            Timeline()
        }
        Control("上一首", ::upMusicPlay)
        Control(if (AudioPlayer.isPlaying.value) "暂停" else "播放", PlayerPlatform::toggle)
        Control("下一首", ::manualNextMusic)
        Control(PlayerState.currentPlayMode, ::nextPlayMode)
    }
}

@Composable
private fun Timeline() {
    var scrub by remember(AudioPlayer.currentPath.value) { mutableStateOf<Float?>(null) }
    Row(Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(AudioPlayer.currentPosition.value), color = navy, fontSize = 11.sp)
        Slider(scrub ?: AudioPlayer.progress.value, { scrub = it }, Modifier.weight(1f),
            onValueChangeFinished = { scrub?.let(AudioPlayer::seekTo); scrub = null },
            colors = SliderDefaults.colors(thumbColor = cyan, activeTrackColor = cyan))
        Text(formatTime(AudioPlayer.duration.value), color = navy, fontSize = 11.sp)
    }
}

@Composable
private fun SyncDialog(close: () -> Unit) {
    var host by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var current by remember { mutableStateOf<SyncSession?>(null) }
    val active = current
    DisposableEffect(active) { onDispose { active?.cancel() } }
    AlertDialog(onDismissRequest = close, title = { Text("从桌面同步") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (active == null) {
                    Text("连接同一局域网，打开电脑端的「同步」。", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(host, { host = it.trim() }, Modifier.weight(1f),
                            label = { Text("电脑 IPv4") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                        OutlinedTextField(pin, { pin = it.trim().lowercase() }, Modifier.weight(1f),
                            label = { Text("配对码") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                    }
                } else {
                    Text(active.status)
                    active.prompt?.let { Text(it.message, Modifier.padding(top = 8.dp)) }
                }
            }
        },
        confirmButton = {
            if (active == null) TextButton(onClick = {
                val address = host
                val token = pin
                current = SyncSession().also { it.start { MusicLibrary.sync(this, address, token) } }
            }) { Text("连接") }
            else active.prompt?.let { TextButton(onClick = it.accept) { Text("确认同步") } }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } })
}
