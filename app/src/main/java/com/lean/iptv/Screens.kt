package com.lean.iptv

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BlendedBackdrop = Brush.linearGradient(
    colors = listOf(
        Color(0xFF1A2A3A),
        Color(0xFF1C353B),
        Color(0xFF233446),
        Color(0xFF2F2C27)
    ),
    start = Offset(0f, 0f),
    end = Offset(1050f, 1750f)
)

private val CardSurface = Color(0xB818232E)
private val CardSurfaceActive = Color(0xCC243847)
private val BadgeSurface = Color(0xB322323F)
private val BorderSoft = Color(0x557795A8)
private val BorderHighlight = Color(0x999EC2C4)
private val TextPrimary = Color(0xFFEEF2F6)
private val TextSecondary = Color(0xFFB8C4D0)
private val TextMuted = Color(0xFF8C9BA9)
private val AccentTeal = Color(0xFF9EC8C6)
private val AccentSand = Color(0xFFE5C59B)
private val AccentSoftRed = Color(0xFFE88D8D)

private data class LangOption(val code: String, val label: String)

private val movieLanguages = listOf(
    LangOption("ALL", "All"),
    LangOption("EN", "EN / English"),
    LangOption("AR", "AR / Arabic"),
    LangOption("FR", "FR / French"),
    LangOption("ES", "ES / Spanish"),
    LangOption("DE", "DE / German"),
    LangOption("TR", "TR / Turkish"),
    LangOption("HI", "HI / Hindi")
)

fun isUhd(key: String): Boolean = isUhdText(key)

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
    focusedBorderColor = AccentTeal,
    unfocusedBorderColor = BorderSoft,
    focusedLabelColor = AccentTeal,
    unfocusedLabelColor = TextSecondary,
    cursorColor = AccentTeal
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
private fun AppLogoBadge(modifier: Modifier = Modifier, sizeDp: Int = 38) {
    Image(
        painter = painterResource(R.drawable.lean_iptv_logo),
        contentDescription = "Lean IPTV logo",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, BorderSoft, RoundedCornerShape(12.dp))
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
        Text("›", color = AccentTeal, fontSize = 20.sp)
    }
}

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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AppLogoBadge(sizeDp = 76)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel("Personal Media Client")
                Text(
                    "Lean IPTV",
                    color = TextPrimary,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
            }
        }
        Text(
            "Sign in with your Xtream credentials to browse live TV, films, and series.",
            color = TextSecondary,
            fontSize = 14.sp
        )

        Spacer(Modifier.height(4.dp))

        OutlinedTextField(
            value = state.host,
            onValueChange = { state.host = it },
            label = { Text("Xtream URL") },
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
                color = Color(0x33E88D8D),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = it,
                    color = AccentSoftRed,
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
                containerColor = AccentTeal,
                contentColor = Color(0xFF101B21),
                disabledContainerColor = CardSurface,
                disabledContentColor = TextMuted
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF101B21))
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
    val rawQuery = state.query.trim()
    var debouncedQuery by remember(kind) { mutableStateOf(rawQuery) }
    var refreshTick by remember(kind) { mutableIntStateOf(0) }
    var autoRetryDone by remember(kind, state.movieLanguage, state.dataSaver) { mutableStateOf(false) }
    var langMenuExpanded by remember { mutableStateOf(false) }

    val activeLang = movieLanguages.firstOrNull { it.code == state.movieLanguage } ?: movieLanguages.first()
    val lib = state.library[kind]

    // Start loading categories + search index right when switching tabs so it's ready faster
    LaunchedEffect(kind, state.movieLanguage, state.dataSaver, refreshTick) {
        try {
            state.loadCategories(kind)
            if (lib.isNullOrEmpty() || refreshTick > 0) {
                state.loadLibrary(kind, forceRefresh = refreshTick > 0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    LaunchedEffect(rawQuery, kind) {
        if (rawQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(100L)
            debouncedQuery = rawQuery
        }
    }

    // Automatic single retry if user searches while list is empty and not currently loading
    LaunchedEffect(debouncedQuery, kind, lib?.size, state.libraryLoading[kind]) {
        if (debouncedQuery.isNotEmpty() &&
            lib.isNullOrEmpty() &&
            state.libraryLoading[kind] != true &&
            !autoRetryDone
        ) {
            autoRetryDone = true
            try {
                state.loadLibrary(kind, forceRefresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    val words = remember(debouncedQuery) {
        debouncedQuery.lowercase().split(" ").filter { it.isNotEmpty() }
    }
    val found = remember(lib, debouncedQuery, state.dataSaver, kind, state.movieLanguage) {
        if (debouncedQuery.isEmpty() || lib.isNullOrEmpty()) {
            emptyList()
        } else {
            val snapshot = lib.toList()
            val result = ArrayList<Item>(minOf(snapshot.size, 300))
            for (item in snapshot) {
                val k = item.key
                if (kind != Kind.LIVE && state.dataSaver && isUhdText(k)) continue
                if (kind == Kind.MOVIES && !matchesMovieLang(k, state.movieLanguage)) continue
                var matchesAll = true
                for (w in words) {
                    if (!k.contains(w)) {
                        matchesAll = false
                        break
                    }
                }
                if (matchesAll) {
                    result.add(item)
                    if (result.size >= 300) break
                }
            }
            result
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AppLogoBadge(sizeDp = 38)
            Text(
                "Lean IPTV",
                color = TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onLogout) {
                Text("Log out", color = AccentSoftRed, fontSize = 13.sp)
            }
        }

        if (rawQuery.isEmpty() && state.continueWatching.isNotEmpty()) {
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
                                            .background(AccentSand)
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
            if (kind == Kind.MOVIES) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, BorderSoft, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Movie language",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Box {
                        TextButton(onClick = { langMenuExpanded = true }) {
                            Text(
                                "${activeLang.label} ▾",
                                color = AccentSand,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        DropdownMenu(
                            expanded = langMenuExpanded,
                            onDismissRequest = { langMenuExpanded = false }
                        ) {
                            for (opt in movieLanguages) {
                                DropdownMenuItem(
                                    text = { Text(opt.label) },
                                    onClick = {
                                        state.selectMovieLanguage(opt.code)
                                        langMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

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
                        checkedThumbColor = Color(0xFF101B21),
                        checkedTrackColor = AccentTeal,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = BadgeSurface,
                        uncheckedBorderColor = BorderSoft
                    )
                )
            }
        }

        if (rawQuery.isEmpty()) {
            state.error?.let { Text(it, color = AccentSoftRed, fontSize = 12.sp) }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("${kind.label} Categories (${cats.size})")
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        autoRetryDone = false
                        state.clearSearchCache(kind)
                        refreshTick++
                    }
                ) {
                    Text("Refresh", color = AccentTeal, fontSize = 12.sp)
                }
            }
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
            if (state.libraryLoading[kind] == true && lib.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentTeal)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Indexing ${kind.label.lowercase()}...",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            } else if (state.libraryError != null && lib.isNullOrEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        state.libraryError ?: "",
                        color = AccentSoftRed,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            autoRetryDone = false
                            refreshTick++
                        }
                    ) {
                        Text("Retry", color = AccentTeal, fontSize = 12.sp)
                    }
                }
            } else if (lib.isNullOrEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Preparing ${kind.label.lowercase()} search...",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            autoRetryDone = false
                            refreshTick++
                        }
                    ) {
                        Text("Retry", color = AccentTeal, fontSize = 12.sp)
                    }
                }
            } else {
                val langTag = if (kind == Kind.MOVIES && state.movieLanguage != "ALL") " · ${state.movieLanguage}" else ""
                val indexingTag = if (state.libraryLoading[kind] == true) " (updating...)" else ""
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel(
                        if (found.size >= 300) "Showing First 300 Matches$langTag$indexingTag"
                        else "${found.size} Results$langTag$indexingTag"
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            autoRetryDone = false
                            state.clearSearchCache(kind)
                            refreshTick++
                        }
                    ) {
                        Text("Refresh", color = AccentTeal, fontSize = 12.sp)
                    }
                }
            }
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(
                    items = found,
                    key = { index, item -> "search_${kind.name}_${state.movieLanguage}_${debouncedQuery}_${item.id}_$index" }
                ) { _, item ->
                    ListRow(item.name) { onItem(item) }
                }
            }
        }
    }
}

@Composable
fun ItemsScreen(state: AppState, kind: Kind, category: Category, onItem: (Item) -> Unit) {
    LaunchedEffect(category.id) { state.loadItems(kind, category) }

    val q = state.itemsQuery.trim().lowercase()
    val shown = remember(state.items, q, state.dataSaver) {
        state.items.filter { item ->
            (kind == Kind.LIVE || !state.dataSaver || !isUhdText(item.key)) &&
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
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AccentTeal)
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
        state.error?.let { Text(it, color = AccentSoftRed, fontSize = 12.sp) }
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

@Composable
fun EpisodesScreen(state: AppState, series: Item, onEpisode: (Episode) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(state.episodeCache[series.id] == null) }
    var error by remember { mutableStateOf<String?>(null) }
    val lastSelectedId = state.lastEpisodeBySeries[series.id]
    val listState = remember(series.id) { LazyListState() }

    var activeDownloadId by remember(series.id) { mutableStateOf<String?>(null) }
    var downloadSpeedMbps by remember(series.id) { mutableFloatStateOf(0f) }
    var downloadStatus by remember(series.id) { mutableStateOf("") }
    val downloadedIds = remember(series.id) { mutableStateListOf<String>() }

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

    LaunchedEffect(series.id, episodes.size) {
        downloadedIds.clear()
        for (ep in episodes) {
            val mId = "ep_${series.id}_${ep.id}"
            if (OfflineDownloads.isDownloaded(context, mId)) {
                downloadedIds.add(ep.id)
            }
        }
    }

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

    fun triggerEpisodeDownload(ep: Episode) {
        val api = state.api ?: return
        val mediaId = "ep_${series.id}_${ep.id}"
        if (activeDownloadId != null || mediaId in downloadedIds || OfflineDownloads.isDownloaded(context, mediaId)) {
            return
        }
        val epUrl = api.episodeUrl(ep)
        activeDownloadId = ep.id
        downloadSpeedMbps = 0f
        downloadStatus = "S${ep.season}E${ep.number}: Starting..."

        scope.launch {
            val res = OfflineDownloads.downloadToDevice(context, mediaId, epUrl) { pct, dlMb, totMb, speed ->
                downloadSpeedMbps = speed
                downloadStatus = if (pct != null && totMb != null) {
                    String.format("S${ep.season}E${ep.number}: %d%% (%.1f / %.1f MB)", pct, dlMb, totMb)
                } else {
                    String.format("S${ep.season}E${ep.number}: %.1f MB", dlMb)
                }
            }
            activeDownloadId = null
            downloadSpeedMbps = 0f
            res.onSuccess {
                if (ep.id !in downloadedIds) downloadedIds.add(ep.id)
                downloadStatus = "S${ep.season}E${ep.number}: Saved offline"
            }.onFailure { err ->
                downloadStatus = "S${ep.season}E${ep.number}: Failed (${err.message ?: "error"})"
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
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AccentTeal)
            }
        }

        if (activeDownloadId != null || downloadStatus.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CardSurface)
                    .border(1.dp, BorderSoft, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    String.format("Download speed: %.1f Mbps", downloadSpeedMbps),
                    color = AccentSand,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (downloadStatus.isNotEmpty()) {
                    Text(
                        downloadStatus,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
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
        error?.let { Text(it, color = AccentSoftRed, fontSize = 12.sp) }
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
                val isSavedOffline = ep.id in downloadedIds || OfflineDownloads.isDownloaded(context, mediaId)
                val isDownloadingThis = activeDownloadId == ep.id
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
                            color = AccentTeal,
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
                            isSavedOffline -> "S${ep.season} · Offline ready"
                            savedEntry != null && savedEntry.positionMs > 0L ->
                                "S${ep.season} · Resume at ${formatMin(savedEntry.positionMs)}"
                            isLast -> "S${ep.season} · Last watched"
                            else -> "Season ${ep.season}"
                        }
                        Text(
                            meta,
                            color = if (isSavedOffline) AccentTeal else if (isLast) AccentSand else TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    TextButton(
                        onClick = { triggerEpisodeDownload(ep) },
                        enabled = !isSavedOffline && !isDownloadingThis && activeDownloadId == null
                    ) {
                        Text(
                            text = when {
                                isSavedOffline -> "Saved"
                                isDownloadingThis -> "DL..."
                                else -> "Download"
                            },
                            color = if (isSavedOffline) AccentTeal else AccentSand,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
