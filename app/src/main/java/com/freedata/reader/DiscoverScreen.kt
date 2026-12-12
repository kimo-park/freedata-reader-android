package com.freedata.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Source management and the single scan entry point. Kept deliberately short: the app is meant
 * to be set up once and then run itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    sources: List<String>,
    scanning: Boolean,
    scanState: ScanState,
    lastReport: ScanReport?,
    autoRefresh: Boolean,
    onAutoRefresh: (Boolean) -> Unit,
    onBack: () -> Unit,
    onAddSource: (String) -> Boolean,
    onRemoveSource: (String) -> Unit,
    onScan: () -> Unit,
    onResetChecks: (String) -> Unit,
    onSearch: suspend (String) -> List<Pair<String, String>>,
    onAddSearched: (String) -> Boolean,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var addFailed by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.discover)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            })
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {

            // ---- automatic scan
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.auto_scan_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.auto_scan_info, Scanner.MAX_SOURCES, Scanner.MAX_POSTS_PER_SOURCE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.automatic_refresh), modifier = Modifier.weight(1f))
                        Switch(checked = autoRefresh, onCheckedChange = onAutoRefresh)
                    }
                    if (scanning) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.scan_progress, scanState.sourceIndex, scanState.sourceTotal, scanState.added),
                            style = MaterialTheme.typography.labelSmall)
                        scanState.currentSource?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Button(onClick = onScan, enabled = sources.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.scan_now))
                        }
                    }
                    lastReport?.let {
                        Text(
                            stringResource(R.string.scan_report, it.sources, it.postsInspected, it.added, it.series),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (it.unavailable > 0) {
                            Text(
                                stringResource(R.string.scan_unavailable, it.unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // ---- sources
            Text(stringResource(R.string.sources), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.source_info), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(2048); addFailed = false },
                label = { Text(stringResource(R.string.source_hint)) },
                singleLine = true,
                isError = addFailed,
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = PostInspector.allowedUrl(input.trim()) && sources.size < 100,
                    onClick = { addFailed = !onAddSource(input.trim()); if (!addFailed) input = "" }) {
                    Text(stringResource(R.string.save_source))
                }
            }
            if (addFailed) {
                Text(stringResource(R.string.source_invalid), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }

            if (sources.isEmpty()) {
                Text(stringResource(R.string.no_sources), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                sources.forEach { saved ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(saved, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onResetChecks(saved) }) { Text(stringResource(R.string.reset_scan)) }
                        IconButton(onClick = { onRemoveSource(saved) }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.remove))
                        }
                    }
                }
            }

            HorizontalDivider()

            // ---- add a page by name
            Text(stringResource(R.string.find_pages), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(80) },
                    label = { Text(stringResource(R.string.page_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f))
                IconButton(
                    enabled = !searching && query.isNotBlank(),
                    onClick = {
                        searching = true; results = null
                        scope.launch {
                            results = onSearch(query)
                            searching = false
                        }
                    }) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search)) }
            }
            results?.let { found ->
                if (found.isEmpty()) {
                    Text(stringResource(R.string.search_empty), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    found.take(20).forEach { (url, name) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text(url, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { onAddSearched(url) }) {
                                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.save_source))
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.cost_warning), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.rights_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
