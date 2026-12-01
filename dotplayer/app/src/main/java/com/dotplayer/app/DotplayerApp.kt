package com.dotplayer.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.room.Room
import org.videolan.libvlc.LibVLC

open class DotplayerApp : Application() {
    val store by lazy {
        val database = Room.databaseBuilder(applicationContext, PlayerDatabase::class.java, "dotplayer.db").build()
        PlayerStore(applicationContext, database)
    }
    val library by lazy { AndroidLibrary(applicationContext) }
    val tmdb by lazy { TmdbClient(applicationContext) }
    // libVLC appends the platform's audio and display defaults to this list.
    val engine by lazy { LibVLC(applicationContext, arrayListOf("--no-video-title-show")) }

    @Composable
    open fun Catalog(model: PlayerViewModel) {
        CatalogScreen(model)
    }
}
