package com.dotplayer.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.Locale

private const val DAY_MS = 86_400_000L
private const val DETAILS_AGE_MS = 30 * DAY_MS
private const val TMDB_LANGUAGE = "zh-CN"
private val tmdbTokenPattern = Regex("""[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
private val tmdbImagePath = Regex("""/[A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp)""")

fun tmdbReadToken(input: String): String? {
    val trimmed = input.trim()
    val value = if (trimmed.startsWith("Bearer ", ignoreCase = true)) trimmed.drop(7).trim() else trimmed
    return value.takeIf { it.length in 32..4096 && tmdbTokenPattern.matches(it) }
}

fun readTmdbConfig(input: InputStream): String? {
    val json = JSONObject(input.readFilmBytes(8192).toString(Charsets.UTF_8).trimStart('\uFEFF'))
    return tmdbReadToken(json.optString("tmdbReadAccessToken"))
}

data class CachedFilmDetails(val details: FilmDetails?, val fetchedAt: Long) {
    val fresh: Boolean get() = System.currentTimeMillis() - fetchedAt < if (details == null) DAY_MS else DETAILS_AGE_MS
}

class TmdbProblem(message: String) : IOException(message)

class TmdbCatalog(
    private val metadata: File,
    private val legacyMetadata: File?,
    private val readFilmCache: (File) -> JSONObject?,
    private val writeFilmCache: (File, ByteArray) -> Unit,
) {
    private fun cacheFile(lookup: FilmLookup) = File(metadata, filmStorageKey(lookup.cacheKey) + ".json")

    suspend fun read(lookup: FilmLookup): CachedFilmDetails? = withContext(Dispatchers.IO) {
        val json = readFilmCache(cacheFile(lookup)) ?: return@withContext null
        CachedFilmDetails(json.optJSONObject("result")?.cachedDetails(), json.optLong("fetchedAt"))
    }

    suspend fun readLegacy(lookup: FilmLookup): FilmDetails? = withContext(Dispatchers.IO) {
        val legacy = legacyMetadata ?: return@withContext null
        val file = File(legacy, filmStorageKey(lookup.cacheKey) + ".json")
        val json = readFilmCache(file)?.optJSONObject("result") ?: return@withContext null
        val id = imdbIdFrom(json.textValue("imdbID")) ?: return@withContext null
        val title = json.textValue("Title").ifBlank { return@withContext null }
        FilmDetails(
            id, title, json.textValue("Year"), trustedPoster(json.textValue("Poster")),
            json.textValue("Genre"), json.textValue("Director"), json.textValue("Actors"),
            json.textValue("Plot"), json.textValue("imdbRating"), FilmSource.Omdb,
            directorEpisode = json.textValue("directorEpisode").ifBlank { null },
        )
    }

    suspend fun find(lookup: FilmLookup, token: String): CachedFilmDetails = withContext(Dispatchers.IO) {
        val id = if (lookup.imdbId != null) findExternal(lookup, token) else findTitle(lookup, token)
        ensureActive()
        val result = id?.let { details(it, lookup, token) }
        ensureActive()
        val now = System.currentTimeMillis()
        val blob = JSONObject().put("fetchedAt", now).put("result", result?.cacheJson() ?: JSONObject.NULL)
        writeFilmCache(cacheFile(lookup), blob.toString().toByteArray())
        CachedFilmDetails(result, now)
    }

    private fun findExternal(lookup: FilmLookup, token: String): Int? {
        val response = request(token, "find/${lookup.imdbId}", "external_source" to "imdb_id") ?: return null
        if (!lookup.series) return response.objects("movie_results").singleOrNull()?.positiveId()
        return response.objects("tv_results").singleOrNull()?.positiveId()
            ?: response.objects("tv_episode_results").singleOrNull()?.optInt("show_id")?.takeIf { it > 0 }
    }

    private suspend fun findTitle(lookup: FilmLookup, token: String): Int? {
        val key = filmTitleKey(lookup.title)
        if (key.isBlank()) return null
        val filters = buildList {
            add("query" to lookup.title)
            add("include_adult" to "false")
            lookup.year?.let { add((if (lookup.series) "first_air_date_year" else "primary_release_year") to it.toString()) }
        }.toTypedArray()
        val endpoint = "search/${lookup.tmdbKind}"
        val first = request(token, endpoint, *filters) ?: return null
        val dateField = if (lookup.series) "first_air_date" else "release_date"
        val titles = if (lookup.series) listOf("name", "original_name") else listOf("title", "original_title")
        val candidates = first.objects("results").toMutableList()
        for (page in 2..first.optInt("total_pages", 1).coerceIn(1, 2)) {
            currentCoroutineContext().ensureActive()
            candidates.addAll(request(token, endpoint, *filters, "page" to page.toString())?.objects("results").orEmpty())
        }
        val eligible = candidates.filter {
            it.positiveId() != null && (lookup.year == null || it.textValue(dateField).take(4).toIntOrNull() == lookup.year)
        }.distinctBy(JSONObject::positiveId)
        val exact = eligible.filter { candidate -> titles.any { filmTitleKey(candidate.textValue(it)) == key } }
        if (exact.isNotEmpty()) return exact.singleOrNull()?.positiveId()
        if (eligible.size > 6) return null
        val aliasField = if (lookup.series) "results" else "titles"
        return eligible.singleOrNull { candidate ->
            currentCoroutineContext().ensureActive()
            val aliases = request(token, "${lookup.tmdbKind}/${candidate.positiveId()}/alternative_titles")
            aliases?.objects(aliasField)?.any { filmTitleKey(it.textValue("title")) == key } == true
        }?.positiveId()
    }

    private fun details(id: Int, lookup: FilmLookup, token: String): FilmDetails? {
        val endpoint = "${lookup.tmdbKind}/$id"
        val creditsField = if (lookup.series) "aggregate_credits" else "credits"
        val result = request(token, endpoint, "append_to_response" to "$creditsField,external_ids") ?: return null
        val original = result.textValue(if (lookup.series) "original_name" else "original_title")
        val title = result.textValue(if (lookup.series) "name" else "title").ifBlank { original }
        if (title.isBlank()) return null
        val credits = result.optJSONObject(creditsField)
        val year = result.textValue(if (lookup.series) "first_air_date" else "release_date").take(4)
        val lastYear = result.textValue("last_air_date").take(4)
        val yearLabel = if (lookup.series && year.isNotBlank() && lastYear.isNotBlank() && year != lastYear) "$year–$lastYear" else year
        val imdbId = imdbIdFrom(result.textValue("imdb_id"))
            ?: result.optJSONObject("external_ids")?.textValue("imdb_id")?.let(::imdbIdFrom)
        val rating = result.optDouble("vote_average").takeIf { it.isFinite() && result.optInt("vote_count") > 0 }
        val poster = result.textValue("poster_path").takeIf(tmdbImagePath::matches)
        val backdrop = result.textValue("backdrop_path").takeIf(tmdbImagePath::matches)
        val plot = result.textValue("overview").ifBlank {
            try {
                request(token, endpoint, "language" to "en-US")?.textValue("overview").orEmpty()
            } catch (_: TmdbProblem) {
                ""
            }
        }
        return FilmDetails(
            imdbId, title, yearLabel, poster?.let { "https://image.tmdb.org/t/p/w500$it" },
            result.objects("genres").joinToString(" · ") { it.textValue("name") },
            directors(credits?.objects("crew").orEmpty()), names(credits?.objects("cast").orEmpty()), plot,
            rating?.let { String.format(Locale.ROOT, "%.1f", it) }.orEmpty(),
            FilmSource.Tmdb, id, creators = names(result.objects("created_by")), originalTitle = original,
            runtimeMinutes = result.optInt("runtime").takeIf { !lookup.series && it > 0 },
            backdropUrl = backdrop?.let { "https://image.tmdb.org/t/p/w1280$it" },
        )
    }

    suspend fun season(id: Int, season: Int, token: String): Map<Int, FilmEpisodeDetails> = withContext(Dispatchers.IO) {
        val file = File(metadata, "tv-$id-season-$season.json")
        val cached = readFilmCache(file)
        val stored = cached?.optJSONArray("episodes")
        val timestamp = cached?.optLong("fetchedAt") ?: 0L
        if (token.isBlank() || System.currentTimeMillis() - timestamp < DETAILS_AGE_MS) {
            return@withContext stored.episodeDetails()
        }
        val response = try {
            request(token, "tv/$id/season/$season")
        } catch (_: TmdbProblem) {
            return@withContext stored.episodeDetails()
        }
        val episodes = JSONArray()
        for (row in response?.objects("episodes").orEmpty()) {
            val number = row.optInt("episode_number", -1)
            if (number < 0) continue
            episodes.put(JSONObject().put("number", number).put("title", row.textValue("name"))
                .put("directors", directors(row.objects("crew"))))
        }
        ensureActive()
        val json = JSONObject().put("fetchedAt", System.currentTimeMillis()).put("episodes", episodes)
        writeFilmCache(file, json.toString().toByteArray())
        episodes.episodeDetails()
    }

    private fun request(token: String, endpoint: String, vararg params: Pair<String, String>): JSONObject? {
        val query = (params.toList() + if (params.none { it.first == "language" }) listOf("language" to TMDB_LANGUAGE) else emptyList())
            .joinToString("&") { (key, value) -> URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8") }
        val uri = "https://api.themoviedb.org/3/$endpoint?$query"
        try {
            val connection = filmConnection(uri, "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            try {
                return when (val status = connection.responseCode) {
                    in 200..299 -> JSONObject(connection.inputStream.use { it.readFilmBytes(4 * 1024 * 1024) }.toString(Charsets.UTF_8))
                    401, 403 -> throw TmdbProblem("TMDB 拒绝了读取令牌，请在设置中更新。")
                    404 -> null
                    429 -> throw TmdbProblem("TMDB 请求过多，请稍后重试。")
                    else -> throw TmdbProblem("TMDB 暂不可用（HTTP $status）。")
                }
            } finally {
                connection.disconnect()
            }
        } catch (problem: TmdbProblem) {
            throw problem
        } catch (_: IOException) {
            throw TmdbProblem("连不上 TMDB。已缓存的影片资料仍可查看。")
        } catch (_: JSONException) {
            throw TmdbProblem("TMDB 返回了无法读取的资料，请稍后重试。")
        }
    }
}

private val FilmLookup.tmdbKind: String get() = if (series) "tv" else "movie"
private fun JSONObject.positiveId(): Int? = optInt("id").takeIf { it > 0 }

private fun JSONObject.textValue(key: String): String =
    optString(key).trim().takeUnless { it.equals("N/A", ignoreCase = true) || it == "null" }.orEmpty()

private fun JSONObject.objects(key: String): List<JSONObject> = optJSONArray(key).objects()

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

private fun names(people: List<JSONObject>): String = people.asSequence()
    .map { it.textValue("name").ifBlank { it.textValue("original_name") } }.filter(String::isNotBlank)
    .distinct().take(8).joinToString("、")

private fun directors(crew: List<JSONObject>): String = names(crew.filter { person ->
    person.textValue("job") == "Director" || person.objects("jobs").any { it.textValue("job") == "Director" }
})

private fun JSONArray?.episodeDetails(): Map<Int, FilmEpisodeDetails> = objects().associate {
    it.optInt("number") to FilmEpisodeDetails(it.textValue("title"), it.textValue("directors"))
}

private fun FilmDetails.cacheJson(): JSONObject = JSONObject()
    .put("id", tmdbId).put("imdb", imdbId).put("title", title).put("year", year).put("poster", posterUrl)
    .put("genres", genres).put("director", director).put("actors", actors).put("plot", plot)
    .put("rating", rating).put("creators", creators).put("original", originalTitle).put("runtime", runtimeMinutes)
    .put("backdrop", backdropUrl)

private fun JSONObject.cachedDetails(): FilmDetails? {
    val id = positiveId() ?: return null
    val title = textValue("title").ifBlank { return null }
    return FilmDetails(
        imdbIdFrom(textValue("imdb")), title, textValue("year"), trustedPoster(textValue("poster")),
        textValue("genres"), textValue("director"), textValue("actors"), textValue("plot"),
        textValue("rating"), FilmSource.Tmdb, id, creators = textValue("creators"),
        originalTitle = textValue("original"), runtimeMinutes = optInt("runtime").takeIf { it > 0 },
        backdropUrl = trustedPoster(textValue("backdrop")),
    )
}
