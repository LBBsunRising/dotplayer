package com.dotplayer.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import com.dotplayer.demo.EpisodeInfo
import com.dotplayer.demo.Film
import com.dotplayer.demo.FilmFile as WallFile
import com.dotplayer.demo.LibraryFolder
import com.dotplayer.demo.LibraryPage
import com.dotplayer.demo.WallActions
import com.dotplayer.demo.WatchProgress

class CrossPlatformApplication : DotplayerApp() {
    @Composable
    override fun Catalog(model: PlayerViewModel) {
        CatalogScreen(model) { actions ->
            val wall = model.filmWall
            val state = remember(wall.roots) { DemoState() }
            val watchProgress = remember(model.history, model.settings.resume) {
                if (model.settings.resume) model.history.mapNotNull { entry ->
                    entry.takeIf { it.positionMs > 0 }?.let { WatchProgress(it.media.id, it.positionMs, it.media.lengthMs) }
                } else emptyList()
            }
            val folder = remember(wall.items, wall.roots, model.favorites) {
                val favorites = model.favorites.mapTo(hashSetOf()) { it.id }
                wall.roots.takeIf { it.isNotEmpty() }?.let { roots ->
                    LibraryFolder(roots.singleOrNull()?.title ?: "${roots.size} 个目录", wall.items.map { entry ->
                        val group = entry.group
                        val details = entry.details
                        Film(
                            id = group.id,
                            name = details?.title ?: group.lookup.title,
                            original = details?.originalTitle.orEmpty().ifBlank { group.lookup.title },
                            year = details?.year ?: group.lookup.year?.toString().orEmpty(),
                            kind = if (group.lookup.series) "剧集" else "电影",
                            length = details?.runtimeMinutes?.let { "$it 分钟" }.orEmpty(),
                            rating = details?.rating.orEmpty(),
                            genre = details?.genres.orEmpty(),
                            plot = details?.plot.orEmpty(),
                            director = details?.director.orEmpty(),
                            creators = details?.creators.orEmpty(),
                            actors = details?.actors.orEmpty(),
                            files = group.files.map { WallFile(Clip(it.item.title, it.item.id), it.season, it.episode) },
                            posterUrl = details?.posterUrl,
                            backdropUrl = details?.backdropUrl,
                            imdbId = details?.imdbId ?: group.lookup.imdbId,
                            tmdbId = details?.tmdbId,
                            manualId = entry.manualId,
                            ratingSource = details?.source?.ratingLabel ?: "TMDB",
                            attempted = entry.attempted,
                            favorited = group.files.firstOrNull()?.item?.id in favorites,
                        )
                    })
                }
            }
            SideEffect {
                state.updateFolder(folder)
                state.readingFolder = wall.scanning
                state.pendingMatches = wall.pending
                state.hasTmdbToken = model.hasTmdbToken
                state.wallIssue = wall.error
                state.watchProgress = watchProgress
            }
            BackHandler(state.canGoBackInLibrary(), onBack = state::backInLibrary)
            LibraryPage(state, WallActions(
                openFile = actions.openFile,
                openFolder = actions.chooseFilmFolder,
                openStream = actions.openStream,
                openTmdb = actions.configureTmdb,
                refresh = { model.refreshFilmWall(force = true) },
                playSample = { model.open(sampleMedia) },
                play = { film, index ->
                    val items = model.filmWall.items.firstOrNull { it.group.id == film.id }?.group?.files.orEmpty()
                    model.playGroup(items.map { it.item }, index)
                },
                match = { film, input ->
                    val id = input?.let(::imdbIdFrom)
                    if (input != null && id == null) {
                        false
                    } else {
                        model.filmWall.items.firstOrNull { it.group.id == film.id }?.group?.let {
                            model.setFilmMatch(it, id)
                        } != null
                    }
                },
                poster = { model.tmdb.poster(it)?.asImageBitmap() },
                episodes = { film ->
                    val id = film.tmdbId
                    if (id == null || film.kind != "剧集") emptyMap() else buildMap {
                        for (season in film.files.mapNotNull { it.season }.distinct()) {
                            for ((episode, info) in model.filmSeason(id, season)) {
                                put(season to episode, EpisodeInfo(info.title, info.directors))
                            }
                        }
                    }
                },
                favorite = { film ->
                    model.filmWall.items.firstOrNull { it.group.id == film.id }?.group?.files?.firstOrNull()?.item?.let {
                        model.toggleFavorite(it)
                    }
                },
                openHistory = model::openHistory,
                openFavorites = model::openFavorites,
            ))
        }
    }
}
