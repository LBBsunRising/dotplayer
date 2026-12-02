package com.dotplayer.demo

import com.dotplayer.demo.resources.Res

enum class LicenseDocument(val title: String, private val file: String) {
    Project("dotplayer · MIT", "LICENSE-dotplayer-MIT.txt"),
    LibVlc("libVLC · LGPL 2.1", "LICENSE-libVLC-LGPL-2.1.txt"),
    WindowsVlc("VLC Windows 发行包 · GPL 2", "LICENSE-VLC-GPL-2.0.txt"),
    Inter("Inter · SIL Open Font License 1.1", "LICENSE-inter.txt"),
    MaterialSymbols("Material Symbols · Apache 2.0", "LICENSE-material-symbols.txt"),
    ;

    suspend fun text(): String = Res.readBytes("files/licenses/$file").decodeToString()
}
