package com.dotplayer.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.room.Room
import com.dotplayer.catalog.DiagnosticLog
import org.videolan.libvlc.LibVLC
import java.io.File

open class DotplayerApp : Application() {
    val store by lazy {
        val database = Room.databaseBuilder(applicationContext, PlayerDatabase::class.java, "dotplayer.db").build()
        PlayerStore(applicationContext, database)
    }
    val library by lazy { AndroidLibrary(applicationContext) }
    val tmdb by lazy { TmdbClient(applicationContext) }
    internal val diagnostics by lazy { DiagnosticLog(File(filesDir, "diagnostics.log")) }
    // libVLC appends the platform's audio and display defaults to this list.
    val engine by lazy { LibVLC(applicationContext, arrayListOf("--no-video-title-show")) }
    internal val smb by lazy { AndroidSmb(diagnostics) { engine } }

    @Composable
    open fun Catalog(model: PlayerViewModel) {
        CatalogScreen(model)
    }
}
