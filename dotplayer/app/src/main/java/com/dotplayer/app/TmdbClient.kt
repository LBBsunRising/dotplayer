package com.dotplayer.app

import android.content.Context
import com.dotplayer.catalog.TmdbCatalog
import java.io.File
import java.io.InputStream

typealias CachedFilmDetails = com.dotplayer.catalog.CachedFilmDetails
typealias TmdbProblem = com.dotplayer.catalog.TmdbProblem

internal fun tmdbReadToken(input: String): String? = com.dotplayer.catalog.tmdbReadToken(input)
internal fun readTmdbConfig(input: InputStream): String? = com.dotplayer.catalog.readTmdbConfig(input)

class TmdbClient(context: Context) {
    private val catalog = TmdbCatalog(File(context.filesDir, "tmdb-metadata"),
        File(context.filesDir, "omdb-metadata"), ::readFilmCache, ::writeFilmCache)
    private val artwork = FilmArtwork(context)

    suspend fun read(lookup: FilmLookup) = catalog.read(lookup)
    suspend fun readLegacy(lookup: FilmLookup) = catalog.readLegacy(lookup)
    suspend fun find(lookup: FilmLookup, token: String) = catalog.find(lookup, token)
    suspend fun season(id: Int, season: Int, token: String) = catalog.season(id, season, token)
    suspend fun poster(url: String) = artwork.poster(url)
}
