package com.lean.iptv

import android.content.Context
import android.content.SharedPreferences
import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class Kind(val label: String, val catAction: String, val itemAction: String) {
    LIVE("Live TV", "get_live_categories", "get_live_streams"),
    MOVIES("Movies", "get_vod_categories", "get_vod_streams"),
    SERIES("Series", "get_series_categories", "get_series")
}

data class Category(val id: String, val name: String)
data class Item(val id: String, val name: String, val ext: String, val key: String)
data class Episode(val id: String, val season: Int, val number: Int, val title: String, val ext: String)

data class ContinueEntry(
    val id: String,
    val title: String,
    val url: String,
    val live: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val episodeId: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

private fun httpGet(url: String, timeoutMs: Int = 20000): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    try {
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        val code = conn.responseCode
        if (code != 200) throw IOException("HTTP $code")
        return conn.inputStream.bufferedReader().use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

private fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)?.toString()
    return if (v.isNullOrEmpty()) null else v
}

private fun JsonReader.nextScalar(): String? {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.STRING, JsonToken.NUMBER -> nextString().takeIf { it.isNotEmpty() }
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> {
            skipValue()
            null
        }
    }
}

internal fun isUhdText(lowerText: String): Boolean =
    lowerText.contains("4k") || lowerText.contains("uhd") || lowerText.contains("2160")

internal fun matchesMovieLang(lowerTitle: String, langCode: String): Boolean {
    if (langCode == "ALL") return true
    val t = lowerTitle.trim()
    return when (langCode) {
        "EN" -> {
            val foreign =
                t.startsWith("ar ") || t.startsWith("ar|") || t.startsWith("ar-") || t.startsWith("[ar]") ||
                    t.startsWith("fr ") || t.startsWith("fr|") || t.startsWith("fr-") || t.startsWith("[fr]") ||
                    t.startsWith("es ") || t.startsWith("es|") || t.startsWith("es-") || t.startsWith("[es]") ||
                    t.startsWith("de ") || t.startsWith("de|") || t.startsWith("de-") || t.startsWith("[de]") ||
                    t.startsWith("tr ") || t.startsWith("tr|") || t.startsWith("tr-") || t.startsWith("[tr]") ||
                    t.startsWith("hi ") || t.startsWith("hi|") || t.startsWith("hi-") || t.startsWith("[hi]") ||
                    t.startsWith("ur ") || t.startsWith("ur|") || t.startsWith("ur-") || t.startsWith("[ur]") ||
                    t.contains("arabic") || t.contains("french") || t.contains("spanish") ||
                    t.contains("german") || t.contains("turkish") || t.contains("hindi")
            !foreign
        }
        "AR" -> t.startsWith("ar ") || t.startsWith("ar|") || t.startsWith("ar-") || t.startsWith("[ar]") || t.contains("arabic")
        "FR" -> t.startsWith("fr ") || t.startsWith("fr|") || t.startsWith("fr-") || t.startsWith("[fr]") || t.contains("french")
        "ES" -> t.startsWith("es ") || t.startsWith("es|") || t.startsWith("es-") || t.startsWith("[es]") || t.contains("spanish")
        "DE" -> t.startsWith("de ") || t.startsWith("de|") || t.startsWith("de-") || t.startsWith("[de]") || t.contains("german")
        "TR" -> t.startsWith("tr ") || t.startsWith("tr|") || t.startsWith("tr-") || t.startsWith("[tr]") || t.contains("turkish")
        "HI" -> t.startsWith("hi ") || t.startsWith("hi|") || t.startsWith("hi-") || t.startsWith("[hi]") || t.contains("hindi")
        else -> true
    }
}

class Api(host: String, username: String, password: String) {
    private val base: String
    private val u = username.trim()
    private val p = password.trim()

    init {
        var h = host.trim()
        if (!h.lowercase().startsWith("http")) h = "http://$h"
        while (h.endsWith("/")) h = h.dropLast(1)
        base = h
    }

    private fun apiUrl(action: String? = null, extra: List<Pair<String, String>> = emptyList()): String {
        val sb = StringBuilder("$base/player_api.php?username=${enc(u)}&password=${enc(p)}")
        if (action != null) sb.append("&action=").append(enc(action))
        for ((k, v) in extra) sb.append("&").append(k).append("=").append(enc(v))
        return sb.toString()
    }

    suspend fun login(): Boolean = withContext(Dispatchers.IO) {
        val json = JSONObject(httpGet(apiUrl()))
        json.optJSONObject("user_info")?.opt("auth")?.toString() == "1"
    }

    suspend fun categories(kind: Kind): List<Category> {
        val text = withContext(Dispatchers.IO) { httpGet(apiUrl(kind.catAction)) }
        return withContext(Dispatchers.Default) {
            val arr = JSONArray(text)
            val out = ArrayList<Category>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.str("category_id") ?: continue
                out.add(Category(id, o.str("category_name") ?: "Unnamed"))
            }
            out
        }
    }

    suspend fun items(kind: Kind, categoryId: String?): List<Item> {
        val out = ArrayList<Item>()
        streamItems(
            kind = kind,
            categoryId = categoryId,
            skipUhd = false,
            movieLang = "ALL"
        ) { out.add(it) }
        return out
    }

    suspend fun streamItems(
        kind: Kind,
        categoryId: String?,
        skipUhd: Boolean,
        movieLang: String,
        onItem: (Item) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val extra = if (categoryId != null) listOf("category_id" to categoryId) else emptyList()
        val conn = URL(apiUrl(kind.itemAction, extra)).openConnection() as HttpURLConnection
        var count = 0
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")

            JsonReader(InputStreamReader(conn.inputStream.buffered(32_768), Charsets.UTF_8)).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) return@withContext 0
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    reader.beginObject()
                    var id: String? = null
                    var name: String? = null
                    var ext: String? = null
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "stream_id", "series_id" -> {
                                val v = reader.nextScalar()
                                if (id == null && v != null) id = v
                            }
                            "name" -> name = reader.nextScalar()
                            "container_extension" -> ext = reader.nextScalar()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    if (id != null) {
                        val safeName = (name ?: "Unknown").replace('\n', ' ').replace('\r', ' ')
                        val lower = safeName.lowercase()
                        if (kind != Kind.LIVE && skipUhd && isUhdText(lower)) continue
                        if (kind == Kind.MOVIES && !matchesMovieLang(lower, movieLang)) continue
                        onItem(Item(id, safeName, ext ?: "mp4", lower))
                        count++
                    }
                }
                reader.endArray()
            }
        } finally {
            conn.disconnect()
        }
        count
    }

    suspend fun episodes(seriesId: String): List<Episode> {
        val text = withContext(Dispatchers.IO) {
            httpGet(apiUrl("get_series_info", listOf("series_id" to seriesId)))
        }
        return withContext(Dispatchers.Default) {
            val root = JSONObject(text)
            val out = ArrayList<Episode>()

            fun add(raw: Any?, seasonHint: Int) {
                val o = raw as? JSONObject ?: return
                val id = o.str("id") ?: return
                val number = o.str("episode_num")?.toDoubleOrNull()?.toInt() ?: 0
                val season = o.str("season")?.toDoubleOrNull()?.toInt() ?: seasonHint
                out.add(
                    Episode(
                        id, season, number,
                        o.str("title") ?: "Episode $number",
                        o.str("container_extension") ?: "mp4"
                    )
                )
            }

            val eps = root.opt("episodes")
            if (eps is JSONObject) {
                val keys = eps.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = eps.optJSONArray(k) ?: continue
                    for (i in 0 until arr.length()) add(arr.opt(i), k.toIntOrNull() ?: 0)
                }
            } else if (eps is JSONArray) {
                for (i in 0 until eps.length()) {
                    val inner = eps.opt(i)
                    if (inner is JSONArray) {
                        for (j in 0 until inner.length()) add(inner.opt(j), i + 1)
                    } else {
                        add(inner, 0)
                    }
                }
            }
            out.sortedWith(compareBy<Episode>({ it.season }, { it.number }))
        }
    }

    fun liveUrl(item: Item) = "$base/live/$u/$p/${item.id}.ts"
    fun movieUrl(item: Item) = "$base/movie/$u/$p/${item.id}.${item.ext}"
    fun episodeUrl(ep: Episode) = "$base/series/$u/$p/${ep.id}.${ep.ext}"
}

class AppState(
    private val prefs: SharedPreferences,
    private val cacheDir: File? = null
) {
    constructor(prefs: SharedPreferences, context: Context) : this(prefs, context.cacheDir)

    var host by mutableStateOf(prefs.getString("host", "") ?: "")
    var backupHost by mutableStateOf(prefs.getString("backup_host", "") ?: "")
    var username by mutableStateOf(prefs.getString("user", "") ?: "")
    var password by mutableStateOf(prefs.getString("pass", "") ?: "")
    var dataSaver by mutableStateOf(prefs.getBoolean("data_saver", true))
    var liveBufferMs by mutableIntStateOf(prefs.getInt("live_buf_ms_v6", 5000))
    var movieLanguage by mutableStateOf(prefs.getString("movie_lang_v1", "ALL") ?: "ALL")

    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    var kind by mutableStateOf(Kind.LIVE)
    var query by mutableStateOf("")

    var items by mutableStateOf<List<Item>>(emptyList())
    var itemsKey by mutableStateOf("")
    var itemsQuery by mutableStateOf("")

    val categories = mutableStateMapOf<Kind, List<Category>>()
    val library = mutableStateMapOf<Kind, List<Item>>()
    val libraryLoading = mutableStateMapOf<Kind, Boolean>()
    var libraryError by mutableStateOf<String?>(null)
    val episodeCache = mutableStateMapOf<String, List<Episode>>()
    val continueWatching = mutableStateListOf<ContinueEntry>()
    val lastEpisodeBySeries = mutableStateMapOf<String, String>()

    private var loadedSearchSignature by mutableStateOf("")

    var api: Api? = null

    init {
        loadContinueWatching()
        loadLastEpisodes()
    }

    private fun currentSearchSignature(k: Kind): String {
        val lang = if (k == Kind.MOVIES) movieLanguage else "NA"
        val saver = if (k != Kind.LIVE && dataSaver) "1" else "0"
        return "${host.trim()}|${username.trim()}|${k.name}|$lang|$saver"
    }

    private fun cacheFileFor(k: Kind): File? {
        val dir = cacheDir ?: return null
        val sub = File(dir, "search_cache").apply { if (!exists()) mkdirs() }
        val lang = if (k == Kind.MOVIES) movieLanguage else "NA"
        val saver = if (k != Kind.LIVE && dataSaver) "1" else "0"
        val rawTag = "${host.trim()}_${username.trim()}_${k.name}_${lang}_$saver"
        val safeTag = rawTag.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
        return File(sub, "$safeTag.idx")
    }

    private suspend fun readDiskCache(k: Kind): List<Item>? = withContext(Dispatchers.IO) {
        val f = cacheFileFor(k) ?: return@withContext null
        if (!f.exists() || f.length() == 0L) return@withContext null
        try {
            val out = ArrayList<Item>()
            BufferedReader(FileReader(f), 32_768).use { br ->
                while (true) {
                    val line = br.readLine() ?: break
                    val p1 = line.indexOf('\t')
                    if (p1 <= 0) continue
                    val p2 = line.indexOf('\t', p1 + 1)
                    if (p2 <= p1) continue
                    val id = line.substring(0, p1)
                    val ext = line.substring(p1 + 1, p2)
                    val name = line.substring(p2 + 1)
                    if (name.isNotEmpty()) {
                        out.add(Item(id, name, ext, name.lowercase()))
                    }
                }
            }
            if (out.isEmpty()) null else out
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun writeDiskCache(k: Kind, list: List<Item>) = withContext(Dispatchers.IO) {
        val f = cacheFileFor(k) ?: return@withContext
        try {
            BufferedWriter(FileWriter(f, false), 32_768).use { bw ->
                for (item in list) {
                    bw.write(item.id)
                    bw.append('\t')
                    bw.write(item.ext)
                    bw.append('\t')
                    bw.write(item.name)
                    bw.newLine()
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun clearSearchCache(k: Kind? = null) {
        if (k != null) {
            library.remove(k)
            if (loadedSearchSignature.contains("|${k.name}|")) {
                loadedSearchSignature = ""
            }
            try {
                cacheFileFor(k)?.delete()
            } catch (_: Throwable) {
            }
        } else {
            library.clear()
            loadedSearchSignature = ""
            cacheDir?.let { dir ->
                try {
                    File(dir, "search_cache").deleteRecursively()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun loadLastEpisodes() {
        val raw = prefs.getString("last_ep_by_series_v1", null) ?: return
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    lastEpisodeBySeries[k] = v
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLastEpisodes() {
        val obj = JSONObject()
        for ((k, v) in lastEpisodeBySeries) {
            obj.put(k, v)
        }
        prefs.edit().putString("last_ep_by_series_v1", obj.toString()).apply()
    }

    fun setLastWatchedEpisode(seriesId: String, episodeId: String) {
        lastEpisodeBySeries[seriesId] = episodeId
        persistLastEpisodes()
    }

    fun nextEpisodeFor(seriesId: String?, currentEpisodeId: String?): Episode? {
        if (seriesId.isNullOrEmpty() || currentEpisodeId.isNullOrEmpty()) return null
        val list = episodeCache[seriesId] ?: return null
        val idx = list.indexOfFirst { it.id == currentEpisodeId }
        if (idx < 0 || idx + 1 >= list.size) return null
        return list[idx + 1]
    }

    private fun loadContinueWatching() {
        val raw = prefs.getString("continue_watching_v1", null) ?: return
        try {
            val arr = JSONArray(raw)
            val list = ArrayList<ContinueEntry>(arr.length())
            val seenSeries = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val title = o.optString("title", "")
                val url = o.optString("url", "")
                if (id.isEmpty() || url.isEmpty()) continue
                val sId = o.optString("seriesId", "").ifEmpty { null }
                val epId = o.optString("episodeId", "").ifEmpty { null }
                if (sId != null) {
                    if (seenSeries.contains(sId)) continue
                    seenSeries.add(sId)
                }
                list.add(
                    ContinueEntry(
                        id = id,
                        title = title,
                        url = url,
                        live = o.optBoolean("live", false),
                        positionMs = o.optLong("positionMs", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        seriesId = sId,
                        seriesName = o.optString("seriesName", "").ifEmpty { null },
                        episodeId = epId,
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
            continueWatching.clear()
            continueWatching.addAll(list.sortedByDescending { it.updatedAt })
        } catch (_: Exception) {
        }
    }

    private fun persistContinueWatching() {
        val arr = JSONArray()
        for (e in continueWatching.take(20)) {
            val o = JSONObject()
            o.put("id", e.id)
            o.put("title", e.title)
            o.put("url", e.url)
            o.put("live", e.live)
            o.put("positionMs", e.positionMs)
            o.put("durationMs", e.durationMs)
            o.put("seriesId", e.seriesId ?: "")
            o.put("seriesName", e.seriesName ?: "")
            o.put("episodeId", e.episodeId ?: "")
            o.put("updatedAt", e.updatedAt)
            arr.put(o)
        }
        prefs.edit().putString("continue_watching_v1", arr.toString()).apply()
    }

    fun recordProgress(
        id: String,
        title: String,
        url: String,
        live: Boolean,
        positionMs: Long,
        durationMs: Long,
        seriesId: String? = null,
        seriesName: String? = null,
        episodeId: String? = null
    ) {
        if (live || positionMs < 5_000L) return
        if (seriesId != null && episodeId != null) {
            setLastWatchedEpisode(seriesId, episodeId)
        }
        val finished = durationMs > 0L && positionMs >= durationMs - 15_000L
        continueWatching.removeAll {
            it.id == id || (seriesId != null && it.seriesId == seriesId)
        }
        if (!finished) {
            continueWatching.add(
                0,
                ContinueEntry(
                    id = id,
                    title = title,
                    url = url,
                    live = false,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    seriesId = seriesId,
                    seriesName = seriesName,
                    episodeId = episodeId,
                    updatedAt = System.currentTimeMillis()
                )
            )
            while (continueWatching.size > 20) {
                continueWatching.removeAt(continueWatching.lastIndex)
            }
        }
        persistContinueWatching()
    }

    private fun persistHosts() {
        prefs.edit()
            .putString("host", host)
            .putString("backup_host", backupHost)
            .apply()
    }

    fun swapHosts() {
        if (backupHost.isBlank()) return
        val oldPrimary = host
        host = backupHost
        backupHost = oldPrimary
        persistHosts()
        categories.clear()
        library.clear()
        episodeCache.clear()
        loadedSearchSignature = ""
        items = emptyList()
        itemsKey = ""
        error = null
        if (api != null) {
            api = Api(host, username, password)
        }
    }

    suspend fun login(): Boolean {
        loading = true
        error = null
        try {
            val a = Api(host, username, password)
            if (!a.login()) {
                error = "Login failed. Check the URL, username and password."
                return false
            }
            api = a
            prefs.edit()
                .putString("host", host)
                .putString("backup_host", backupHost)
                .putString("user", username)
                .putString("pass", password)
                .apply()
            categories[Kind.LIVE] = a.categories(Kind.LIVE)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Could not connect: ${e.message}"
            return false
        } finally {
            loading = false
        }
    }

    suspend fun loadCategories(k: Kind) {
        val a = api ?: return
        if (categories[k] != null) return
        try {
            categories[k] = a.categories(k)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Categories failed: ${e.message}"
        }
    }

    suspend fun loadItems(k: Kind, cat: Category) {
        val a = api ?: return
        val key = "${k.name}:${cat.id}"
        if (itemsKey == key && items.isNotEmpty()) return
        loading = true
        error = null
        items = emptyList()
        itemsQuery = ""
        try {
            items = a.items(k, cat.id)
            itemsKey = key
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Loading failed: ${e.message}"
        } finally {
            loading = false
        }
    }

    suspend fun loadLibrary(k: Kind, forceRefresh: Boolean = false) {
        val a = api ?: return
        val sig = currentSearchSignature(k)
        if (!forceRefresh && !library[k].isNullOrEmpty() && loadedSearchSignature == sig) {
            return
        }
        if (libraryLoading[k] == true) return
        libraryLoading[k] = true
        libraryError = null
        try {
            if (!forceRefresh) {
                val cached = readDiskCache(k)
                if (!cached.isNullOrEmpty()) {
                    library[k] = cached
                    loadedSearchSignature = sig
                    return
                }
            }

            val skipUhd = k != Kind.LIVE && dataSaver
            val lang = if (k == Kind.MOVIES) movieLanguage else "ALL"
            val collected = LinkedHashMap<String, Item>()

            val streamCount = try {
                a.streamItems(
                    kind = k,
                    categoryId = null,
                    skipUhd = skipUhd,
                    movieLang = lang
                ) { item ->
                    collected[item.id] = item
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                0
            }

            if (streamCount > 0 && collected.isNotEmpty()) {
                val list = collected.values.toList()
                library[k] = list
                loadedSearchSignature = sig
                writeDiskCache(k, list)
                return
            }

            val cats = categories[k] ?: a.categories(k).also { categories[k] = it }
            if (cats.isNotEmpty()) {
                for (c in cats) {
                    try {
                        a.streamItems(
                            kind = k,
                            categoryId = c.id,
                            skipUhd = skipUhd,
                            movieLang = lang
                        ) { item ->
                            collected[item.id] = item
                        }
                        if (collected.size % 250 == 0 && collected.isNotEmpty()) {
                            library[k] = collected.values.toList()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }

            if (collected.isNotEmpty()) {
                val list = collected.values.toList()
                library[k] = list
                loadedSearchSignature = sig
                writeDiskCache(k, list)
            } else {
                libraryError = "No matching ${k.label.lowercase()} found."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            libraryError = "Could not load the search list: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            libraryLoading[k] = false
        }
    }

    fun selectMovieLanguage(langCode: String) {
        movieLanguage = langCode
        prefs.edit().putString("movie_lang_v1", langCode).apply()
        library.remove(Kind.MOVIES)
    }

    fun setSaver(v: Boolean) {
        dataSaver = v
        prefs.edit().putBoolean("data_saver", v).apply()
        library.remove(Kind.MOVIES)
        library.remove(Kind.SERIES)
    }

    fun setLiveBuffer(ms: Int) {
        liveBufferMs = ms
        prefs.edit().putInt("live_buf_ms_v6", ms).apply()
    }

    fun logout() {
        api = null
        categories.clear()
        library.clear()
        episodeCache.clear()
        loadedSearchSignature = ""
        items = emptyList()
        itemsKey = ""
        query = ""
    }
}
