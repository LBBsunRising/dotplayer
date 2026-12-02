package com.dotplayer.demo

import com.dotplayer.demo.resources.Res
import kotlinx.coroutines.runBlocking

internal actual fun loadLanguageRows(): String =
    runBlocking { Res.readBytes("files/standard-languages.txt").decodeToString() }
