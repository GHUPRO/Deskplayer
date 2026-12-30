package org.example.deskplayer

import android.app.*
import android.graphics.Bitmap
import android.graphics.Color
import android.widget.RemoteViews
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.flow.collectLatest
import android.content.*
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import kotlinx.coroutines.*
import androidx.compose.runtime.snapshotFlow

class PlayerApp : Application() {
    companion object { lateinit var instance: PlayerApp }
    override fun onCreate() {
        super.onCreate()
        instance = this
        AudioPlayer.visualsEnabled = false
        kotlin.concurrent.thread {
            runCatching { MusicLibrary.reload() }.onFailure { AudioPlayer.playbackError.value = "曲库读取失败" }
        }
    }
}

internal object PlayerPlatform {
    fun audioFile(path: String) = MusicLibrary.musicList.first { it.path == path }.audio
    private val main = Handler(Looper.getMainLooper())
    fun onMain(block: () -> Unit) { main.post(block) }
    var service: PlaybackService? = null
    fun preparePlayback(): Boolean {
        if (service == null) {
            val context = PlayerApp.instance
            context.startForegroundService(Intent(context, PlaybackService::class.java))
        } else if (service?.focus() != true) return false
        return true
    }
    fun toggle() {
        if (AudioPlayer.currentPath.value.isEmpty() || AudioPlayer.playbackError.value.isNotBlank()) {
            playMusicAt(PlayerState.currentMusicIndex)
        } else if (AudioPlayer.isPlaying.value || preparePlayback()) AudioPlayer.togglePlay()
    }
}

class PlaybackService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var session: MediaSession
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val wake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DeskPlayer:Audio")
            .apply { setReferenceCounted(false) }
    }
    private fun pause() { if (AudioPlayer.isPlaying.value) AudioPlayer.togglePlay() }
    private val request by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    }
    fun focus(): Boolean = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    override fun onCreate() {
        super.onCreate()
        PlayerPlatform.service = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("music", "音乐播放", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "DeskPlayer")
        session.setSessionActivity(openPlayer)
        session.setCallback(object : MediaSession.Callback() {
            override fun onPause() = pause()
            override fun onPlay() { if (!AudioPlayer.isPlaying.value) PlayerPlatform.toggle() }
            override fun onSkipToNext() = manualNextMusic()
            override fun onSkipToPrevious() = upMusicPlay()
            override fun onSeekTo(pos: Long) {
                val duration = AudioPlayer.duration.value
                if (duration > 0) AudioPlayer.seekTo(pos / (duration * 1000f))
            }
            override fun onStop() { stopSelf() }
        })
        session.isActive = true
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(noisy, filter)
        startForeground(42, notification())
        val granted = focus()

        scope.launch {
            snapshotFlow {
                Triple(AudioPlayer.isPlaying.value, AudioPlayer.duration.value,
                    PlayerState.currentPlayMode to AudioPlayer.logoSoundEnabled.value)
            }.collect { (playing, _, _) ->
                    if (playing && !granted && !focus()) { pause(); return@collect }
                    if (playing && !wake.isHeld) wake.acquire()
                    if (!playing && wake.isHeld) wake.release()
                    publish(manager)
                }
        }
        scope.launch {
            snapshotFlow { MusicLibrary.musicList.getOrNull(PlayerState.currentMusicIndex) }
                .collectLatest { song ->
                    val map = song?.osuBeatmap
                    card = Card(map?.title?.takeIf { it.isNotBlank() } ?: song?.name ?: "DeskPlayer",
                        map?.artist?.takeIf { it.isNotBlank() } ?: "DeskPlayer")
                    publish(manager)
                    if (song == null) return@collectLatest
                    val art = withContext(Dispatchers.IO) {
                        MusicLibrary.cover(song)?.asAndroidBitmap()?.let {
                            val ratio = minOf(1f, 192f / maxOf(it.width, it.height))
                            Bitmap.createScaledBitmap(it, (it.width * ratio).toInt().coerceAtLeast(1),
                                (it.height * ratio).toInt().coerceAtLeast(1), true)
                        }
                    } ?: return@collectLatest
                    card = card.copy(art = art, color = themeColor(art))
                    publish(manager)
                }
        }
        scope.launch {
            snapshotFlow { AudioPlayer.currentPosition.value to AudioPlayer.isPlaying.value }.collect { (sec, playing) ->
                val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
                session.setPlaybackState(PlaybackState.Builder().setActions(actions).setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    sec * 1000L, if (playing) 1f else 0f).build())
            }
        }
    }

    private data class Card(val title: String = "DeskPlayer", val artist: String = "DeskPlayer",
        val art: Bitmap? = null, val color: Int = 0xFF20204B.toInt())
    private var card = Card()
    private val openPlayer by lazy {
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE)
    }

    private fun themeColor(art: Bitmap): Int {
        val sample = Bitmap.createScaledBitmap(art, 32, 32, true)
        val pixels = IntArray(1024)
        sample.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        var r = 0
        var g = 0
        var b = 0
        var weight = 0
        for (pixel in pixels) {
            val a = Color.alpha(pixel)
            r += Color.red(pixel) * a
            g += Color.green(pixel) * a
            b += Color.blue(pixel) * a
            weight += a
        }
        if (weight == 0) return 0xFF20204B.toInt()
        val hsv = FloatArray(3)
        Color.RGBToHSV(r / weight, g / weight, b / weight, hsv)
        hsv[2] = hsv[2].coerceIn(0.18f, 0.36f)
        return Color.HSVToColor(hsv)
    }

    private fun publish(manager: NotificationManager) {
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, card.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, card.artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, AudioPlayer.duration.value * 1000L)
        card.art?.let { metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(metadata.build())
        manager.notify(42, notification())
    }

    private fun notification(): Notification {
        fun command(key: String) = PendingIntent.getService(this, 0,
            Intent(this, PlaybackService::class.java).setAction(key), PendingIntent.FLAG_IMMUTABLE)
        val playing = AudioPlayer.isPlaying.value
        val icon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val label = if (playing) "暂停" else "播放"
        val builder = Notification.Builder(this, "music")
            .setSmallIcon(R.drawable.ic_dp_status)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setColor(card.color).setColorized(true)
            .setContentTitle(card.title).setContentText(card.artist)
            .setContentIntent(openPlayer).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return builder.setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
                .addAction(android.R.drawable.ic_media_previous, "上一首", command("prev"))
                .addAction(icon, label, command("toggle"))
                .addAction(android.R.drawable.ic_media_next, "下一首", command("next")).build()
        }
        // SystemUI owns the outer card. Both content layouts remain transparent.
        fun content(layout: Int, expanded: Boolean) = RemoteViews(packageName, layout).apply {
            setTextViewText(R.id.player_title, card.title)
            setTextViewText(R.id.player_artist, card.artist)
            val art = card.art
            if (art != null) setImageViewBitmap(R.id.player_art, art)
            else setImageViewResource(R.id.player_art, R.drawable.deskplayer_art)
            setImageViewResource(R.id.player_toggle, if (playing) R.drawable.ic_dp_pause else R.drawable.ic_dp_play)
            setContentDescription(R.id.player_toggle, label)
            setOnClickPendingIntent(R.id.player_card, openPlayer)
            setOnClickPendingIntent(R.id.player_prev, command("prev"))
            setOnClickPendingIntent(R.id.player_toggle, command("toggle"))
            setOnClickPendingIntent(R.id.player_next, command("next"))
            if (expanded) {
                val mode = PlayerState.currentPlayMode
                val beat = AudioPlayer.logoSoundEnabled.value
                setImageViewResource(R.id.player_mode, when (mode) {
                    "随机" -> R.drawable.ic_dp_shuffle
                    "单曲" -> R.drawable.ic_dp_repeat
                    else -> R.drawable.ic_dp_order
                })
                setContentDescription(R.id.player_mode, "播放模式：$mode，点击切换")
                setImageViewResource(R.id.player_beat, if (beat) R.drawable.ic_dp_beat else R.drawable.ic_dp_silent)
                setContentDescription(R.id.player_beat, if (beat) "关闭节拍音效" else "开启节拍音效")
                setOnClickPendingIntent(R.id.player_mode, command("mode"))
                setOnClickPendingIntent(R.id.player_beat, command("beat"))
                setOnClickPendingIntent(R.id.player_stop, command("stop"))
            }
        }
        return builder.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(content(R.layout.notification_player, false))
            .setCustomBigContentView(content(R.layout.notification_player_expanded, true))
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "mode" -> nextPlayMode()
            "beat" -> AudioPlayer.toggleLogoSound()
            "prev" -> upMusicPlay()
            "next" -> manualNextMusic()
            "toggle" -> PlayerPlatform.toggle()
            "stop" -> stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?) = null
    override fun onDestroy() {
        PlayerPlatform.service = null
        scope.cancel()
        unregisterReceiver(noisy)
        audio.abandonAudioFocusRequest(request)
        session.release()
        if (wake.isHeld) wake.release()
        AudioPlayer.stop()
        AudioPlayer.currentPath.value = ""
        super.onDestroy()
    }
}
