package org.example.deskplayer

import android.app.*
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
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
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
            snapshotFlow { Triple(AudioPlayer.isPlaying.value, PlayerState.currentMusicName, AudioPlayer.duration.value) }
                .collect { (playing, title, duration) ->
                    if (playing && !granted && !focus()) { pause(); return@collect }
                    if (playing && !wake.isHeld) wake.acquire()
                    if (!playing && wake.isHeld) wake.release()
                    session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, duration * 1000).build())
                    manager.notify(42, notification())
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

    private fun notification(): Notification {
        fun action(key: String, icon: Int, label: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, 0, Intent(this, PlaybackService::class.java).setAction(key),
                PendingIntent.FLAG_IMMUTABLE)).build()
        return Notification.Builder(this, "music")
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1,2))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(PlayerState.currentMusicName.ifEmpty { "DeskPlayer" })
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .addAction(action("prev", android.R.drawable.ic_media_previous, "上一首"))
            .addAction(if (AudioPlayer.isPlaying.value) action("toggle", android.R.drawable.ic_media_pause, "暂停")
                else action("toggle", android.R.drawable.ic_media_play, "播放"))
            .addAction(action("next", android.R.drawable.ic_media_next, "下一首"))
            .addAction(action("stop", android.R.drawable.ic_menu_close_clear_cancel, "退出"))
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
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
