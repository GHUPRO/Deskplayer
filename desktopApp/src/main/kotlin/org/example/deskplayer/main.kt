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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.ButtonDefaults.buttonColors
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.modifier.modifierLocalConsumer
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing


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
    MusicLibrary.loadMusic()
    Window(
        onCloseRequest = ::exitApplication,
        title = "Deskplayer",
        minSize = DpSize(200.dp, 200.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            OsuMenuVisual(
                modifier = Modifier.fillMaxSize(),
                amplitudes = AudioPlayer.spectrum.value,
                rms = AudioPlayer.audioRms.value,
                beatStrength = AudioPlayer.beatStrength.value
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().fillMaxHeight().align(Alignment.BottomCenter)) {
                val showList = maxHeight>= 500.dp
                val showButton = maxWidth >= 900.dp
                val showTime = maxWidth >= 700.dp
                Column(){
                    if (showList) {
                        Box(Modifier.fillMaxWidth().height(50.dp).align(Alignment.Start).background(Color.White)) {
                            CtList()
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
                    SongList()
                }
            }
        }
    }
}


@Composable
fun CtList() {
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var lastRoot by remember { mutableStateOf(OsuLazerSync.defaultRoot) }
    Row(modifier = Modifier.fillMaxWidth().height(50.dp).background(Color(0xFF20204B))) {

        Button(onClick = {
            changeSongListShown()
        },modifier = Modifier.height(50.dp).background(color = Color.Blue),colors = buttonColors(Color(0xFF00BCFF))) {
            Text("List")
        }
        Button(onClick = {
            MusicLibrary.loadMusic()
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
                            MusicLibrary.loadMusic()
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
        Text(status, color = Color.White, modifier = Modifier.weight(1f).padding(4.dp), maxLines = 2)
    }
}


fun changeSongListShown(){
    PlayerState.SongListShown = !PlayerState.SongListShown
}
@Composable
fun SongList() {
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
            items(MusicLibrary.musicList) { music ->
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp).height(50.dp).background(color = Color.Blue),colors = buttonColors(Color(0xFF00BCFF)),
                    onClick = {
                        AudioPlayer.play(music.path)
                        currentMusicName = music.name
                        currentMusicIndex =
                            MusicLibrary.musicList.indexOf(music)
                    }
                ) {
                    Text(
                        text = music.name,
                        color = Color.White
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


private fun playIndex(index: Int, songs: List<MusicFile>) {
    val music = songs.getOrNull(index) ?: return
    currentMusicIndex = index
    currentMusicName = music.name
    AudioPlayer.play(music.path)
}

fun upMusicPlay() {
    val songs = MusicLibrary.musicList.toList()
    if (songs.isEmpty()) return
    playIndex(Math.floorMod(currentMusicIndex - 1, songs.size), songs)
}
fun nextMusicPlay() {
    val songs = MusicLibrary.musicList.toList()
    if (songs.isEmpty()) return
    playIndex(Math.floorMod(currentMusicIndex + 1, songs.size), songs)
}
fun stillMusicPlay() {
    val songs = MusicLibrary.musicList.toList()
    if (songs.isEmpty()) return
    playIndex(currentMusicIndex.coerceIn(songs.indices), songs)
}
fun randomMusicPlay() {
    val songs = MusicLibrary.musicList.toList()
    if (songs.isEmpty()) return
    val current = currentMusicIndex.coerceIn(songs.indices)
    val next = if (songs.size == 1) 0 else
        (current + Random.nextInt(1, songs.size)) % songs.size
    playIndex(next, songs)
}

fun nextPlayMode(){
    modeIndex = (modeIndex + 1) % ModeList.size
    currentPlayMode = ModeList[(modeIndex) % ModeList.size]

}

@Composable
fun PlayerBar(showB: Boolean,showT: Boolean) {
    LaunchedEffect(Unit) {
        while (true) {
            AudioPlayer.updateProgress()
            delay(200.milliseconds)
        }
    }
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

        val selectedPath = MusicLibrary.musicList.getOrNull(currentMusicIndex)?.path
        LaunchedEffect(selectedPath) {
            cover = null
            cover = withContext(Dispatchers.IO) {
                selectedPath?.let { loadAlbumCover(it) }?.let { decodeCover(it) }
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
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(
                                if (isDragging) sliderProgress
                                else currentProgress
                            )
                            .fillMaxHeight()
                            .background(Color.Blue)
                    )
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
                    nextMusicPlay()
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


