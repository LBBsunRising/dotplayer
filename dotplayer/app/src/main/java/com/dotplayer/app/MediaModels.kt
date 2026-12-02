package com.dotplayer.app

import android.net.Uri
import java.util.Locale

enum class Page(val title: String, val glyph: String) {
    Home("首页", "home"), Library("媒体库", "movie"), Folders("文件夹", "folder"), Settings("设置", "settings"),
}

enum class ThemeMode(val title: String) { System("跟随系统"), Dark("深色"), Light("浅色") }
enum class MediaKind { Video, Audio }
enum class LibraryTab(val title: String) { Video("视频"), Audio("音乐"), Folders("文件夹"), Playlists("列表") }
enum class MediaSort(val title: String) { Recent("最近添加"), Title("文件名"), Duration("时长"), Size("文件大小") }
enum class AspectMode(val title: String) { Fit("适应画面"), Crop("裁剪填满"), Stretch("拉伸填满"), Wide("16:9"), Standard("4:3") }
enum class DecodeMode(val title: String) { Auto("自动"), Hardware("硬件解码"), Software("软件解码") }
enum class RepeatMode(val title: String) { Off("关闭"), One("单曲循环"), All("列表循环") }
enum class LibraryAccess { Full, Partial, None }

data class PlayerSettings(
    val theme: ThemeMode = ThemeMode.Dark,
    val resume: Boolean = true,
    val autoHide: Boolean = true,
    val background: Boolean = true,
    val pip: Boolean = true,
    val gestures: Boolean = true,
    val autoNext: Boolean = true,
    val decode: DecodeMode = DecodeMode.Auto,
    val rate: Float = 1f,
    val encoding: String = "UTF-8",
    val subtitleSize: Int = 16,
    val diagnostics: Boolean = false,
)

data class MediaItem(
    val id: String,
    val title: String,
    val kind: MediaKind,
    val format: String = "",
    val sizeBytes: Long = 0,
    val lengthMs: Long = 0,
    val addedAt: Long = 0,
    val quality: String = "",
    val artwork: Int = 0,
) {
    val uri: Uri get() = Uri.parse(id)
    val isNetwork: Boolean get() = uri.scheme in streamSchemes
    val isSmb: Boolean get() = uri.scheme == "smb"
    val isSample: Boolean get() = id == sampleId
    val isDiscImage: Boolean get() = format == "ISO"
    val info: String
        get() = listOf(format, quality, formatSize(sizeBytes)).filter(String::isNotBlank).joinToString(" · ")
}

data class MediaFolder(val id: String, val title: String, val treeId: String = id)
data class LibrarySnapshot(val videos: List<MediaItem> = emptyList(), val audio: List<MediaItem> = emptyList())
data class FolderSnapshot(val children: List<MediaFolder> = emptyList(), val media: List<MediaItem> = emptyList(), val error: String? = null)
data class Chapter(val index: Int, val title: String, val timeMs: Long)

val streamSchemes = setOf("http", "https", "rtsp", "rtsps", "rtmp", "rtmps")
val isoMimeTypes = setOf("application/x-iso9660-image", "application/x-iso-image", "application/x-cd-image")
const val sampleId = "android.resource://${BuildConfig.APPLICATION_ID}/raw/mountain_preview"
val sampleMedia = MediaItem(sampleId, "雾海之上", MediaKind.Video, "MP4", lengthMs = 8_000, quality = "480p", artwork = R.drawable.mist)
val speedOptions = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f)

fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes >= 1L shl 30 -> "%.1f GB".format(Locale.ROOT, bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(Locale.ROOT, bytes / (1L shl 20).toDouble())
    else -> "%.0f KB".format(Locale.ROOT, bytes / 1024.0)
}

fun timeText(milliseconds: Long, forceHours: Boolean = false): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    return if (hours > 0 || forceHours) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds % 60)
    else "%d:%02d".format(Locale.ROOT, minutes, seconds % 60)
}

fun fileFormat(name: String, mime: String? = null): String =
    if (mime in isoMimeTypes) "ISO" else name.substringAfterLast('.', "").take(12).uppercase(Locale.ROOT)

fun mediaKind(mime: String?, name: String): MediaKind? {
    val format = fileFormat(name, mime)
    return when {
        format == "ISO" -> MediaKind.Video
        mime?.startsWith("video/") == true -> MediaKind.Video
        mime?.startsWith("audio/") == true -> MediaKind.Audio
        format in setOf("MP4", "MKV", "MOV", "AVI", "WEBM", "M4V", "MPEG", "MPG", "TS", "M2TS", "VOB", "ASF", "FLV", "WMV", "3GP") ->
            MediaKind.Video
        format in setOf("AAC", "M4A", "MP3", "FLAC", "WAV", "ALAC", "OPUS", "OGG", "WMA", "APE", "AIF", "AIFF", "MKA") ->
            MediaKind.Audio
        else -> null
    }
}

fun parseStream(input: String): Uri? {
    val value = input.trim()
    if (value.length !in 8..4096 || value.any(Char::isISOControl) || value.any(Char::isWhitespace)) return null
    val uri = Uri.parse(value).normalizeScheme()
    return uri.takeIf { it.scheme in streamSchemes && !it.host.isNullOrBlank() && (it.port == -1 || it.port in 1..65535) }
}
