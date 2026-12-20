package org.example.deskplayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import javax.imageio.ImageIO
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.example.deskplayer.MusicLibrary.decodeCover
import org.example.deskplayer.MusicLibrary.loadAlbumCover
import org.example.deskplayer.PlayerState.currentDuration
import org.example.deskplayer.PlayerState.currentMusicIndex
import org.example.deskplayer.PlayerState.currentMusicName
import org.example.deskplayer.PlayerState.currentMusicPosition
import org.example.deskplayer.PlayerState.currentPlayMode
import kotlinx.coroutines.launch
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.ButtonDefaults.buttonColors


// Mouse movement only updates the clock. Avoid recomposition for every pointer sample.
internal class DesktopIdle {
    var visible by mutableStateOf(true)
    var pressed by mutableStateOf(false)
    private var lastInput = System.nanoTime()

    fun wake() {
        lastInput = System.nanoTime()
        visible = true
    }

    suspend fun awaitIdle() {
        wake()
        while (true) {
            val remaining = IDLE_TIMEOUT_MS - (System.nanoTime() - lastInput) / 1_000_000L
            if (remaining <= 0L) break
            delay(remaining)
        }
        if (!pressed) visible = false
    }
}

@OptIn(ExperimentalComposeUiApi::class)
fun main() = application {
    val windowState = androidx.compose.ui.window.v2.rememberWindowState()
    val idle = remember { DesktopIdle() }
    Window(
        onPreviewKeyEvent = { idle.wake(); false },
        state = windowState,
        onCloseRequest = { AudioPlayer.stop(); exitApplication() },
        title = "DeskPlayer",
        icon = remember {
            val url = requireNotNull(PlayerState::class.java.getResource("/DeskPlayer.png"))
            BitmapPainter(ImageIO.read(url).toComposeImageBitmap())
        },
        minSize = DpSize(200.dp, 200.dp),
    ) {
        val syncState = remember { OsuSyncUiState() }
        val syncScope = rememberCoroutineScope()
        val listState = rememberLazyListState()
        val libraryView = remember { LibraryViewState() }
        LaunchedEffect(Unit) {
            syncState.syncing.value = true
            try {
                MusicLibrary.reloadMusic()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                syncState.status.value = "读取音乐库失败：" + (e.message ?: e.javaClass.simpleName)
            } finally {
                syncState.syncing.value = false
            }
        }
        DesktopSyncDialog(syncState)
        val keepVisible = !PlayerState.autoHide || PlayerState.SongListShown || idle.pressed ||
            syncState.syncing.value || syncState.lanSession.value != null || syncState.toolbar.panel != null ||
            MusicLibrary.musicList.isEmpty() || AudioPlayer.playbackError.value.isNotBlank()
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focused) {
            idle.pressed = false
            if (focused) idle.wake()
        }
        LaunchedEffect(keepVisible, idle.visible) {
            if (keepVisible) idle.wake()
            if (!keepVisible && idle.visible) idle.awaitIdle()
        }
        Box(modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    idle.pressed = event.changes.any { it.pressed }
                    if (event.type != PointerEventType.Exit) idle.wake()
                }
            }
        }) {
            val visual = windowState.isInitialized && !windowState.isMinimized
            SideEffect { AudioPlayer.visualsEnabled = visual }
            if (visual) PlayerVisual(listState)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().fillMaxHeight().align(Alignment.BottomCenter)) {
                val showList = maxHeight>= 500.dp
                val showButton = maxWidth >= 900.dp
                val showTime = maxWidth >= 700.dp
                androidx.compose.animation.AnimatedVisibility(visible = idle.visible,
                    enter = fadeIn(), exit = fadeOut()) {
                    Column(Modifier.fillMaxSize()) {
                        if (showList) CtList(syncState, syncScope)
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                            PlayerBar(showButton, showTime)
                        }
                    }
                }
                val listShown = PlayerState.SongListShown
                AnimatedVisibility(visible = listShown, enter = fadeIn(), exit = fadeOut()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.4f))
                            .clickable {
                                PlayerState.SongListShown = false
                            }
                    )
                }
                LibraryPanel(visible = listShown) {
                    SongList(listState, libraryView, listShown)
                }
            }
        }
    }
}


class OsuSyncUiState {
    internal val toolbar = ToolbarState()
    internal val lanSession = mutableStateOf<SyncSession?>(null)
    val syncing = mutableStateOf(true)
    val status = mutableStateOf("")
    val lastRoot = mutableStateOf(OsuLazerSync.defaultRoot)
}

@Composable
fun CtList(syncState: OsuSyncUiState, scope: kotlinx.coroutines.CoroutineScope) {
    var syncing by syncState.syncing
    var status by syncState.status
    var lastRoot by syncState.lastRoot
    PlayerToolbar(syncState.toolbar, AudioPlayer.playbackError.value.ifBlank { status }) {
        ToolButton("刷新", enabled = !syncing) {
            syncing = true
            scope.launch {
                try {
                    MusicLibrary.reloadMusic()
                    status = "音乐库已刷新"
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status = "刷新失败：" + (e.message ?: e.javaClass.simpleName)
                } finally {
                    syncing = false
                }
            }
        }
        ToolButton(if (syncing) "同步中…" else "osu! Sync", enabled = !syncing) {
            val chooser = JFileChooser(lastRoot).apply {
                dialogTitle = "选择 osu!lazer 数据目录（请先关闭 lazer）"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                selectedFile = lastRoot
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                lastRoot = chooser.selectedFile
                if (JOptionPane.showConfirmDialog(null,
                        "请确认 osu!lazer 已关闭。歌曲将复制到 Music/OsuLazer。",
                        "osu!lazer 同步", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                    val root = lastRoot
                    syncing = true
                    status = "正在读取谱面并同步..."
                    scope.launch {
                        try {
                            val report = withContext(Dispatchers.IO) { OsuLazerSync.sync(root) }
                            MusicLibrary.reloadMusic()
                            status = report.toString()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            status = "同步失败：" + (e.message ?: e.javaClass.simpleName)
                        } catch (e: LinkageError) {
                            status = "Realm JNI 加载失败：" + (e.message ?: e.javaClass.simpleName)
                        } finally {
                            syncing = false
                        }
                    }
                }
            }
        }
        ToolButton("同步", enabled = !syncing) { syncState.lanSession.value = SyncSession() }
    }
}


@Composable
fun PlayerBar(showB: Boolean,showT: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(12.dp).padding(bottom = 30.dp)
        ,horizontalArrangement = Arrangement.Center
        , verticalAlignment = Alignment.Bottom
    ) {

        // 1. 专辑图片
        var cover by remember {
            mutableStateOf<ImageBitmap?>(null)
        }

        val coverPath = AudioPlayer.currentPath.value.ifEmpty {
            MusicLibrary.musicList.getOrNull(currentMusicIndex)?.path.orEmpty()
        }
        LaunchedEffect(coverPath) {
            cover = null
            if (coverPath.isNotEmpty()) {
                cover = withContext(Dispatchers.IO) {
                    loadAlbumCover(coverPath)?.let { decodeCover(it) }
                }
            }
        }

        Box(
            modifier = Modifier
                .size(200.dp)
                .background(Color.LightGray).align(Alignment.Bottom),
            contentAlignment = Alignment.BottomCenter
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover!!,
                    contentDescription = "专辑封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Text("暂无封面")
            }
        }



        // 2. 进度条区域
        var isDragging by remember { mutableStateOf(false) }
        var sliderProgress by remember { mutableFloatStateOf(0f) }
        if (showT) {
            Spacer(modifier = Modifier.width(20.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(currentMusicName, color = Color.White)


                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {

                    Text(
                        formatTime(
                            if (isDragging)
                                (sliderProgress * currentDuration).toLong()
                            else currentMusicPosition
                        ),
                        color = Color.White
                    )
                    Text(formatTime(currentDuration), color = Color.White)
                }

                // 进度条背景
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(Color.LightGray)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val x = (offset.x / size.width)
                                    .coerceIn(0f, 1f)

                                sliderProgress = x
                                AudioPlayer.seekTo(x)
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    isDragging = true
                                    sliderProgress = (
                                            offset.x / size.width
                                            ).coerceIn(0f, 1f)
                                },
                                onDrag = { change, _ ->
                                    change.consume()

                                    sliderProgress = (
                                            change.position.x / size.width
                                            ).coerceIn(0f, 1f)
                                },
                                onDragEnd = {
                                    AudioPlayer.seekTo(sliderProgress)
                                    isDragging = false
                                },
                                onDragCancel = {
                                    isDragging = false
                                }
                            )
                        }
                ) {
                    PlaybackProgressFill(isDragging, sliderProgress)
                }
            }
            Spacer(modifier = Modifier.width(20.dp))
        }




        // 3. 控制键
        if (showB){
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = {
                    upMusicPlay()
                }, modifier = Modifier.background(Color(0xFFD9FAFF)),colors = buttonColors(Color(0xFF00BCFF))) {
                    Text("上一首")
                }

                Button(onClick = {
                    AudioPlayer.togglePlay()
                }, modifier = Modifier.background(Color(0xFFD9FAFF)),colors = buttonColors(Color(0xFF00BCFF))) {
                    Text("播放")
                }

                Button(onClick = {
                    manualNextMusic()
                }, modifier = Modifier.background(Color(0xFFD9FAFF)),colors = buttonColors(Color(0xFF00BCFF))) {
                    Text("下一首")
                }

                Button(onClick = {
                    nextPlayMode()
                }, modifier = Modifier.background(Color(0xFFD9FAFF)),colors = buttonColors(Color(0xFF00BCFF))) {
                    Text("模式$currentPlayMode")
                }
            }
        }

    }
}



// Scope frequent progress reads to the small fill, not the entire player bar.
@Composable
private fun PlaybackProgressFill(dragging: Boolean, sliderProgress: Float) {
    val fraction = if (dragging) sliderProgress else AudioPlayer.progress.value
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Color.Blue))
}
