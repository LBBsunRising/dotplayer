package com.dotplayer.app

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[PlayerViewModel::class.java] }
    private var bound = false
    private var visible = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val owner = (binder as? PlaybackService.LocalBinder)?.playbackService ?: return
            if (visible) owner.onUiVisible()
            model.bind(owner)
        }

        override fun onServiceDisconnected(name: ComponentName?) = model.disconnect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        bound = bindService(Intent(this, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val playback = model.playback
            val media = playback.media
            val inPlayer = media != null && (model.viewingPlayer || model.pip)
            val dark = inPlayer || when (model.settings.theme) {
                ThemeMode.Dark -> true
                ThemeMode.Light -> false
                ThemeMode.System -> isSystemInDarkTheme()
            }
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            SideEffect {
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
                if (inPlayer && playback.playing && !model.pip) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            LaunchedEffect(inPlayer, model.pip) {
                if (inPlayer) {
                    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                    if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }
            val orientation = LocalConfiguration.current.orientation
            LaunchedEffect(inPlayer, media?.id, playback.width, playback.height, playback.playing, model.settings.pip, orientation) {
                if (Build.VERSION.SDK_INT >= 26 && supportsPip()) setPictureInPictureParams(pipParams(inPlayer))
            }
            CinemaTheme(dark) {
                if (inPlayer) {
                    PlayerScreen(media, model, ::togglePlayerOrientation, supportsPip() && model.settings.pip, ::openPip)
                } else {
                    (application as DotplayerApp).Catalog(model)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        when (intent.action) {
            PlaybackService.ShowPlayer -> model.revealPlayer()
            Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" }?.let { model.openLocal(it, intent.type) }
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        model.service?.onUiVisible()
        model.refresh()
        model.refreshFilmWallIfIdle()
    }

    override fun onStop() {
        visible = false
        if (!isChangingConfigurations) {
            val inPip = Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode
            model.service?.onUiHidden(inPip)
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    private fun togglePlayerOrientation() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun supportsPip() = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun openPip() {
        if (Build.VERSION.SDK_INT >= 26 && supportsPip() && model.settings.pip) {
            val opened = runCatching { enterPictureInPictureMode(pipParams(model.viewingPlayer)) }.getOrDefault(false)
            if (!opened) model.notice("此时无法进入画中画。")
        }
    }

    @RequiresApi(26)
    private fun pipParams(inPlayer: Boolean): PictureInPictureParams {
        val state = model.playback
        val ratio = state.width.toDouble() / state.height
        val aspect = if (ratio in 0.42..2.38) Rational(state.width, state.height) else Rational(16, 9)
        val label = if (state.playing) "暂停" else "播放"
        val action = PendingIntent.getService(this, 7,
            Intent(this, PlaybackService::class.java).setAction(PlaybackService.PlayPause),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = if (state.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        return PictureInPictureParams.Builder().setAspectRatio(aspect)
            .setActions(listOf(RemoteAction(Icon.createWithResource(this, icon), label, label, action)))
            .apply {
                if (inPlayer) {
                    val source = Rect()
                    if (window.decorView.getGlobalVisibleRect(source) && !source.isEmpty) setSourceRectHint(source)
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    setAutoEnterEnabled(inPlayer && state.playing && model.settings.pip && state.media?.kind == MediaKind.Video)
                    setSeamlessResizeEnabled(true)
                }
            }.build()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 &&
            model.viewingPlayer && model.playback.playing && model.playback.media?.kind == MediaKind.Video) openPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        model.updatePipMode(isInPictureInPictureMode)
        if (isInPictureInPictureMode) model.service?.onUiVisible()
    }
}
