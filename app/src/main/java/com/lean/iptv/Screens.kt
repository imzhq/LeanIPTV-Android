package com.lean.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

// Blended multi-color palette (indigo, plum/violet, slate-teal, warm rose/amber accents)
private val BlendedBackdrop = Brush.linearGradient(
    colors = listOf(
        Color(0xFF19223E), // deep twilight indigo
        Color(0xFF281C3D), // rich blended plum/violet
        Color(0xFF162B38), // deep ocean slate-teal
        Color(0xFF231D35)  // soft dusk mauve-indigo
    ),
    start = Offset(0f, 0f),
    end = Offset(1100f, 1800f)
)

private val CardSurface = Color(0xB81D2338)
private val CardSurfaceActive = Color(0xCC2A3556)
private val BadgeSurface = Color(0xB3282E47)
private val BorderSoft = Color(0x557B8EC2)
private val BorderHighlight = Color(0x99A6B8EB)
private val TextPrimary = Color(0xFFF6F8FC)
private val TextSecondary = Color(0xFFC2CAE0)
private val TextMuted = Color(0xFF98A3C2)
private val AccentLavender = Color(0xFFC9D4F8)
private val AccentWarm = Color(0xFFF0C68B)
private val AccentCoral = Color(0xFFF08A93)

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
private fun blendedFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedContainerColor = CardSurface,
    unfocusedContainerColor = CardSurface,
    focusedBorderColor = AccentLavender,
    unfocusedBorderColor = BorderSoft,
    focusedLabelColor = AccentLavender,
    unfocusedLabelColor = TextSecondary,
    cursorColor = AccentLavender
)

@Composable
private fun blendedChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = CardSurface,
    labelColor = TextSecondary,
    selectedContainerColor = CardSurfaceActive,
    selectedLabelColor = TextPrimary
)

@Composable
private fun blendedChipBorder(selected: Boolean) = FilterChipDefaults.filterChipBorder(
    enabled = true,
    selected = selected,
    borderColor = BorderSoft,
    selectedBorderColor = BorderHighlight
)

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = TextMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp
    )
}

@Composable
fun ListRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, BorderSoft, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Text("›", color = AccentLavender, fontSize = 20.sp)
    }
}

// MARK: Login

@Composable
fun LoginScreen(state: AppState, onLogin: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(BlendedBackdrop)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionLabel("Personal Media Client")
            Text(
                "Lean IPTV",
                color = TextPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            Text(
                "Sign in with your Xtream credentials to browse live TV, films, and series.",
                color = TextSecondary,
                fontSize = 14.sp
            )
        }

        Spacer(Modifier.height(4.dp))

        OutlinedTextField(
            value = state.host,
            onValueChange = { state.host = it },
            label = { Text("Primary Xtream URL") },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.backupHost,
            onValueChange = { state.backupHost = it },
            label = { Text("Backup Xtream URL (optional)") },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.username,
            onValueChange = { state.username = it },
            label = { Text("Username") },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { state.password = it },
            label = { Text("Password") },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )

        state.error?.let {
            Surface(
                color = Color(0x33F08A93),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = it,
                    color = AccentCoral,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Button(
            onClick = onLogin,
            enabled = !state.loading && state.host.isNotBlank() &&
                state.username.isNotBlank() && state.password.isNotBlank(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AccentLavender,
                contentColor = Color(0xFF15192B),
                disabledContainerColor = CardSurface,
                disabledContentColor = TextMuted
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF15192B))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = if (state.loading) "Signing in..." else "Log in",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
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
            .background(BlendedBackdrop)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Lean IPTV",
                color = TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                modifier = Modifier.weight(1f)
            )
            if (state.backupHost.isNotBlank()) {
                TextButton(onClick = { state.swapHosts() }) {
                    Text("Swap URL", color = AccentLavender, fontSize = 13.sp)
                }
            }
            TextButton(onClick = onLogout) {
                Text("Log out", color = AccentCoral, fontSize = 13.sp)
            }
        }

        if (q.isEmpty() && state.continueWatching.isNotEmpty()) {
            SectionLabel("Continue Watching")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(state.continueWatching, key = { it.id }) { entry ->
                    val ratio = if (entry.durationMs > 0L) {
                        (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Column(
                        Modifier
                            .size(width = 204.dp, height = 88.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardSurface)
                            .border(1.dp, BorderSoft, RoundedCornerShape(14.dp))
                            .clickable { onContinue(entry) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            entry.title,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val sub = if (entry.durationMs > 0L) {
                                "${formatMin(entry.positionMs)} / ${formatMin(entry.durationMs)}"
                            } else {
                                "Resume at ${formatMin(entry.positionMs)}"
                            }
                            Text(sub, color = TextSecondary, fontSize = 11.sp, maxLines = 1)
                            if (ratio > 0f) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(BadgeSurface)
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(ratio)
                                            .height(3.dp)
                                            .clip(CircleShape)
                                            .background(AccentWarm)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in Kind.entries) {
                val selected = k == kind
                FilterChip(
                    selected = selected,
                    onClick = {
                        state.kind = k
                        state.query = ""
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = blendedChipColors(),
                    border = blendedChipBorder(selected),
                    label = {
                        Text(
                            k.label,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                )
            }
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            label = { Text("Search all ${kind.label.lowercase()}") },
            modifier = Modifier.fillMaxWidth()
        )

        if (kind == Kind.LIVE) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, BorderSoft, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Live cache", color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                for (sec in listOf(2, 5, 7)) {
                    val ms = sec * 1000
                    val selected = state.liveBufferMs == ms
                    FilterChip(
                        selected = selected,
                        onClick = { state.setLiveBuffer(ms) },
                        shape = RoundedCornerShape(10.dp),
                        colors = blendedChipColors(),
                        border = blendedChipBorder(selected),
                        label = { Text("${sec}s") }
                    )
                }
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, BorderSoft, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Data saver", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Hides 4K/UHD titles", color = TextSecondary, fontSize = 12.sp)
                }
                Switch(
                    checked = state.dataSaver,
                    onCheckedChange = { state.setSaver(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF15192B),
                        checkedTrackColor = AccentLavender,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = BadgeSurface,
                        uncheckedBorderColor = BorderSoft
                    )
                )
            }
        }

        if (q.isEmpty()) {
            state.error?.let { Text(it, color = AccentCoral, fontSize = 12.sp) }
            SectionLabel("${kind.label} Categories (${cats.size})")
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(cats) { c -> ListRow(c.name) { onCategory(c) } }
            }
        } else {
            if (state.libraryLoading[kind] == true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentLavender)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Loading the full list (first search only)...",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            } else if (state.libraryError != null && lib == null) {
                Text(state.libraryError ?: "", color = AccentCoral, fontSize = 12.sp)
            } else {
                SectionLabel(
                    if (found.size > 300) "${found.size} Results · Showing First 300"
                    else "${found.size} Results"
                )
            }
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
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
            .background(BlendedBackdrop)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionLabel(kind.label)
            Text(
                category.name,
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("${shown.size} Items")
            if (state.loading) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AccentLavender)
            }
        }
        OutlinedTextField(
            value = state.itemsQuery,
            onValueChange = { state.itemsQuery = it },
            singleLine = true,
            colors = blendedFieldColors(),
            shape = RoundedCornerShape(14.dp),
            label = { Text("Search this category") },
            modifier = Modifier.fillMaxWidth()
        )
        state.error?.let { Text(it, color = AccentCoral, fontSize = 12.sp) }
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 16.dp),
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
            .background(BlendedBackdrop)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionLabel("Series")
            Text(
                series.name,
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Season $selectedSeason · ${seasonEpisodes.size} Episodes (${episodes.size} Total)")
            if (loading) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AccentLavender)
            }
        }

        if (seasonNumbers.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasonNumbers, key = { it }) { sNum ->
                    val epCount = groupedBySeason[sNum]?.size ?: 0
                    val selected = sNum == selectedSeason
                    FilterChip(
                        selected = selected,
                        onClick = { selectedSeason = sNum },
                        shape = RoundedCornerShape(12.dp),
                        colors = blendedChipColors(),
                        border = blendedChipBorder(selected),
                        label = {
                            Text(
                                "Season $sNum ($epCount)",
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
        }

        if (!loading && episodes.isEmpty() && error == null) {
            Text("No episodes found", color = TextSecondary, fontSize = 13.sp)
        }
        error?.let { Text(it, color = AccentCoral, fontSize = 12.sp) }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(seasonEpisodes, key = { it.id }) { ep ->
                val isLast = ep.id == lastSelectedId
                val mediaId = "ep_${series.id}_${ep.id}"
                val savedEntry = state.continueWatching.firstOrNull { it.id == mediaId }
                val cardBg = if (isLast) CardSurfaceActive else CardSurface
                val cardBorder = if (isLast) BorderHighlight else BorderSoft

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
                        .clickable {
                            state.setLastWatchedEpisode(series.id, ep.id)
                            onEpisode(ep)
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(BadgeSurface)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "E${ep.number}",
                            color = AccentLavender,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            ep.title,
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = when {
                            savedEntry != null && savedEntry.positionMs > 0L ->
                                "S${ep.season} · Resume at ${formatMin(savedEntry.positionMs)}"
                            isLast -> "S${ep.season} · Last watched"
                            else -> "Season ${ep.season}"
                        }
                        Text(
                            meta,
                            color = if (isLast) AccentWarm else TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}
