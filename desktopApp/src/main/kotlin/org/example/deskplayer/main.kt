package org.example.deskplayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.Button
import androidx.compose.material.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.example.deskplayer.MusicLibrary.decodeCover
import org.example.deskplayer.MusicLibrary.loadAlbumCover
import org.example.deskplayer.PlayerState.ModeList
import org.example.deskplayer.PlayerState.currentDuration
import org.example.deskplayer.PlayerState.currentMusicIndex
import org.example.deskplayer.PlayerState.currentMusicName
import org.example.deskplayer.PlayerState.currentMusicPosition
import org.example.deskplayer.PlayerState.currentPlayMode
import org.example.deskplayer.PlayerState.currentProgress
import org.example.deskplayer.PlayerState.modeIndex
import kotlin.random.Random
import kotlinx.coroutines.launch
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.ButtonDefaults.buttonColors
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.modifier.modifierLocalConsumer


object PlayerState {
    var SongListShown by mutableStateOf(false)
    var currentMusicName by mutableStateOf("")
    var currentMusicIndex by mutableStateOf(0)
    var currentMusicPosition by AudioPlayer.currentPosition
    var currentDuration by AudioPlayer.duration
    var currentProgress by AudioPlayer.progress

    val ModeList = listOf(
        "顺序","单曲","随机"
    )
    var modeIndex by mutableStateOf(0)
    var currentPlayMode by mutableStateOf(ModeList[modeIndex])//顺序，单曲，随机
}

@OptIn(ExperimentalComposeUiApi::class)
fun main() = application {
    Window(
        onCloseRequest = { AudioPlayer.stop(); exitApplication() },
        title = "Deskplayer",
        minSize = DpSize(200.dp, 200.dp),
    ) {
        val syncState = remember { OsuSyncUiState() }
        val syncScope = rememberCoroutineScope()
        val listState = rememberLazyListState()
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
        Box(modifier = Modifier.fillMaxSize()) {
            PlayerVisual(listState)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().fillMaxHeight().align(Alignment.BottomCenter)) {
                val showList = maxHeight>= 500.dp
                val showButton = maxWidth >= 900.dp
                val showTime = maxWidth >= 700.dp
                Column(){
                    if (showList) {
                        Box(Modifier.fillMaxWidth().height(50.dp).align(Alignment.Start).background(Color.White)) {
                            CtList(syncState, syncScope)
                        }
                    }
                    Box(Modifier.fillMaxWidth().fillMaxHeight().weight(1f),contentAlignment = Alignment.BottomCenter) {
                        PlayerBar(showButton,showTime)
                    }
                }
                if (PlayerState.SongListShown){
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.4f))
                            .clickable {
                                PlayerState.SongListShown = false
                            }
                    )
                    SongList(listState)
                }
            }
        }
    }
}


// Plain cache updated only after successful composition. While scrolling, no
// high-frequency audio state is read by this composable.
private class VisualFrame(
    val amplitudes: FloatArray = FloatArray(200),
    val rms: Float = 0f,
    val beat: Float = 0f,
    val flash: Float = 0f
)

private class VisualFrameCache {
    var frame = VisualFrame()
}

@Composable
private fun PlayerVisual(listState: LazyListState) {
    val renderActive = !PlayerState.SongListShown || !listState.isScrollInProgress
    val playing = AudioPlayer.isPlaying.value
    val cache = remember { VisualFrameCache() }
    val frame = if (renderActive) {
        val latest = VisualFrame(
            AudioPlayer.spectrum.value,
            AudioPlayer.audioRms.value,
            AudioPlayer.beatStrength.value,
            AudioPlayer.logoFlash.value
        )
        SideEffect { cache.frame = latest }
        latest
    } else cache.frame

    OsuMenuVisual(
        modifier = Modifier.fillMaxSize().graphicsLayer(),
        amplitudes = frame.amplitudes,
        rms = frame.rms,
        beatStrength = frame.beat,
        isPlaying = playing,
        renderActive = renderActive,
        soundEnabled = AudioPlayer.logoSoundEnabled.value,
        flashStrength = if (playing && AudioPlayer.hasOsuTiming.value) frame.flash else 0f,
        onToggleSound = AudioPlayer::toggleLogoSound
    )
}

class OsuSyncUiState {
    val syncing = mutableStateOf(true)
    val status = mutableStateOf("")
    val lastRoot = mutableStateOf(OsuLazerSync.defaultRoot)
}

@Composable
fun CtList(syncState: OsuSyncUiState, scope: kotlinx.coroutines.CoroutineScope) {
    var syncing by syncState.syncing
    var status by syncState.status
    var lastRoot by syncState.lastRoot
    Row(modifier = Modifier.fillMaxWidth().height(50.dp).background(Color(0xFF20204B))) {

        Button(onClick = {
            changeSongListShown()
        },modifier = Modifier.height(50.dp).background(color = Color.Blue),colors = buttonColors(Color(0xFF00BCFF))) {
            Text("List")
        }
        Button(onClick = {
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
        }, enabled = !syncing, modifier = Modifier.height(50.dp),colors = buttonColors(Color(0xFF00BCFF))){
            Text("Reload")
        }
        Button(onClick = {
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
        }, enabled = !syncing, modifier = Modifier.height(50.dp), colors = buttonColors(Color(0xFF00BCFF))) {
            Text(if (syncing) "Sync..." else "osu! Sync")
        }
        LogoVolumeButton()
        Text(status, color = Color.White, modifier = Modifier.weight(1f).padding(4.dp), maxLines = 2)
    }
}


// Independent UI scope; changing volume does not recompose the player or list.
// A regular Popup with explicit constraints avoids Material DropdownMenu's
// intrinsic measurement of Slider's SubcomposeLayout.
@Composable
private fun LogoVolumeButton() {
    var expanded by remember { mutableStateOf(false) }
    val volume = AudioPlayer.logoSoundVolume.floatValue
    val percent = kotlin.math.round(volume * 100).toInt()
    val popupOffset = with(LocalDensity.current) { 50.dp.roundToPx() }
    Box {
        Button(
            onClick = { expanded = !expanded },
            modifier = Modifier.height(50.dp),
            colors = buttonColors(Color(0xFF00BCFF))
        ) {
            Text("音效 " + percent + "%")
        }
        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, popupOffset),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    modifier = Modifier.width(240.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF20204B),
                    contentColor = Color.White,
                    elevation = 8.dp
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("打击音效音量")
                        Slider(
                            value = volume,
                            onValueChange = AudioPlayer::setLogoSoundVolume,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF00BCFF),
                                activeTrackColor = Color(0xFF00BCFF),
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                            )
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("0%")
                            Text(percent.toString() + "%")
                            Text("100%")
                        }
                    }
                }
            }
        }
    }
}

fun changeSongListShown(){
    PlayerState.SongListShown = !PlayerState.SongListShown
}
@Composable
fun SongList(listState: LazyListState) {
    AnimatedVisibility(
        visible = PlayerState.SongListShown,
        enter = slideInHorizontally(
            animationSpec = tween(350, easing = FastOutSlowInEasing),
            initialOffsetX = { -it }
        ) + fadeIn(
            animationSpec = tween(350)
        ),
        exit = slideOutHorizontally(
            animationSpec = tween(300),
            targetOffsetX = { -it }
        ) + fadeOut(
            animationSpec = tween(300)
        )
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.4f)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFF5FDFF),
                            Color(0xFFD9FAFF),
                            Color(0xFF80DFFF),
                            Color(0xFF00BCFF)
                        )
                    )
                )
                .padding(10.dp)
        ) {
            itemsIndexed(
                items = MusicLibrary.musicList,
                key = { _, music -> music.path },
                contentType = { _, _ -> "song" }
            ) { index, music ->
                // Flat, fixed-height row: no elevation, ripple animation, or
                // extra Material Button layout per visible item.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .height(50.dp)
                        .background(Color(0xFF00BCFF))
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            role = androidx.compose.ui.semantics.Role.Button
                        ) {
                            val songs = MusicLibrary.musicList
                            val actualIndex = if (songs.getOrNull(index)?.path == music.path) index
                                else songs.indexOfFirst { it.path == music.path }
                            playMusicAt(actualIndex)
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = music.name,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}


fun formatTime(seconds: Long): String {
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60

    return "%02d:%02d".format(minutes, remainingSeconds)
}


private fun selectedMusicIndex(): Int =
    MusicLibrary.musicList.indexOfFirst { it.path == AudioPlayer.currentPath.value }

private fun playMusicAt(index: Int) {
    val music = MusicLibrary.musicList.getOrNull(index) ?: return
    currentMusicIndex = index
    currentMusicName = music.name
    AudioPlayer.play(music.path)
}

fun upMusicPlay() {
    val count = MusicLibrary.musicList.size
    if (count == 0) return
    val current = selectedMusicIndex()
    playMusicAt(if (current <= 0) count - 1 else current - 1)
}

fun nextMusicPlay() {
    val count = MusicLibrary.musicList.size
    if (count == 0) return
    playMusicAt((selectedMusicIndex() + 1) % count)
}

fun stillMusicPlay() {
    val current = selectedMusicIndex()
    playMusicAt(if (current >= 0) current else 0)
}

fun randomMusicPlay() {
    val count = MusicLibrary.musicList.size
    if (count == 0) return
    val current = selectedMusicIndex()
    if (count == 1 || current < 0) {
        playMusicAt(Random.nextInt(count))
        return
    }
    // Draw uniformly from all indices except the currently playing track.
    val candidate = Random.nextInt(count - 1)
    playMusicAt(if (candidate >= current) candidate + 1 else candidate)
}

private fun manualNextMusic() {
    if (currentPlayMode == "随机") randomMusicPlay() else nextMusicPlay()
}

fun nextPlayMode(){
    modeIndex = (modeIndex + 1) % ModeList.size
    currentPlayMode = ModeList[(modeIndex) % ModeList.size]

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
