package org.example.deskplayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.OutlinedTextField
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


// Plain cache updated only after successful composition. While scrolling, no
// high-frequency audio state is read by this composable.
private class VisualFrame(
    val amplitudes: FloatArray = FloatArray(200),
    val rms: Float = 0f,
    val beat: Float = 0f,
    val rotationBoost: Float = 0f,
    val sideFlash: Float = 0f,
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
            AudioPlayer.rotationBoost.value,
            AudioPlayer.sideFlash.value,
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
        rotationBoost = frame.rotationBoost,
        sideFlash = frame.sideFlash,
        paused = AudioPlayer.pauseRequested.value,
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
        Text(AudioPlayer.playbackError.value.ifBlank { status }, color = Color.White, modifier = Modifier.weight(1f).padding(4.dp), maxLines = 2)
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
private enum class SongGrouping(val label: String) {
    ALL("全部歌曲"), ARTIST("艺术家"), INITIAL("曲名"), BPM("BPM"), ORIGIN("导入来源")
}

// Keep the user's selection alive while the list is outside composition.
private class LibraryViewState {
    var grouping by mutableStateOf(SongGrouping.ALL)
    var descending by mutableStateOf(emptySet<SongGrouping>())

    fun select(option: SongGrouping, reverse: Boolean? = null) {
        grouping = option
        if (reverse != null) descending = if (reverse) descending + option else descending - option
    }
}

private fun MusicFile.bpm() = osuBeatmap?.timing?.firstOrNull()?.let { 60000.0 / it.beatLengthMs }

private fun MusicFile.songTitle() = osuBeatmap?.title?.takeIf { it.isNotBlank() } ?: name

private fun songGroups(
    songs: List<MusicFile>, grouping: SongGrouping, query: String, descending: Boolean = false
): Map<String, List<MusicFile>> {
    val term = query.trim()
    val matches = if (term.isEmpty()) songs else songs.filter {
        it.songTitle().contains(term, ignoreCase = true)
    }
    if (matches.isEmpty()) return emptyMap()
    if (grouping == SongGrouping.ALL) return mapOf("" to matches)
    val ordered = when (grouping) {
        SongGrouping.BPM -> {
            val order = if (descending) reverseOrder<Double>() else naturalOrder<Double>()
            matches.sortedWith(compareBy(nullsLast(order)) { it.bpm() })
        }
        SongGrouping.INITIAL -> {
            val order = compareBy<MusicFile> { it.songTitle().trimStart().lowercase() }
            matches.sortedWith(if (descending) order.reversed() else order)
        }
        else -> matches
    }
    val groups = ordered.groupBy { song ->
        when (grouping) {
            SongGrouping.ARTIST -> song.osuBeatmap?.artist?.trim().orEmpty().ifBlank { "未知艺术家" }
            SongGrouping.INITIAL -> song.songTitle().trimStart().firstOrNull()
                ?.takeIf { it.isLetterOrDigit() }?.uppercase() ?: "#"
            SongGrouping.BPM -> song.bpm()?.let { bpm ->
                when (bpm) {
                    in 0.0..<100.0 -> "0–99 BPM"
                    in 100.0..<140.0 -> "100–139 BPM"
                    in 140.0..<180.0 -> "140–179 BPM"
                    else -> "180 BPM 及以上"
                }
            } ?: "未知 BPM"
            SongGrouping.ORIGIN -> if (song.osuBeatmap == null) "本地音乐" else "osu!lazer"
            SongGrouping.ALL -> ""
        }
    }
    // groupBy preserves numeric BPM order and the full title order within each initial.
    if (grouping == SongGrouping.BPM || grouping == SongGrouping.INITIAL) return groups
    val order = compareBy<String> { it.lowercase() }.thenBy { it }
    return groups.toSortedMap(if (descending) order.reversed() else order)
}

@Composable
private fun LibraryPanel(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
        exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut()
    ) { content() }
}

// LazyColumn counts each non-empty group heading as a separate row.
private fun songRowIndex(groups: Map<String, List<MusicFile>>, path: String): Int {
    if (path.isEmpty()) return -1
    var row = 0
    for ((label, tracks) in groups) {
        if (label.isNotEmpty()) row++
        val index = tracks.indexOfFirst { it.path == path }
        if (index >= 0) return row + index
        row += tracks.size
    }
    return -1
}

@Composable
private fun SongList(listState: LazyListState, view: LibraryViewState, shown: Boolean) {
    val currentPath = AudioPlayer.currentPath.value
    var panelOpen by remember { mutableStateOf(false) }
    val grouping = view.grouping
    val descending = grouping in view.descending
    var query by remember { mutableStateOf("") }
    val songs = MusicLibrary.musicList.toList()
    val groups = remember(songs, grouping, query, descending) {
        songGroups(songs, grouping, query, descending)
    }
    val scope = rememberCoroutineScope()
    fun resetScroll() {
        scope.launch { listState.scrollToItem(0) }
    }
    BoxWithConstraints(Modifier.fillMaxHeight()) {
        // Locate only on open or initial library load. Playback changes update the
        // highlight without pulling the user away from a search or manual scroll.
        val centerOffset = with(LocalDensity.current) {
            ((maxHeight - 20.dp - 48.dp - 56.dp) / 2).roundToPx().coerceAtLeast(0)
        }
        LaunchedEffect(shown, songs.isNotEmpty()) {
            if (shown) {
                val row = songRowIndex(groups, currentPath)
                if (row >= 0) listState.scrollToItem(row, -centerOffset)
            }
        }
        val listWidth = maxWidth * 0.4f
        val panelWidth = minOf(240.dp, maxWidth * 0.55f)
        Row(Modifier.fillMaxHeight()) {
            Column(
                Modifier.fillMaxHeight().width(listWidth)
                    .background(Brush.verticalGradient(listOf(
                        Color(0xFFF5FDFF), Color(0xFFD9FAFF), Color(0xFF80DFFF), Color(0xFF00BCFF)
                    )))
                    .padding(10.dp)
            ) {
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (groups.isEmpty()) {
                        item { Text(if (query.isBlank()) "暂无歌曲" else "没有匹配的歌曲") }
                    }
                    groups.forEach { (label, tracks) ->
                        if (label.isNotEmpty()) {
                            item(key = "group:$label", contentType = "heading") {
                                Text("$label · ${tracks.size}", color = Color(0xFF20204B),
                                    modifier = Modifier.padding(vertical = 8.dp))
                            }
                        }
                        items(tracks, key = { it.path }, contentType = { "song" }) { music ->
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp).height(50.dp)
                                    .background(if (music.path == currentPath) Color(0xFF005B89) else Color(0xFF00BCFF))
                                    .clickable(interactionSource = null, indication = null,
                                        role = androidx.compose.ui.semantics.Role.Button) {
                                        // Visible positions change with grouping and search.
                                        playMusicAt(MusicLibrary.musicList.indexOfFirst { it.path == music.path })
                                    }.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(music.name, color = Color.White, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Button(
                    onClick = { panelOpen = !panelOpen },
                    modifier = Modifier.align(Alignment.End),
                    colors = buttonColors(Color(0xFF20204B), contentColor = Color.White)
                ) {
                    Text(if (panelOpen) "收起" else if (query.isNotBlank()) "搜索中" else "分类",
                        maxLines = 1)
                }
            }
            LibraryPanel(visible = panelOpen) {
                Column(Modifier.width(panelWidth).fillMaxHeight().background(Color(0xFF20204B))
                    .padding(10.dp)) {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(SongGrouping.entries) { option ->
                            val selected = grouping == option
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (selected) Color(0xFF007DA8) else Color.Transparent),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(option.label, color = Color.White,
                                    modifier = Modifier.weight(1f).clickable {
                                        view.select(option)
                                        resetScroll()
                                    }.padding(horizontal = 6.dp, vertical = 14.dp))
                                if (option == SongGrouping.ARTIST || option == SongGrouping.INITIAL ||
                                    option == SongGrouping.BPM) {
                                    for (reverse in listOf(false, true)) {
                                        val label = if (option == SongGrouping.BPM) {
                                            if (reverse) "高→低" else "低→高"
                                        } else if (reverse) "Z–A" else "A–Z"
                                        val active = selected && descending == reverse
                                        Button(
                                            onClick = {
                                                view.select(option, reverse)
                                                resetScroll()
                                            },
                                            modifier = Modifier.width(minOf(68.dp, (panelWidth - 20.dp) * 0.32f)).padding(horizontal = 2.dp),
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp),
                                            colors = buttonColors(
                                                if (active) Color(0xFFD9FAFF) else Color(0xFF393966),
                                                contentColor = if (active) Color(0xFF20204B) else Color.White
                                            )
                                        ) { Text(if (panelWidth >= 204.dp) label else if (reverse) "↓" else "↑", maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; resetScroll() },
                        modifier = Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(4.dp)),
                        placeholder = { Text("搜索曲名") },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                Text("×", Modifier.clickable { query = ""; resetScroll() }.padding(10.dp))
                            }
                        }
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
