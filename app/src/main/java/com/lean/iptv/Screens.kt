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
    val rawQuery = state.query.trim()
    var debouncedQuery by remember(kind) { mutableStateOf(rawQuery) }

    LaunchedEffect(kind) {
        state.loadCategories(kind)
        state.loadLibrary(kind)
    }

    LaunchedEffect(rawQuery, kind) {
        if (rawQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            kotlinx.coroutines.delay(180L)
            debouncedQuery = rawQuery
        }
    }

    val lib = state.library[kind]
    val words = remember(debouncedQuery) {
        debouncedQuery.lowercase().split(" ").filter { it.isNotEmpty() }
    }
    val found = remember(lib, debouncedQuery, state.dataSaver, kind) {
        if (debouncedQuery.isEmpty() || lib == null) {
            emptyList()
        } else {
            val result = ArrayList<Item>(minOf(lib.size, 300))
            for (item in lib) {
                if (kind != Kind.LIVE && state.dataSaver && isUhd(item.key)) continue
                var matchesAll = true
                for (w in words) {
                    if (!item.key.contains(w)) {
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
                    Text("Swap URL", color = AccentTeal, fontSize = 13.sp)
                }
            }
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
            if (state.libraryLoading[kind] == true && lib == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentTeal)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Loading the full list (first search only)...",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            } else if (state.libraryError != null && lib == null) {
                Text(state.libraryError ?: "", color = AccentSoftRed, fontSize = 12.sp)
            } else {
                SectionLabel(
                    if (found.size >= 300) "Showing First 300 Matches"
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
                items(found) { item -> ListRow(item.name) { onItem(item) } }
            }
        }
    }
}
