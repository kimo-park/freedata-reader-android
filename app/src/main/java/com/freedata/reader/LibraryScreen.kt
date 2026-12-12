package com.freedata.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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

/** Library home: every series with its cover, description and progress, Mihon-style. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    series: List<Series>,
    onOpen: (Series) -> Unit,
    onDiscover: () -> Unit,
    onSettings: () -> Unit,
    scanning: Boolean,
    scanState: ScanState,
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
        if (scanning) ScanBanner(scanState)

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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = unreadOnly,
                onClick = { unreadOnly = !unreadOnly },
                label = { Text(stringResource(if (unreadOnly) R.string.filter_unread else R.string.filter_all)) })
            Text(
                stringResource(R.string.series_total, filtered.size),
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
                        text = { Text(stringResource(R.string.discover)) },
                        onClick = { menu = false; onDiscover() })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings)) },
                        onClick = { menu = false; onSettings() })
                }
            }
        }

        if (filtered.isEmpty()) {
            EmptyLibrary(hasAny = series.isNotEmpty(), onDiscover = onDiscover)
        } else if (grid) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                state = rememberLazyGridState(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.id }) { item ->
                    SeriesGridCard(item) { onOpen(item) }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.id }) { item ->
                    SeriesRow(item) { onOpen(item) }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(hasAny: Boolean, onDiscover: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(if (hasAny) R.string.empty_filtered else R.string.empty_library),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(if (hasAny) R.string.empty_filtered_hint else R.string.empty_library_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
        androidx.compose.material3.Button(onClick = onDiscover) { Text(stringResource(R.string.discover)) }
    }
}

/** Live progress for an automatic scan, shown above the grid while it runs. */
@Composable
fun ScanBanner(state: ScanState) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                stringResource(
                    R.string.scan_progress,
                    state.sourceIndex, state.sourceTotal, state.added),
                style = MaterialTheme.typography.labelMedium)
            Text(
                state.currentSource?.substringAfter("facebook.com/") ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1)
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.padding(top = 6.dp).fillMaxWidth())
        }
    }
}
