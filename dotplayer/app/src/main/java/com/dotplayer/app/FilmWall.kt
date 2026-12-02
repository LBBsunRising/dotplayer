package com.dotplayer.app

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FilmPosterShape = RoundedCornerShape(10.dp)

@Composable
internal fun FilmWallHeader(model: PlayerViewModel, chooseFolder: () -> Unit, configure: () -> Unit) {
    val wall = model.filmWall
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeading("影音墙", if (wall.roots.isNotEmpty()) "管理目录" else null, chooseFolder)
        if (wall.roots.isEmpty()) {
            Column(Modifier.fillMaxWidth().background(cinema.surface, CardShape).padding(16.dp)) {
                Text("选择影音库目录", color = cinema.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("扫描目录及子目录中的电影和剧集。", color = cinema.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 5.dp, bottom = 8.dp))
                Button(onClick = chooseFolder) { Text("选择目录") }
            }
            return
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(wall.roots.singleOrNull()?.title ?: "${wall.roots.size} 个目录", modifier = Modifier.weight(1f), color = cinema.text,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { model.refreshFilmWall(force = true) }, enabled = !wall.scanning && wall.pending == 0) {
                Text("重新扫描")
            }
        }
        when {
            wall.scanning -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("正在扫描影音库…", color = cinema.muted, fontSize = 13.sp)
            }
            wall.pending > 0 -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("正在向 TMDB 查询，剩余 ${wall.pending} 部", color = cinema.muted, fontSize = 13.sp)
            }
            wall.error != null -> Text(wall.error, color = cinema.muted, fontSize = 13.sp)
            wall.items.isEmpty() -> Text("这个目录里还没有可播放的视频。", color = cinema.muted, fontSize = 13.sp)
        }
        if (!model.hasTmdbToken) {
            TextButton(onClick = configure) { Text("设置 TMDB 读取令牌") }
        }
    }
}

@Composable
internal fun FilmWallCard(film: FilmWallItem, model: PlayerViewModel, open: () -> Unit) {
    val info = film.details
    val name = info?.title ?: film.group.lookup.title
    val year = info?.year?.take(4)?.takeIf(String::isNotBlank) ?: film.group.lookup.year?.toString()
    val type = if (film.group.lookup.series) "剧集 · ${film.group.files.size} 集" else "电影"
    val line = listOfNotNull(year, type, "待匹配".takeIf { film.attempted && info == null }).joinToString(" · ")
    Column(
        Modifier.clip(FilmPosterShape).clickable(role = Role.Button, onClick = open),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(FilmPosterShape).border(1.dp, cinema.line, FilmPosterShape)) {
            FilmPoster(film, model, Modifier.matchParentSize())
            if (info != null && info.rating.isNotBlank()) {
                Text("${info.source.ratingLabel} ${info.rating}", color = OnArtwork, fontFamily = NumericFont, fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(Color.Black.copy(alpha = .78f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 3.dp))
            }
        }
        Text(name, color = cinema.text, fontSize = 13.sp, lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(line, color = cinema.muted, fontSize = 11.sp, maxLines = 2)
    }
}

@Composable
private fun FilmPoster(film: FilmWallItem, model: PlayerViewModel, modifier: Modifier) {
    val url = film.details?.posterUrl
    val bitmap by key(url) {
        produceState<Bitmap?>(null) { value = url?.let { model.tmdb.poster(it) } }
    }
    val poster = bitmap
    if (poster != null) {
        Image(poster.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        GalleryArtwork(film.group.files.first().item, model, modifier)
    }
}

@Composable
internal fun FilmWallDetails(film: FilmWallItem, model: PlayerViewModel, close: () -> Unit) {
    val group = film.group
    val info = film.details
    val files = group.files
    var editing by rememberSaveable(group.id) { mutableStateOf(false) }
    var input by rememberSaveable(group.id) { mutableStateOf("") }
    var invalid by rememberSaveable(group.id) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val label = info?.title ?: group.lookup.title
    val singleMovie = !group.lookup.series && files.size == 1

    fun playFile(index: Int) {
        close()
        model.playGroup(files.map(FilmFile::item), index)
    }

    PlayerSheet(label, close) {
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            FilmPoster(film, model, Modifier.width(94.dp).aspectRatio(2f / 3f).clip(FilmPosterShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (group.lookup.series) "剧集 · ${files.size} 集" else "电影", color = cinema.text, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                val year = info?.year?.takeIf(String::isNotBlank) ?: group.lookup.year?.toString()
                val meta = listOfNotNull(year, info?.genres?.takeIf(String::isNotBlank)).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, color = cinema.muted, fontSize = 13.sp)
                if (info != null) {
                    if (info.rating.isNotBlank()) Text("${info.source.ratingLabel} ${info.rating} / 10", color = cinema.text,
                        fontSize = 14.sp, fontFamily = NumericFont)
                    Text("资料来自 ${info.source.label}", color = cinema.muted, fontSize = 12.sp)
                } else {
                    val hint = when {
                        !model.hasTmdbToken -> "设置 TMDB 读取令牌后自动补全资料。"
                        film.attempted -> "未找到唯一匹配，可填写 IMDb ID。"
                        else -> "影片资料待查询。"
                    }
                    Text(hint, color = cinema.muted, fontSize = 12.sp)
                }
                if (singleMovie) {
                    Button(onClick = { playFile(0) }) { Text("播放影片") }
                }
            }
        }
        if (info != null) {
            if (info.creators.isNotBlank()) DetailLine("主创", info.creators)
            if (info.director.isNotBlank()) DetailLine(
                info.directorEpisode?.let { "分集导演 · $it" } ?: "导演", info.director,
            )
            if (info.actors.isNotBlank()) DetailLine("演员", info.actors)
            if (info.plot.isNotBlank()) DetailLine("简介", info.plot)
        }
        if (editing) {
            OutlinedTextField(
                input, { input = it; invalid = false }, modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                singleLine = true, label = { Text("IMDb ID 或影片链接") }, isError = invalid,
                supportingText = if (invalid) ({ Text("输入有效的 tt 编号。") }) else null,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { editing = false }) { Text("取消") }
                TextButton(onClick = {
                    val id = imdbIdFrom(input.trim())
                    if (id == null) invalid = true else {
                        model.setFilmMatch(group, id)
                        editing = false
                    }
                }) { Text("保存匹配") }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TextButton(onClick = {
                    input = film.manualId ?: info?.imdbId ?: group.lookup.imdbId.orEmpty()
                    invalid = false
                    editing = true
                }) { Text("按 IMDb ID 匹配") }
                if (film.manualId != null) {
                    TextButton(onClick = { model.setFilmMatch(group, null) }) { Text("恢复自动匹配") }
                }
            }
            val imdbId = info?.imdbId
            if (imdbId != null) {
                TextButton(onClick = {
                    try {
                        uriHandler.openUri("https://www.imdb.com/title/$imdbId/")
                    } catch (_: IllegalArgumentException) {
                        Toast.makeText(context, "找不到可以打开链接的应用", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("在 IMDb 查看") }
            }
        }
        if (!singleMovie) {
            Text("影片文件", modifier = Modifier.padding(9.dp), color = cinema.text, fontWeight = FontWeight.SemiBold)
            val seriesId = info?.tmdbId?.takeIf { group.lookup.series }
            FilmFiles(files, seriesId, model, ::playFile)
        }
    }
}

@Composable
private fun FilmFiles(files: List<FilmFile>, seriesId: Int?, model: PlayerViewModel, play: (Int) -> Unit) {
    val seasons by key(seriesId) {
        produceState<Map<Int, Map<Int, FilmEpisodeDetails>>>(emptyMap(), files, model.hasTmdbToken) {
            if (seriesId != null) {
                for (season in files.mapNotNull(FilmFile::season).distinct()) {
                    value = value + (season to model.filmSeason(seriesId, season))
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp)) {
        itemsIndexed(files, key = { _, file -> file.item.id }) { index, file ->
            val details = seasons[file.season]?.get(file.episode)
            val title = listOfNotNull(file.episodeLabel, details?.title?.takeIf(String::isNotBlank)).joinToString(" · ")
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { play(index) }.padding(9.dp)) {
                Text(title.ifBlank { file.item.title }, color = cinema.text, fontSize = 14.sp)
                if (file.episodeLabel != null) {
                    Text(file.item.title, color = cinema.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (details != null && details.directors.isNotBlank()) {
                    Text("导演 · ${details.directors}", color = cinema.muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(label, color = cinema.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = cinema.muted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
internal fun TmdbSettingsSheet(model: PlayerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importTmdbDefault)
    }
    PlayerSheet("TMDB 影片资料", close) {
        Text(if (model.hasTmdbToken) "TMDB 联网匹配已启用。" else "导入默认配置，或填写 TMDB 读取令牌。",
            color = cinema.muted,
            fontSize = 13.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
        TextButton(onClick = { configPicker.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) {
            Text("导入默认配置")
        }
        OutlinedTextField(
            value = draft, onValueChange = { draft = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp),
            label = { Text(if (model.hasTmdbToken) "新的读取令牌" else "API Read Access Token") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
        TextButton(onClick = {
            try {
                uriHandler.openUri("https://www.themoviedb.org/settings/api")
            } catch (_: IllegalArgumentException) {
                Toast.makeText(context, "找不到可以打开链接的应用", Toast.LENGTH_SHORT).show()
            }
        }) { Text("管理 TMDB API") }
        if (model.canRestoreTmdbDefault) {
            TextButton(onClick = { model.restoreTmdbDefault(); close() }) { Text("恢复默认配置") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (model.hasTmdbToken) TextButton(onClick = { model.disableTmdb(); close() }) { Text("停用联网匹配") }
            TextButton(onClick = { if (model.configureTmdb(draft)) close() }, enabled = draft.isNotBlank()) {
                Text("保存令牌")
            }
        }
    }
}
