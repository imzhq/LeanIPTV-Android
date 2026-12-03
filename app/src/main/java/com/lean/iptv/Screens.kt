package com.lean.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

fun isUhd(key: String): Boolean =
    key.contains("4k") || key.contains("uhd") || key.contains("2160")

private fun formatMin(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun parseSeasonNum(rawSeason: Any?): Int {
    when (rawSeason) {
        null -> return 1
        is Number -> return rawSeason.toInt()
    }
    val trimmed = rawSeason.toString().trim()
    if (trimmed.isEmpty()) return 1
    trimmed.toIntOrNull()?.let { return it }
    val match = Regex("""(?:season\s*|s\s*)(\d+)""", RegexOption.IGNORE_CASE).find(trimmed)
    if (match != null) {
        return match.groupValues[1].toIntOrNull() ?: 1
    }
    val digits = Regex("""\d+""").find(trimmed)?.value?.toIntOrNull()
    return digits ?: 1
}

@Composable
fun ListRow(text: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF262626))
            .clickable { onClick() }
            .padding(16.dp)
    ) {
        Text(text, color = Color.White)
    }
}

// MARK: Login

@Composable
fun LoginScreen(state: AppState, onLogin: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Lean IPTV", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = state.host,
            onValueChange = { state.host = it },
            label = { Text("Private / Primary Xtream URL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.backupHost,
            onValueChange = { state.backupHost = it },
            label = { Text("Public / Backup Xtream URL (optional)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.username,
            onValueChange = { state.username = it },
            label = { Text("Your username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { state.password = it },
            label = { Text("Your password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )

        state.error?.let { Text(it, color = Color.Red, fontSize = 13.sp) }

        Button(
            onClick = onLogin,
            enabled = !state.loading && state.host.isNotBlank() &&
                state.username.isNotBlank() && state.password.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            }
            Text(if (state.loading) "  Logging in..." else "Log in")
        }
    }
}

// MARK: Home (continue watching, tabs, search, categories)

@Composable
fun HomeScreen(
    state: AppState,
    onCategory: (Category) -> Unit,
    onItem: (Item) -> Unit,
    onContinue: (ContinueEntry) -> Unit,
    onLogout: () -> Unit
) {
    val kind = state.kind
    val cats = state.categories[kind] ?: emptyList()
    val q = state.query.trim()

    LaunchedEffect(kind) { state.loadCategories(kind) }
    LaunchedEffect(kind, q.isNotEmpty()) {
        if (q.isNotEmpty()) state.loadLibrary(kind)
    }

    val lib = state.library[kind]
    val words = q.lowercase().split(" ").filter { it.isNotEmpty() }
    val found = remember(lib, q, state.dataSaver, kind) {
        if (q.isEmpty() || lib == null) {
            emptyList()
        } else {
            lib.filter { item ->
                (kind == Kind.LIVE || !state.dataSaver || !isUhd(item.key)) &&
                    words.all { w -> item.key.contains(w) }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Lean IPTV",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (state.backupHost.isNotBlank()) {
                TextButton(onClick = { state.swapHosts() }) {
                    Text("Swap URL", color = Color.LightGray)
                }
            }
            TextButton(onClick = onLogout) { Text("Log out", color = Color.Red) }
        }

        if (q.isEmpty() && state.continueWatching.isNotEmpty()) {
            Text("CONTINUE WATCHING", color = Color.Gray, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.continueWatching, key = { it.id }) { entry ->
                    Column(
                        Modifier
                            .size(width = 180.dp, height = 74.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF262626))
                            .clickable { onContinue(entry) }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            entry.title,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = if (entry.durationMs > 0L) {
                            "${formatMin(entry.positionMs)} / ${formatMin(entry.durationMs)}"
                        } else {
                            "Resume at ${formatMin(entry.positionMs)}"
                        }
                        Text(sub, color = Color.LightGray, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in Kind.entries) {
                FilterChip(
                    selected = k == kind,
                    onClick = {
                        state.kind = k
                        state.query = ""
                    },
                    label = { Text(k.label) }
                )
            }
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            singleLine = true,
            label = { Text("Search all ${kind.label.lowercase()}") },
            modifier = Modifier.fillMaxWidth()
        )

        if (kind == Kind.LIVE) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Live cache:", color = Color.Gray, fontSize = 12.sp)
                for (sec in listOf(2, 5, 7)) {
                    val ms = sec * 1000
                    FilterChip(
                        selected = state.liveBufferMs == ms,
                        onClick = { state.setLiveBuffer(ms) },
                        label = { Text("${sec}s") }
                    )
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Data saver", color = Color.White)
                    Text("Hides 4K/UHD titles", color = Color.Gray, fontSize = 12.sp)
                }
                Switch(checked = state.dataSaver, onCheckedChange = { state.setSaver(it) })
            }
        }

        if (q.isEmpty()) {
            state.error?.let { Text(it, color = Color.Red, fontSize = 12.sp) }
            Text(
                "${kind.label.uppercase()} CATEGORIES (${cats.size})",
                color = Color.Gray,
                fontSize = 13.sp
            )
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(cats) { c -> ListRow(c.name) { onCategory(c) } }
            }
        } else {
            if (state.libraryLoading[kind] == true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    Text(
                        "  Loading the full list (first search only)...",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            } else if (state.libraryError != null && lib == null) {
                Text(state.libraryError ?: "", color = Color.Red, fontSize = 12.sp)
            } else {
                Text(
                    if (found.size > 300) "${found.size} RESULTS · showing the first 300, keep typing to narrow"
                    else "${found.size} RESULTS",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(found.take(300)) { item -> ListRow(item.name) { onItem(item) } }
            }
        }
    }
}

// MARK: One category

@Composable
fun ItemsScreen(state: AppState, kind: Kind, category: Category, onItem: (Item) -> Unit) {
    LaunchedEffect(category.id) { state.loadItems(kind, category) }

    val q = state.itemsQuery.trim().lowercase()
    val shown = remember(state.items, q, state.dataSaver) {
        state.items.filter { item ->
            (kind == Kind.LIVE || !state.dataSaver || !isUhd(item.key)) &&
                (q.isEmpty() || item.key.contains(q))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(category.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${shown.size} ITEMS", color = Color.Gray, fontSize = 13.sp)
            if (state.loading) {
                CircularProgressIndicator(
                    Modifier
                        .padding(start = 8.dp)
                        .size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
            }
        }
        OutlinedTextField(
            value = state.itemsQuery,
            onValueChange = { state.itemsQuery = it },
            singleLine = true,
            label = { Text("Search this category") },
            modifier = Modifier.fillMaxWidth()
        )
        state.error?.let { Text(it, color = Color.Red, fontSize = 12.sp) }
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(shown) { item -> ListRow(item.name) { onItem(item) } }
        }
    }
}

// MARK: Episodes

@Composable
fun EpisodesScreen(state: AppState, series: Item, onEpisode: (Episode) -> Unit) {
    var loading by remember { mutableStateOf(state.episodeCache[series.id] == null) }
    var error by remember { mutableStateOf<String?>(null) }
    val lastSelectedId = state.lastEpisodeBySeries[series.id]
    val listState = remember(series.id) { LazyListState() }

    LaunchedEffect(series.id) {
        if (state.episodeCache[series.id] == null) {
            loading = true
            error = null
            try {
                state.episodeCache[series.id] = state.api?.episodes(series.id) ?: emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Episodes failed: ${e.message}"
            }
            loading = false
        }
    }

    val episodes = state.episodeCache[series.id] ?: emptyList()
    val groupedBySeason = remember(episodes) {
        episodes
            .groupBy { parseSeasonNum(it.season) }
            .toSortedMap()
    }
    val seasonNumbers = remember(groupedBySeason) { groupedBySeason.keys.toList() }

    var selectedSeason by remember(series.id) { mutableIntStateOf(1) }

    LaunchedEffect(series.id, seasonNumbers, lastSelectedId) {
        if (seasonNumbers.isNotEmpty()) {
            val lastEp = lastSelectedId?.let { id -> episodes.firstOrNull { it.id == id } }
            val targetSeason = when {
                lastEp != null -> parseSeasonNum(lastEp.season)
                selectedSeason in seasonNumbers -> selectedSeason
                else -> seasonNumbers.first()
            }
            selectedSeason = targetSeason
        }
    }

    val seasonEpisodes = groupedBySeason[selectedSeason] ?: emptyList()

    LaunchedEffect(series.id, selectedSeason, seasonEpisodes.size, lastSelectedId) {
        if (seasonEpisodes.isNotEmpty() && lastSelectedId != null) {
            val idx = seasonEpisodes.indexOfFirst { it.id == lastSelectedId }
            if (idx >= 0) {
                listState.scrollToItem(idx)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(series.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "SEASON $selectedSeason · ${seasonEpisodes.size} EPISODES (${episodes.size} TOTAL)",
                color = Color.Gray,
                fontSize = 13.sp
            )
            if (loading) {
                CircularProgressIndicator(
                    Modifier
                        .padding(start = 8.dp)
                        .size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
            }
        }

        if (seasonNumbers.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasonNumbers, key = { it }) { sNum ->
                    val epCount = groupedBySeason[sNum]?.size ?: 0
                    FilterChip(
                        selected = sNum == selectedSeason,
                        onClick = { selectedSeason = sNum },
                        label = { Text("Season $sNum ($epCount)") }
                    )
                }
            }
        }

        if (!loading && episodes.isEmpty() && error == null) {
            Text("No episodes found", color = Color.Gray, fontSize = 13.sp)
        }
        error?.let { Text(it, color = Color.Red, fontSize = 12.sp) }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(seasonEpisodes, key = { it.id }) { ep ->
                val isLast = ep.id == lastSelectedId
                val mediaId = "ep_${series.id}_${ep.id}"
                val savedEntry = state.continueWatching.firstOrNull { it.id == mediaId }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isLast) Color(0xFF333B4D) else Color(0xFF262626))
                        .clickable {
                            state.setLastWatchedEpisode(series.id, ep.id)
                            onEpisode(ep)
                        }
                        .padding(16.dp)
                ) {
                    val suffix = when {
                        savedEntry != null && savedEntry.positionMs > 0L ->
                            " · Resume ${formatMin(savedEntry.positionMs)}"
                        isLast -> "  (Last watched)"
                        else -> ""
                    }
                    Text(
                        "S${ep.season} E${ep.number} · ${ep.title}$suffix",
                        color = Color.White
                    )
                }
            }
        }
    }
}
