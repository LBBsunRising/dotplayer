package com.dotplayer.catalog

import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

data class FilmLookup(
    val title: String,
    val year: Int?,
    val series: Boolean,
    val imdbId: String?,
) {
    val type: String get() = if (series) "series" else "movie"
    val cacheKey: String
        get() = listOf(type, imdbId ?: filmTitleKey(title), if (imdbId == null) year else null)
            .joinToString("|")
}

enum class FilmSource(val label: String, val ratingLabel: String) {
    Tmdb("TMDB", "TMDB"),
    Omdb("OMDb", "IMDb"),
}

data class FilmDetails(
    val imdbId: String?,
    val title: String,
    val year: String,
    val posterUrl: String?,
    val genres: String,
    val director: String,
    val actors: String,
    val plot: String,
    val rating: String,
    val source: FilmSource,
    val tmdbId: Int? = null,
    val creators: String = "",
    val directorEpisode: String? = null,
    val originalTitle: String = "",
    val runtimeMinutes: Int? = null,
    val backdropUrl: String? = null,
)

data class FilmEpisodeDetails(val title: String, val directors: String)

private val imdbIdToken = Regex("""(?i)(?<![\p{L}\p{N}])tt\d{7,12}(?![\p{L}\p{N}])""")
private val seriesEpisode = Regex("""(?i)(?<![\p{L}\p{N}])s(\d{1,3})[\s._-]*e(\d{1,4})(?!\d)""")
private val crossEpisode = Regex("""(?i)(?<![\p{L}\p{N}])(\d{1,3})x(\d{1,4})(?!\d)""")
private val namedEpisode = Regex("""(?i)(?:第\s*(\d{1,4})\s*集|(?<![\p{L}\p{N}])(?:episode|ep|e)\s*(\d{1,4})(?!\d))""")
private val seasonName = Regex("""(?i)^(?:season\s*|s\s*|第\s*)(\d{1,3})(?:\s*季)?\s*$""")
private val numericEpisode = Regex("""^\s*(\d{1,4})(?:[ ._-]+|$)""")
private val releaseYear = Regex("""(?<![\p{L}\p{N}])(?:18\d{2}|19\d{2}|20\d{2})(?![\p{L}\p{N}])""")
private val releaseInfo = Regex(
    """(?i)(?<![\p{L}\p{N}])(?:\d{3,4}p|4k|uhd|bluray|blu[\s.-]*ray|web[\s.-]*(?:dl|rip)|bdrip|hdtv|dvdrip|remux|[xh][\s.]?26[45]|hevc|av1)(?![\p{L}\p{N}])""",
)
private val outerBrackets = Regex("""(?:(?:\[|\()\s*|\s*(?:]|\)))""")
private val titleSeparators = Regex("""[._]+""")
private val spaces = Regex("""\s+""")
private val latestReleaseYear = Calendar.getInstance().get(Calendar.YEAR) + 1

fun imdbIdFrom(value: String): String? = imdbIdToken.find(value)?.value?.lowercase(Locale.ROOT)

fun filmTitleKey(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
    .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

private data class FilmName(val title: String, val year: Int?) {
    val usable: Boolean get() = title.any(Char::isLetterOrDigit)
}

private fun tidyFilmName(raw: String): FilmName {
    val withoutIds = raw.replace(imdbIdToken, " ")
    val withoutRelease = releaseInfo.find(withoutIds)?.range?.first
        ?.takeIf { it > 0 }?.let(withoutIds::take) ?: withoutIds
    val spaced = withoutRelease.replace(titleSeparators, " ").trim()
    val year = releaseYear.findAll(spaced).lastOrNull { match ->
        match.range.first > 0 && match.value.toInt() in 1888..latestReleaseYear &&
            spaced.substring(0, match.range.first).any(Char::isLetterOrDigit)
    }
    val title = (year?.let { spaced.take(it.range.first) } ?: spaced)
        .replace(outerBrackets, " ").replace(spaces, " ").trim(' ', '-', '[', ']', '(', ')', '_', '.', '{', '}')
    return FilmName(title, year?.value?.toInt())
}

data class LocatedMedia(val groupKey: String, val lookup: FilmLookup, val season: Int?, val episode: Int?)

fun locateMedia(title: String, mediaId: String, path: List<String>): LocatedMedia {
    val filename = title.substringBeforeLast('.', title)
    val standard = seriesEpisode.find(filename) ?: crossEpisode.find(filename)
    val seasonFolder = path.indexOfLast { seasonName.matches(it.trim()) }
    val named = namedEpisode.find(filename)
    val number = if (seasonFolder >= 0 && standard == null && named == null) numericEpisode.find(filename) else null
    val episodeMarker = standard ?: named ?: number
    val series = episodeMarker != null || seasonFolder >= 0
    val season = standard?.groupValues?.get(1)?.toIntOrNull()
        ?: path.getOrNull(seasonFolder)?.trim()?.let { seasonName.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: if (series) 1 else null
    val episode = standard?.groupValues?.get(2)?.toIntOrNull()
        ?: named?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty)?.toIntOrNull()
        ?: number?.groupValues?.get(1)?.toIntOrNull()

    val fileName = tidyFilmName(episodeMarker?.let { filename.take(it.range.first) } ?: filename)
    val showFolder = if (seasonFolder > 0) path[seasonFolder - 1] else path.lastOrNull()
    val folderName = showFolder?.let(::tidyFilmName)
    val name = when {
        series && seasonFolder > 0 && folderName?.usable == true -> folderName
        fileName.usable -> fileName
        folderName?.usable == true -> folderName
        else -> FilmName(filename, null)
    }
    val year = name.year ?: folderName?.year?.takeIf { filmTitleKey(folderName.title) == filmTitleKey(name.title) }
    val id = if (series) showFolder?.let(::imdbIdFrom) ?: imdbIdFrom(filename) else imdbIdFrom(filename) ?: showFolder?.let(::imdbIdFrom)
    val lookup = FilmLookup(name.title, year, series, id)
    val label = filmTitleKey(name.title).ifBlank { mediaId }
    val groupKey = when {
        series -> "series|$label|${year.orEmptyKey()}"
        id != null -> "movie|$id"
        else -> "file|${mediaId}"
    }
    return LocatedMedia(groupKey, lookup, season, episode)
}

private fun Int?.orEmptyKey(): String = this?.toString().orEmpty()
