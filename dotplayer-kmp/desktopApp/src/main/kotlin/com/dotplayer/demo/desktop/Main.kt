package com.dotplayer.demo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.dotplayer.catalog.tmdbReadToken
import com.dotplayer.catalog.DiagnosticEvent
import com.dotplayer.demo.*
import com.dotplayer.demo.resources.Res
import com.dotplayer.demo.resources.dotplayer_logo
import com.dotplayer.demo.resources.about_dotplayer
import com.dotplayer.demo.resources.diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import javax.swing.SwingUtilities
import javax.swing.TransferHandler

fun main(args: Array<String>) {
    val sample by lazy {
        Files.createTempFile("dotplayer-mountain-", ".mp4").toFile().apply {
            deleteOnExit()
            writeBytes(runBlocking { Res.readBytes("files/mountain_preview.mp4") })
        }
    }
    val screen = Toolkit.getDefaultToolkit().screenSize
    application {
        val store = remember { DesktopStore() }
        val state = remember { DemoState().also(store::restore) }
        val scope = rememberCoroutineScope()
        val catalog = remember { DesktopCatalog(scope, state, store) }
        val player = remember { DesktopDemoPlayer({ sample }, store) }
        val playback = remember { DesktopPlayback(state, player, store, catalog::persist) }
        var dialog by remember { mutableStateOf<DesktopDialog?>(null) }
        var issue by remember { mutableStateOf<String?>(null) }
        var pickingFile by remember { mutableStateOf(false) }
        val windowState = rememberWindowState(
            width = (screen.width - 94).coerceIn(710, 1400).dp,
            height = (screen.height - 98).coerceIn(520, 900).dp,
            position = WindowPosition(Alignment.Center),
        )
        val toggleFullScreen = {
            windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                WindowPlacement.Floating
            } else {
                WindowPlacement.Fullscreen
            }
        }
        val openFiles: (List<File>) -> Unit = { files ->
            val clips = files.mapNotNull(::localClip)
            if (clips.isNotEmpty()) playback.play(clips, 0)
            else state.message = "请选择可播放的媒体文件。"
        }
        LaunchedEffect(catalog, player) {
            prepareTrackLanguages()
            catalog.refresh()
            if (args.isNotEmpty()) openFiles(args.map(::File))
        }
        LaunchedEffect(state.favorites.toList()) { catalog.updateFavorites() }
        LaunchedEffect(state.currentClip) {
            if (state.currentClip == null && windowState.placement == WindowPlacement.Fullscreen) toggleFullScreen()
        }
        DisposableEffect(player) { onDispose { player.close() } }
        Window(
            title = "dotplayer",
            icon = painterResource(Res.drawable.dotplayer_logo),
            state = windowState,
            onCloseRequest = {
                playback.checkpoint()
                catalog.persist()
                exitApplication()
            },
            onPreviewKeyEvent = { event ->
                val playing = state.currentClip != null
                if (event.type != KeyEventType.KeyDown || dialog != null || issue != null || pickingFile) false
                else when {
                    event.key == Key.Escape && windowState.placement == WindowPlacement.Fullscreen -> {
                        toggleFullScreen()
                        true
                    }
                    event.key == Key.Escape && state.canGoBack() -> {
                        if (playing) playback.leave() else state.back(player)
                        true
                    }
                    event.key == Key.F11 && playing -> { toggleFullScreen(); true }
                    event.key == Key.Spacebar && playing -> { player.toggle(); true }
                    else -> false
                }
            },
        ) {
            fun pick(mode: WindowsPicker, selected: (List<File>) -> Unit) {
                if (pickingFile) return
                pickingFile = true
                scope.launch {
                    val files = try {
                        val localDirectory = store.roots.lastOrNull { it.smbLocation() == null }
                        pickWindowsFiles(window, mode, localDirectory, store.directory)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: RuntimeException) {
                        store.diagnostics.record(DiagnosticEvent.WINDOWS_PICKER, error = error)
                        issue = "无法打开 Windows 文件选择器，请重试。"
                        emptyList()
                    } catch (error: LinkageError) {
                        store.diagnostics.record(DiagnosticEvent.WINDOWS_PICKER, error = error)
                        issue = "当前系统无法加载 Windows 文件选择器。"
                        emptyList()
                    } finally {
                        pickingFile = false
                    }
                    if (files.isNotEmpty()) selected(files)
                }
            }

            DisposableEffect(window) {
                val previous = window.rootPane.transferHandler
                window.rootPane.transferHandler = FileDrop(openFiles)
                onDispose { window.rootPane.transferHandler = previous }
            }
            DotplayerDemo(
                state = state,
                player = player,
                wall = WallActions(
                    openFile = { pick(WindowsPicker.Media, openFiles) },
                    openFolder = { dialog = DesktopDialog.LibrarySources },
                    openStream = { dialog = DesktopDialog.Stream },
                    openTmdb = { dialog = DesktopDialog.Tmdb },
                    refresh = { catalog.refresh(force = true) },
                    playSample = { playback.play(listOf(mountainSample), 0) },
                    play = { film, index -> playback.play(film.files.map { it.clip }, index) },
                    match = catalog::match,
                    poster = catalog::poster,
                    episodes = catalog::episodes,
                    favorite = catalog::toggleFavorite,
                ),
                openSubtitle = {
                    pick(WindowsPicker.Subtitle) { files ->
                        val subtitle = files.singleOrNull()
                        if (subtitle != null && !player.addSubtitle(subtitle)) issue = "无法加载这个字幕文件。"
                    }
                },
                onPlayback = playback::update,
                stopPlayback = playback::leave,
                playClips = playback::play,
                persist = catalog::persist,
                fullScreen = toggleFullScreen,
                isFullScreen = windowState.placement == WindowPlacement.Fullscreen,
                settings = {
                    DesktopSettings(
                        store, state.hasTmdbToken, catalog::persist,
                        configure = { dialog = DesktopDialog.Tmdb },
                        about = { dialog = DesktopDialog.About },
                    )
                },
                dialog = {
                    when (dialog) {
                        DesktopDialog.LibrarySources -> LibrarySourcesDialog(
                            sources = store.roots.map { folder ->
                                LibrarySource(folder.sourceKey(), folder.displayName(), folder.absolutePath)
                            },
                            accountHint = "留空时使用 Windows 的现有凭据",
                            dismiss = { dialog = null },
                            addLocal = { pick(WindowsPicker.Library, catalog::addFolders) },
                            addSmb = catalog::addSmb,
                            remove = { catalog.removeFolder(it) },
                        )
                        DesktopDialog.Stream -> StreamDialog(
                            dismiss = { dialog = null },
                            play = { clip -> dialog = null; playback.play(listOf(clip), 0) },
                        )
                        DesktopDialog.Tmdb -> TmdbDialog(
                            store = store,
                            chooseConfig = { selected ->
                                pick(WindowsPicker.TmdbConfig) { files -> files.singleOrNull()?.let(selected) }
                            },
                            dismiss = { dialog = null },
                            changed = { catalog.tokenChanged(); dialog = null },
                        )
                        DesktopDialog.About -> DesktopAboutDialog(
                            store, player.engineVersion(), catalog::persist,
                            dismiss = { dialog = null }, unavailable = { issue = "无法打开本机数据目录。" },
                        )
                        null -> Unit
                    }
                    issue?.let { message ->
                        AlertDialog(
                            onDismissRequest = { issue = null }, text = { Text(message) },
                            confirmButton = { TextButton(onClick = { issue = null }) { Text("确定") } },
                        )
                    }
                },
            )
        }
    }
}

private enum class DesktopDialog { Tmdb, Stream, LibrarySources, About }

@Composable
private fun DesktopSettings(
    store: DesktopStore, hasToken: Boolean, persist: () -> Unit, configure: () -> Unit, about: () -> Unit,
) {
    var resume by remember { mutableStateOf(store.resume) }
    var software by remember { mutableStateOf(store.softwareDecode) }
    var rate by remember { mutableStateOf(store.rate) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().background(colors.surface, RoundedCornerShape(20.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("影片资料", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(if (hasToken) "TMDB 联网匹配已启用" else "请导入默认配置，或填写 TMDB 读取令牌",
            color = colors.onSurfaceVariant, fontSize = 13.sp)
        TextButton(onClick = configure) { Text("配置 TMDB") }
        HorizontalDivider(color = colors.outline.copy(alpha = .58f))
        Text("播放", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("记住播放进度", Modifier.weight(1f))
            Switch(resume, { resume = it; store.resume = it; persist() })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("使用软件解码", Modifier.weight(1f))
            Switch(software, { software = it; store.softwareDecode = it; persist() })
        }
        Text("默认倍速")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f).forEach { choice ->
                FilterChip(rate == choice, { rate = choice; store.rate = choice; persist() }, { Text("${choice}×") })
            }
        }
        TextButton(onClick = about) { Text(stringResource(Res.string.about_dotplayer)) }
    }
}

@Composable
private fun DesktopAboutDialog(
    store: DesktopStore, engine: String?, persist: () -> Unit, dismiss: () -> Unit, unavailable: () -> Unit,
) {
    var license by remember { mutableStateOf<LicenseDocument?>(null) }
    var logging by remember { mutableStateOf(store.diagnostics.enabled) }
    val uriHandler = LocalUriHandler.current
    val content by produceState("", license) { value = license?.text().orEmpty() }
    val version = DesktopStore::class.java.`package`.implementationVersion.orEmpty()
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(license?.title ?: stringResource(Res.string.about_dotplayer)) },
        text = {
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (license != null) {
                    Text(content, fontSize = 13.sp)
                } else {
                    Text("dotplayer $version", fontWeight = FontWeight.SemiBold)
                    Text(engine?.let { "libVLC $it" } ?: "libVLC · 打开媒体后显示运行库版本")
                    LicenseDocument.entries.forEach { document ->
                        TextButton(onClick = { license = document }) { Text(document.title) }
                    }
                    TextButton(onClick = { uriHandler.openUri("https://www.videolan.org/vlc/download-sources.html") }) {
                        Text("查看 VideoLAN 源码")
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.diagnostics), Modifier.weight(1f))
                        Switch(logging, {
                            logging = it
                            store.diagnostics.enabled = it
                            persist()
                        })
                    }
                    TextButton(onClick = {
                        runCatching { Desktop.getDesktop().open(store.directory) }.onFailure { unavailable() }
                    }) { Text("打开本机数据目录") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (license == null) dismiss() else license = null }) {
                Text(if (license == null) "关闭" else "返回关于")
            }
        },
    )
}

@Composable
private fun StreamDialog(dismiss: () -> Unit, play: (Clip) -> Unit) {
    var address by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("打开网络流") },
        text = {
            OutlinedTextField(
                address, { address = it; invalid = false }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("媒体地址") }, isError = invalid,
                supportingText = { Text(if (invalid) "请输入有效的网络流地址。" else "HTTP(S) · HLS · RTSP · RTMP") },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val clip = streamClip(address)
                if (clip == null) invalid = true else play(clip)
            }, enabled = address.isNotBlank()) { Text("播放") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun TmdbDialog(
    store: DesktopStore,
    chooseConfig: ((File) -> Unit) -> Unit,
    dismiss: () -> Unit,
    changed: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("TMDB 影片资料") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (store.token.isNotBlank()) "联网匹配已启用。" else "导入默认配置，或输入 API Read Access Token。")
                TextButton(onClick = {
                    chooseConfig { file ->
                        val token = readDefaultToken(file)
                        if (token == null) error = "请选择有效的 TMDB JSON 配置文件。"
                        else { store.installDefault(token); changed() }
                    }
                }) { Text("导入默认配置") }
                OutlinedTextField(
                    draft, { draft = it; error = null }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("API Read Access Token") }, isError = error != null,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (store.canRestoreDefault) TextButton(onClick = { store.configure(null); changed() }) { Text("恢复默认令牌") }
                if (store.token.isNotBlank()) TextButton(onClick = { store.configure(""); changed() }) { Text("停用联网匹配") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val token = tmdbReadToken(draft)
                if (token == null) error = "请输入有效的 API Read Access Token。"
                else { store.configure(token); changed() }
            }, enabled = draft.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

private fun localClip(file: File): Clip? =
    file.takeIf { it.isFile && isSupportedMedia(it.name) }?.let { Clip(it.name, it.toPath().toAbsolutePath().normalize().toString()) }

private fun streamClip(input: String): Clip? {
    val address = input.trim().takeIf { it.length in 8..4096 && isStream(it) } ?: return null
    val uri = try { URI(address) } catch (_: URISyntaxException) { return null }
    val host = uri.host ?: return null
    return Clip("网络流 · $host", uri.toASCIIString())
}

private class FileDrop(private val open: (List<File>) -> Unit) : TransferHandler() {
    override fun canImport(support: TransferSupport): Boolean =
        support.isDrop && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

    override fun importData(support: TransferSupport): Boolean {
        if (!canImport(support)) return false
        val files = runCatching { support.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*> }
            .getOrNull()?.filterIsInstance<File>().orEmpty()
        if (files.isEmpty()) return false
        SwingUtilities.invokeLater { open(files) }
        return true
    }
}
