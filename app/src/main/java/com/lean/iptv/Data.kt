package com.lean.iptv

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

private fun httpGet(url: String, timeoutMs: Int = 25000): String {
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

private fun JsonReader.nextScalarAsString(): String? {
    return when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.STRING -> nextString().takeIf { it.isNotEmpty() }
        JsonToken.NUMBER -> nextString().takeIf { it.isNotEmpty() }
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> {
            skipValue()
            null
        }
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

    suspend fun items(kind: Kind, categoryId: String?): List<Item> = withContext(Dispatchers.IO) {
        val extra = if (categoryId != null) listOf("category_id" to categoryId) else emptyList()
        val conn = URL(apiUrl(kind.itemAction, extra)).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 25_000
            conn.readTimeout = 90_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")

            val out = ArrayList<Item>()
            JsonReader(InputStreamReader(conn.inputStream.buffered(32_768), Charsets.UTF_8)).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                    return@withContext emptyList()
                }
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
                                val v = reader.nextScalarAsString()
                                if (id == null && v != null) id = v
                            }
                            "name" -> name = reader.nextScalarAsString()
                            "container_extension" -> ext = reader.nextScalarAsString()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    if (id != null) {
                        val safeName = name ?: "Unknown"
                        out.add(Item(id, safeName, ext ?: "mp4", safeName.lowercase()))
                    }
                }
                reader.endArray()
            }
            out
        } finally {
            conn.disconnect()
        }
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

class AppState(private val prefs: SharedPreferences) {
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

    var api: Api? = null

    init {
        loadContinueWatching()
        loadLastEpisodes()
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

    suspend fun loadLibrary(k: Kind) {
        val a = api ?: return
        if (!library[k].isNullOrEmpty() || libraryLoading[k] == true) return
        libraryLoading[k] = true
        libraryError = null
        try {
            val fullList = a.items(k, null)
            if (fullList.isNotEmpty()) {
                library[k] = fullList
                return
            }
            val cats = categories[k] ?: a.categories(k).also { categories[k] = it }
            if (cats.isNotEmpty()) {
                val merged = LinkedHashMap<String, Item>()
                for (c in cats) {
                    try {
                        for (item in a.items(k, c.id)) {
                            merged[item.id] = item
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
                if (merged.isNotEmpty()) {
                    library[k] = merged.values.toList()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val cats = categories[k].orEmpty()
            if (cats.isNotEmpty()) {
                try {
                    val merged = LinkedHashMap<String, Item>()
                    for (c in cats) {
                        try {
                            for (item in a.items(k, c.id)) {
                                merged[item.id] = item
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                        }
                    }
                    if (merged.isNotEmpty()) {
                        library[k] = merged.values.toList()
                        return
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            libraryError = "Could not load the search list: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            libraryLoading[k] = false
        }
    }

    fun setMovieLanguage(langCode: String) {
        movieLanguage = langCode
        prefs.edit().putString("movie_lang_v1", langCode).apply()
    }

    fun setSaver(v: Boolean) {
        dataSaver = v
        prefs.edit().putBoolean("data_saver", v).apply()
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
        items = emptyList()
        itemsKey = ""
        query = ""
    }
}
