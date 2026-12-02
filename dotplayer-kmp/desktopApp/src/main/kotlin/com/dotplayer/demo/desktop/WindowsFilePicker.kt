package com.dotplayer.demo.desktop

import com.dotplayer.demo.supportedMediaExtensions
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.io.File
import java.util.UUID

// FILEOPENDIALOGOPTIONS and interface slots from shobjidl_core.h.
private const val FOS_NOCHANGEDIR = 0x8
private const val FOS_PICKFOLDERS = 0x20
private const val FOS_FORCEFILESYSTEM = 0x40
private const val FOS_ALLOWMULTISELECT = 0x200
private const val FOS_DONTADDTORECENT = 0x02000000
private const val SIGDN_FILESYSPATH = 0x80058000
private const val HRESULT_CANCELLED = 0x800704C7
private const val CLSCTX_INPROC_SERVER = 1
private const val COINIT_APARTMENTTHREADED = 2
private const val COINIT_DISABLE_OLE1DDE = 4

private const val RELEASE = 2
private const val SHOW = 3
private const val SET_FILE_TYPES = 4
private const val SET_OPTIONS = 9
private const val GET_OPTIONS = 10
private const val SET_DEFAULT_FOLDER = 11
private const val SET_TITLE = 17
private const val SET_OK_BUTTON_LABEL = 18
private const val SET_CLIENT_GUID = 24
private const val GET_RESULTS = 27
private const val GET_DISPLAY_NAME = 5
private const val GET_COUNT = 7
private const val GET_ITEM_AT = 8

private val fileOpenClass = UUID.fromString("dc1c5a9c-e88a-4dde-a5a1-60f82a20aef7")
private val fileOpenInterface = UUID.fromString("d57c7288-d4ad-4768-be02-9d969532d960")
private val shellItemInterface = UUID.fromString("43826d1e-e718-42ee-bc55-a1e261c37bfe")

internal enum class WindowsPicker(
    val title: String,
    val confirm: String,
    val flags: Int,
    val filterLabel: String = "",
    val extensions: Set<String> = emptySet(),
) {
    Media("打开本地媒体", "打开", FOS_ALLOWMULTISELECT, "媒体文件", supportedMediaExtensions),
    Library("选择影音库目录", "添加所选文件夹", FOS_PICKFOLDERS or FOS_ALLOWMULTISELECT),
    Subtitle("加载外挂字幕", "加载", 0, "字幕文件", setOf("srt", "ass", "ssa", "vtt", "sub", "idx", "smi", "ttml")),
    TmdbConfig("导入 TMDB 默认配置", "导入", FOS_DONTADDTORECENT, "JSON 配置", setOf("json")),
}

internal suspend fun pickWindowsFiles(window: Window, mode: WindowsPicker, directory: File?, profile: File): List<File> {
    val active = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    val parent = active?.takeIf { generateSequence(it) { owned -> owned.owner }.any { it === window } } ?: window
    val owner = Native.getWindowPointer(parent)
    val namespace = "dotplayer.windows.picker.${mode.name}.${profile.toPath().toAbsolutePath().normalize()}"
    val clientId = UUID.nameUUIDFromBytes(namespace.toByteArray())
    return withContext(Dispatchers.IO) { showFileDialog(owner, mode, directory, clientId) }
}

private fun showFileDialog(owner: Pointer, mode: WindowsPicker, directory: File?, clientId: UUID): List<File> {
    val ole = Native.load("ole32", PickerOle32::class.java)
    checkResult(ole.CoInitializeEx(null, COINIT_APARTMENTTHREADED or COINIT_DISABLE_OLE1DDE), "CoInitializeEx")
    try {
        val pointer = PointerByReference()
        fileOpenClass.nativeGuid().use { clsid ->
            fileOpenInterface.nativeGuid().use { iid ->
                checkResult(ole.CoCreateInstance(clsid, null, CLSCTX_INPROC_SERVER, iid, pointer), "CoCreateInstance")
            }
        }
        return ComReference(pointer.value).use { dialog ->
            clientId.nativeGuid().use { dialog.checked(SET_CLIENT_GUID, it) }
            val options = IntByReference()
            dialog.checked(GET_OPTIONS, options)
            dialog.checked(SET_OPTIONS, options.value or FOS_FORCEFILESYSTEM or FOS_NOCHANGEDIR or mode.flags)
            dialog.checked(SET_TITLE, WString(mode.title))
            dialog.checked(SET_OK_BUTTON_LABEL, WString(mode.confirm))
            if (directory != null) setDefaultFolder(dialog, directory)

            val filter = if (mode.extensions.isEmpty()) null else FilterSpec(
                WString(mode.filterLabel), WString(mode.extensions.sorted().joinToString(";") { "*.$it" }),
            )
            if (filter != null) {
                filter.write()
                dialog.checked(SET_FILE_TYPES, 1, filter.pointer)
            }
            try {
                val result = dialog.call(SHOW, owner)
                if (result == HRESULT_CANCELLED.toInt()) return emptyList()
                checkResult(result, "IFileOpenDialog.Show")
                selectedFiles(dialog, ole)
            } finally {
                // Keep the strings and structure alive through the native modal call.
                java.lang.ref.Reference.reachabilityFence(filter)
            }
        }
    } finally {
        ole.CoUninitialize()
    }
}

private fun setDefaultFolder(dialog: ComReference, directory: File) {
    val shell = Native.load("shell32", PickerShell32::class.java)
    val item = PointerByReference()
    val result = shellItemInterface.nativeGuid().use {
        shell.SHCreateItemFromParsingName(WString(directory.absolutePath), null, it, item)
    }
    if (result >= 0) {
        // The Shell uses this location when the dialog has no previously saved folder.
        ComReference(item.value).use { dialog.call(SET_DEFAULT_FOLDER, item.value) }
    }
}

private fun selectedFiles(dialog: ComReference, ole: PickerOle32): List<File> =
    dialog.child(GET_RESULTS).use { items ->
        val count = IntByReference()
        items.checked(GET_COUNT, count)
        buildList {
            for (index in 0 until count.value) {
                items.child(GET_ITEM_AT, index).use { item ->
                    val path = PointerByReference()
                    item.checked(GET_DISPLAY_NAME, SIGDN_FILESYSPATH.toInt(), path)
                    try {
                        add(File(path.value.getWideString(0)))
                    } finally {
                        ole.CoTaskMemFree(path.value)
                    }
                }
            }
        }
    }

private class ComReference(private val pointer: Pointer) : AutoCloseable {
    fun call(slot: Int, vararg arguments: Any?): Int {
        val address = pointer.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE)
        return Function.getFunction(address, Function.ALT_CONVENTION).invokeInt(arrayOf(pointer, *arguments))
    }

    fun checked(slot: Int, vararg arguments: Any?) {
        checkResult(call(slot, *arguments), "COM method $slot")
    }

    fun child(slot: Int, vararg arguments: Any?): ComReference {
        val result = PointerByReference()
        checked(slot, *arguments, result)
        return ComReference(result.value)
    }

    override fun close() {
        call(RELEASE)
    }
}

private fun checkResult(result: Int, operation: String) {
    check(result >= 0) { "$operation failed (0x${result.toUInt().toString(16)})" }
}

private fun UUID.nativeGuid() = Memory(16).apply {
    setInt(0, (mostSignificantBits ushr 32).toInt())
    setShort(4, (mostSignificantBits ushr 16).toShort())
    setShort(6, mostSignificantBits.toShort())
    for (index in 0 until 8) setByte(8L + index, (leastSignificantBits ushr (56 - index * 8)).toByte())
}

@Structure.FieldOrder("name", "pattern")
internal class FilterSpec(@JvmField var name: WString, @JvmField var pattern: WString) : Structure()

internal interface PickerOle32 : StdCallLibrary {
    fun CoInitializeEx(reserved: Pointer?, flags: Int): Int
    fun CoCreateInstance(clsid: Pointer, outer: Pointer?, context: Int, iid: Pointer, result: PointerByReference): Int
    fun CoTaskMemFree(pointer: Pointer)
    fun CoUninitialize()
}

internal interface PickerShell32 : StdCallLibrary {
    fun SHCreateItemFromParsingName(path: WString, bindContext: Pointer?, iid: Pointer, result: PointerByReference): Int
}
