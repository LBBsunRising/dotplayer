package com.dotplayer.app

import android.net.Uri
import com.dotplayer.catalog.DiagnosticEvent
import com.dotplayer.catalog.DiagnosticLog
import com.dotplayer.demo.SmbLocation
import com.dotplayer.demo.SmbLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.interfaces.IMedia
import kotlin.coroutines.resume

internal fun SmbLocation.mediaUri(): Uri = Uri.Builder()
    .scheme("smb").encodedAuthority(authority).appendPath(share)
    .apply { folders.forEach(::appendPath) }.build()

internal fun Uri.smbLocation(): SmbLocation? {
    if (scheme != "smb" || userInfo != null || query != null || fragment != null) return null
    if (pathSegments.any { '/' in it || '\\' in it }) return null
    return SmbLocation.parse("${encodedAuthority.orEmpty()}/${pathSegments.joinToString("/")}")
}

internal fun Media.applySmbLogin(login: SmbLogin?) {
    if (login == null) return
    val domain = login.account.substringBefore('\\', "")
    val user = login.account.substringAfter('\\')
    if (domain.isNotEmpty()) addOption(":smb-domain=$domain")
    addOption(":smb-user=$user")
    addOption(":smb-pwd=${login.password}")
}

internal class AndroidSmb(private val log: DiagnosticLog, private val engine: () -> LibVLC) {
    suspend fun browse(location: SmbLocation, login: SmbLogin?): FolderSnapshot = withContext(Dispatchers.IO) {
        val uri = location.mediaUri()
        val source = Media(engine(), uri)
        try {
            source.applySmbLogin(login)
            val parsed = withTimeoutOrNull(9_000L) {
                suspendCancellableCoroutine { continuation ->
                    source.setEventListener { event ->
                        if (event.type == IMedia.Event.ParsedChanged && continuation.isActive) {
                            continuation.resume(event.parsedStatus == IMedia.ParsedStatus.Done)
                        }
                    }
                    if (!source.parseAsync(IMedia.Parse.ParseNetwork, 8_000) && continuation.isActive) {
                        continuation.resume(false)
                    }
                }
            }
            if (parsed != true) {
                log.record(DiagnosticEvent.SMB_READ, if (parsed == null) -2 else -1)
                return@withContext FolderSnapshot(error = "无法读取 SMB 目录，请检查共享地址、网络和账号。")
            }
            val children = mutableListOf<MediaFolder>()
            val files = mutableListOf<MediaItem>()
            val items = source.subItems()
            try {
                for (index in 0 until items.count) {
                    ensureActive()
                    val item = items.getMediaAt(index)
                    try {
                        val child = item.uri.lastPathSegment?.let(location::child) ?: continue
                        val title = child.title
                        val id = child.mediaUri().toString()
                        if (item.type == IMedia.Type.Directory) {
                            children.add(MediaFolder(id, title))
                        } else {
                            val kind = mediaKind(null, title) ?: continue
                            files.add(MediaItem(id, title, kind, fileFormat(title)))
                        }
                    } finally {
                        item.release()
                    }
                }
            } finally {
                items.release()
            }
            FolderSnapshot(children, files)
        } finally {
            source.setEventListener(null)
            source.release()
        }
    }
}
