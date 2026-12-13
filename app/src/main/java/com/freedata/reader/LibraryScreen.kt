package com.freedata.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/**
 * The whole visible app. A grid of series with covers, unread badges and progress.
 *
 * There is no scan button, no URL field and no refresh action: the library fills itself. The only
 * controls are ways to look at what is already there.
 */
@Composable
fun LibraryScreen(
    series: List<Series>,
    onOpen: (Series) -> Unit,
    onSettings: () -> Unit,
    lastSyncAt: Long,
    coolingSources: Int,
    loading: Boolean,
    checkingNow: Boolean,
    onCheckNow: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var grid by rememberSaveable { mutableStateOf(true) }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val filtered = remember(series, query, unreadOnly) {
        val q = CatalogKeys.title(query)
        series.asSequence()
            .filter { !unreadOnly || it.unread > 0 }
            .filter { q.isEmpty() || it.key.contains(q) || (it.description?.lowercase()?.contains(q) == true) }
            .toList()
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(80) },
            placeholder = { Text(stringResource(R.string.search_library)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear))
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {}),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = unreadOnly,
                onClick = { unreadOnly = !unreadOnly },
                label = { Text(stringResource(if (unreadOnly) R.string.filter_unread else R.string.filter_all)) })
            Text(
                if (filtered.isEmpty()) "" else stringResource(R.string.series_total, filtered.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { grid = !grid }) {
                Text(stringResource(if (grid) R.string.view_list else R.string.view_grid))
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings)) },
                        onClick = { menu = false; onSettings() })
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            filtered.isEmpty() -> EmptyLibrary(
                hasAny = series.isNotEmpty(),
                unreadOnly = unreadOnly,
                lastSyncAt = lastSyncAt,
                coolingSources = coolingSources,
                checkingNow = checkingNow,
                onCheckNow = onCheckNow,
                onShowAll = { unreadOnly = false })
            grid -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                state = rememberLazyGridState(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.id }) { item ->
                    SeriesGridCard(item) { onOpen(item) }
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(bottom = 32.dp),
                modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.id }) { item ->
                    SeriesRow(item) { onOpen(item) }
                }
            }
        }
    }
}

/**
 * The empty state is the one place the invisible engine has to explain itself, because "nothing
 * yet" and "broken" look identical to a user. It states what the app is doing right now.
 */
@Composable
private fun EmptyLibrary(
    hasAny: Boolean,
    unreadOnly: Boolean,
    lastSyncAt: Long,
    coolingSources: Int,
    checkingNow: Boolean,
    onCheckNow: () -> Unit,
    onShowAll: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (unreadOnly && hasAny) {
            Text(stringResource(R.string.empty_filtered), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.empty_filtered_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
            TextButton(onClick = onShowAll) { Text(stringResource(R.string.filter_all)) }
            return
        }
        if (checkingNow) {
            CircularProgressIndicator(Modifier.padding(bottom = 20.dp))
        }
        Text(
            if (checkingNow) stringResource(R.string.checking_now) else stringResource(R.string.empty_library_working),
            style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                coolingSources > 0 -> stringResource(R.string.empty_library_cooling, coolingSources)
                lastSyncAt > 0L -> stringResource(R.string.empty_library_last, relativeTime(lastSyncAt))
                else -> stringResource(R.string.empty_library_first)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp))
        // Only offered when there is genuinely nothing to read. The engine runs regardless.
        if (!checkingNow) {
            androidx.compose.material3.OutlinedButton(
                onClick = onCheckNow,
                modifier = Modifier.padding(top = 20.dp)) {
                Text(stringResource(R.string.check_now))
            }
        }
    }
}

/** Coarse "x ago" without pulling in a date library. */
fun relativeTime(then: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = ((now - then) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 60 * 24 -> "${minutes / 60} h ago"
        else -> "${minutes / (60 * 24)} d ago"
    }
}
