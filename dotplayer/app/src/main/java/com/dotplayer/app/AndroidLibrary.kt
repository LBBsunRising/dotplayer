package com.dotplayer.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class AndroidLibrary(private val context: Context) {
    private val resolver = context.contentResolver
    private val thumbnails = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val thumbnailSlots = Semaphore(3)
    private val videoCollection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val audioCollection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

    val changes = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        for (uri in listOf(videoCollection, audioCollection)) {
            runCatching { resolver.registerContentObserver(uri, true, observer) }
        }
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    fun permissions(kind: MediaKind): Array<String> {
        return when {
            Build.VERSION.SDK_INT < 33 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            kind == MediaKind.Audio -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            else -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
        }
    }

    fun access(kind: MediaKind): LibraryAccess {
        val requested = permissions(kind)
        fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        return when {
            granted(requested.first()) -> LibraryAccess.Full
            requested.size > 1 && granted(requested[1]) -> LibraryAccess.Partial
            else -> LibraryAccess.None
        }
    }

    fun clearThumbnails() = thumbnails.evictAll()

    suspend fun scan(): LibrarySnapshot = withContext(Dispatchers.IO) {
        LibrarySnapshot(readCollection(MediaKind.Video), readCollection(MediaKind.Audio))
    }

    private suspend fun readCollection(kind: MediaKind): List<MediaItem> {
        if (access(kind) == LibraryAccess.None) return emptyList()
        val scan = currentCoroutineContext()
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.DATE_ADDED,
        )
        val collections = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.getExternalVolumeNames(context).map { volume ->
                if (kind == MediaKind.Video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Audio.Media.getContentUri(volume)
            }
        } else listOf(if (kind == MediaKind.Video) videoCollection else audioCollection)

        return collections.flatMap { uri ->
            scan.ensureActive()
            try {
                resolver.query(uri, columns, null, null, null)?.use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            scan.ensureActive()
                            val title = cursor.text(MediaStore.MediaColumns.DISPLAY_NAME) ?: continue
                            if (title.isBlank()) continue
                            val id = ContentUris.withAppendedId(uri, cursor.number(MediaStore.MediaColumns._ID))
                            add(MediaItem(
                                id.toString(), title, kind, fileFormat(title),
                                cursor.number(MediaStore.MediaColumns.SIZE),
                                cursor.number(MediaStore.MediaColumns.DURATION),
                                cursor.number(MediaStore.MediaColumns.DATE_ADDED) * 1000,
                            ))
                        }
                    }
                }.orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            } catch (_: android.database.sqlite.SQLiteException) {
                emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        }.sortedByDescending { it.addedAt }
    }

    suspend fun describe(uri: Uri, mimeHint: String? = null): MediaItem? = withContext(Dispatchers.IO) {
        if (uri.scheme !in setOf("content", "file")) return@withContext null
        val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: mimeHint
        val nameAndSize = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.text(OpenableColumns.DISPLAY_NAME) to cursor.number(OpenableColumns.SIZE) else null
            }
        }.getOrNull()
        val title = nameAndSize?.first ?: uri.lastPathSegment?.substringAfterLast('/') ?: "本地媒体"
        val kind = mediaKind(mime, title) ?: return@withContext null
        MediaItem(uri.toString(), title, kind, fileFormat(title, mime), sizeBytes = nameAndSize?.second ?: 0)
    }

    fun retain(uri: Uri): Boolean = runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    fun releaseFolder(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    suspend fun folderFor(tree: Uri): MediaFolder? = withContext(Dispatchers.IO) {
        runCatching {
            val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val title = resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?: "已授权目录"
            MediaFolder(tree.toString(), title)
        }.getOrNull()
    }

    suspend fun browse(folder: MediaFolder): FolderSnapshot = withContext(Dispatchers.IO) {
        val tree = Uri.parse(folder.treeId)
        val result = runCatching {
            val folderDocumentId = if (folder.id == folder.treeId) DocumentsContract.getTreeDocumentId(tree)
            else DocumentsContract.getDocumentId(Uri.parse(folder.id))
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderDocumentId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val folders = mutableListOf<MediaFolder>()
            val media = mutableListOf<MediaItem>()
            resolver.query(children, cols, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val docId = cursor.text(DocumentsContract.Document.COLUMN_DOCUMENT_ID) ?: continue
                    val title = cursor.text(DocumentsContract.Document.COLUMN_DISPLAY_NAME) ?: continue
                    val mime = cursor.text(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val id = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        folders.add(MediaFolder(id, title, folder.treeId))
                    } else {
                        val kind = mediaKind(mime, title) ?: continue
                        media.add(MediaItem(id, title, kind, fileFormat(title, mime),
                            cursor.number(DocumentsContract.Document.COLUMN_SIZE),
                            addedAt = cursor.number(DocumentsContract.Document.COLUMN_LAST_MODIFIED)))
                    }
                }
            } ?: return@runCatching FolderSnapshot(error = "目录暂不可用，请检查存储设备。")
            FolderSnapshot(folders.sortedBy { it.title }, media.sortedBy { it.title })
        }
        result.getOrElse { FolderSnapshot(error = "无法访问此目录，请重新授权或连接存储设备。") }
    }

    suspend fun thumbnail(item: MediaItem): Bitmap? {
        if (item.isNetwork || item.isSmb || item.isSample || item.isDiscImage) return null
        thumbnails.get(item.id)?.let { return it }
        return thumbnailSlots.withPermit {
            withContext(Dispatchers.IO) {
                val bitmap = if (Build.VERSION.SDK_INT >= 29) {
                    runCatching { resolver.loadThumbnail(item.uri, Size(320, 180), null) }.getOrNull()
                } else if (item.kind == MediaKind.Video) {
                    runCatching {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context, item.uri)
                            val frame = if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                            else retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            frame?.let { if (it.width <= 320) it else Bitmap.createScaledBitmap(it, 320, (320f * it.height / it.width).toInt().coerceAtLeast(1), true) }
                        } finally {
                            retriever.release()
                        }
                    }.getOrNull()
                } else null
                bitmap?.also { thumbnails.put(item.id, it) }
            }
        }
    }
}

private fun Cursor.text(column: String): String? {
    val index = getColumnIndex(column)
    return if (index >= 0 && !isNull(index)) getString(index) else null
}

private fun Cursor.number(column: String): Long {
    val index = getColumnIndex(column)
    return if (index >= 0 && !isNull(index)) getLong(index) else 0
}
