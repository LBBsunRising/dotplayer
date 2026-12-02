package com.dotplayer.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

class PlaybackService : Service() {
    inner class LocalBinder : Binder() {
        val playbackService: PlaybackService get() = this@PlaybackService
    }

    private val binder = LocalBinder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app: DotplayerApp get() = application as DotplayerApp
    lateinit var controller: PlaybackController
        private set
    private lateinit var session: MediaSessionCompat
    private lateinit var audioManager: AudioManager
    private lateinit var notifications: NotificationManager
    private var foreground = false
    private var hasAudioFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var timeout: Job? = null

    private val deviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pausePlayback()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> controller.pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> controller.duck(true)
            AudioManager.AUDIOFOCUS_GAIN -> controller.duck(false)
        }
    }

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        notifications = getSystemService(NotificationManager::class.java)
        controller = PlaybackController(app, scope, ::notice)
        session = MediaSessionCompat(this, "dotplayer").apply {
            setSessionActivity(openAppIntent())
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = resumePlayback()
                override fun onPause() = pausePlayback()
                override fun onStop() = endPlayback()
                override fun onSeekTo(pos: Long) = this@PlaybackService.controller.seek(pos)
                override fun onSkipToNext() = skip(1)
                override fun onSkipToPrevious() = skip(-1)
                override fun onFastForward() = this@PlaybackService.controller.seek(this@PlaybackService.controller.position.value + 10_000)
                override fun onRewind() = this@PlaybackService.controller.seek(this@PlaybackService.controller.position.value - 10_000)
            })
        }
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(NotificationChannel(Channel, "媒体播放", NotificationManager.IMPORTANCE_LOW))
        }
        ContextCompat.registerReceiver(
            this, deviceReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            app.store.settings.collect {
                controller.settings = it
                app.diagnostics.enabled = it.diagnostics
            }
        }
        scope.launch {
            val saved = app.store.loadQueue()
            if (controller.state.value.queue.isEmpty()) controller.restoreQueue(saved)
        }
        scope.launch { controller.state.collect(::onStateChanged) }
        scope.launch { controller.position.sample(1000).collect { updatePlaybackState(controller.state.value, it) } }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            StartSession -> if (!foreground && !promote()) stopSelf(startId)
            PlayPause -> togglePlayback()
            Previous -> skip(-1)
            Next -> skip(1)
            Stop -> endPlayback()
        }
        return START_NOT_STICKY
    }

    fun play(items: List<MediaItem>, index: Int) {
        if (items.getOrNull(index) == null) return
        if (ensurePlayback()) controller.open(items, index)
    }

    fun choose(item: MediaItem) {
        if (ensurePlayback()) controller.chooseItem(item)
    }

    fun skip(offset: Int) {
        val current = controller.state.value
        val index = current.queue.indexOfFirst { it.id == current.media?.id }
        if (index >= 0 && current.queue.getOrNull(index + offset) != null && ensurePlayback()) controller.changeItem(offset)
    }

    fun togglePlayback() {
        val status = controller.state.value.status
        if (status == PlaybackStatus.Playing || status == PlaybackStatus.Opening) pausePlayback()
        else resumePlayback()
    }

    private fun resumePlayback() {
        if (controller.state.value.media != null && ensurePlayback()) controller.play()
    }

    fun pausePlayback() {
        controller.pause()
        abandonFocus()
    }

    fun endPlayback() {
        controller.stop()
        abandonFocus()
        finishForeground()
    }

    fun onUiHidden(inPip: Boolean) {
        controller.setVideoEnabled(inPip)
        if (!inPip && !controller.settings.background) pausePlayback()
    }

    fun onUiVisible() = controller.setVideoEnabled(true)

    private fun ensurePlayback(): Boolean {
        if (!foreground) {
            val started = runCatching {
                ContextCompat.startForegroundService(this, Intent(this, PlaybackService::class.java).setAction(StartSession))
                promote()
            }.getOrDefault(false)
            if (!started) {
                notice("无法启动播放，请在 dotplayer 中重试。")
                return false
            }
        }
        if (!requestFocus()) {
            notice("音频正在被其他应用使用。")
            if (controller.state.value.media == null) finishForeground()
            return false
        }
        return true
    }

    private fun promote(): Boolean {
        return runCatching {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
            ServiceCompat.startForeground(this, NotificationId, notification(controller.state.value), type)
            foreground = true
        }.isSuccess
    }

    private fun finishForeground() {
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        timeout?.cancel()
        stopSelf()
    }

    @SuppressLint("NotificationPermission")
    private fun onStateChanged(state: PlaybackState) {
        session.isActive = state.media != null
        val item = state.media
        session.setMetadata(if (item == null) null else MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, item.title)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, state.duration)
            .build())
        updatePlaybackState(state, controller.position.value)
        // MediaStyle notifications associated with a media session are exempt from POST_NOTIFICATIONS.
        if (foreground) notifications.notify(NotificationId, notification(state))

        timeout?.cancel()
        if (state.status in setOf(PlaybackStatus.Paused, PlaybackStatus.Ended, PlaybackStatus.Error)) {
            if (state.status != PlaybackStatus.Paused) abandonFocus()
            timeout = scope.launch {
                delay(5 * 60 * 1000L)
                if (controller.state.value.status != PlaybackStatus.Playing) {
                    abandonFocus()
                    finishForeground()
                }
            }
        }
    }

    private fun updatePlaybackState(state: PlaybackState, position: Long) {
        val status = when (state.status) {
            PlaybackStatus.Idle, PlaybackStatus.Ended -> PlaybackStateCompat.STATE_STOPPED
            PlaybackStatus.Opening -> PlaybackStateCompat.STATE_BUFFERING
            PlaybackStatus.Playing -> if (state.buffered < 100f) PlaybackStateCompat.STATE_BUFFERING else PlaybackStateCompat.STATE_PLAYING
            PlaybackStatus.Paused -> PlaybackStateCompat.STATE_PAUSED
            PlaybackStatus.Error -> PlaybackStateCompat.STATE_ERROR
        }
        val actions = PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_STOP or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD or (if (state.seekable) PlaybackStateCompat.ACTION_SEEK_TO else 0L)
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(status, position, if (state.playing) state.rate else 0f, SystemClock.elapsedRealtime())
                .build(),
        )
    }

    private fun notification(state: PlaybackState): Notification {
        val playing = state.playing || state.status == PlaybackStatus.Opening
        return NotificationCompat.Builder(this, Channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(state.media?.title ?: "dotplayer")
            .setContentText(if (state.media == null || state.status == PlaybackStatus.Opening) "准备播放" else "dotplayer")
            .setContentIntent(openAppIntent())
            .setDeleteIntent(actionIntent(Stop))
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, "上一项", actionIntent(Previous))
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "暂停" else "播放", actionIntent(PlayPause))
            .addAction(android.R.drawable.ic_media_next, "下一项", actionIntent(Next))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "结束播放", actionIntent(Stop))
            .setStyle(MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).setAction(ShowPlayer), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionIntent(action: String) = PendingIntent.getService(
        this, 0, Intent(this, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        if (hasAudioFocus) return true
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setOnAudioFocusChangeListener(focusListener)
                .build().also { focusRequest = it }
            audioManager.requestAudioFocus(request)
        } else audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (hasAudioFocus) controller.duck(false)
        return hasAudioFocus
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!hasAudioFocus) return
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let(audioManager::abandonAudioFocusRequest)
        else audioManager.abandonAudioFocus(focusListener)
        hasAudioFocus = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!controller.settings.background) endPlayback()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        unregisterReceiver(deviceReceiver)
        controller.stop()
        abandonFocus()
        session.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val NotificationId = 21
        private const val Channel = "dotplayer-playback"
        private const val StartSession = "com.dotplayer.app.START_SESSION"
        private const val Previous = "com.dotplayer.app.PREVIOUS"
        private const val Next = "com.dotplayer.app.NEXT"
        private const val Stop = "com.dotplayer.app.STOP"
        const val PlayPause = "com.dotplayer.app.PLAY_PAUSE"
        const val ShowPlayer = "com.dotplayer.app.SHOW_PLAYER"
    }
}
