package com.freedata.reader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Local catalog; post entries are references, not proof of readable chapter images. */
@Composable
fun CatalogScreen(store: ChapterStore, versions: List<CatalogVersion>, onChange: () -> Unit,
                  onOpen: (CatalogVersion) -> Unit, onDownload: (CatalogVersion) -> Unit, onRefresh: () -> Unit, syncing: Boolean, report: SyncReport?) {
    var manualEntry by remember { mutableStateOf(false) }
    var series by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var post by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<CatalogVersion?>(null) }
    var editSeries by remember { mutableStateOf("") }
    var editChapter by remember { mutableStateOf("") }
    var editError by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CatalogVersion?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.catalog), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.catalog_note), style = MaterialTheme.typography.bodySmall)
        Button(enabled = !syncing, onClick = onRefresh) { Text(stringResource(if (syncing) R.string.refreshing_catalog else R.string.refresh_catalog)) }
        report?.let { Text(stringResource(R.string.refresh_summary, it.sources, it.links, it.added, it.unavailable), style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = { manualEntry = !manualEntry }) { Text(stringResource(if (manualEntry) R.string.hide_manual else R.string.show_manual)) }
        if (manualEntry) {
        OutlinedTextField(series, { series = it.take(120); error = false }, label = { Text(stringResource(R.string.series_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(number, { number = it.take(12); error = false }, label = { Text(stringResource(R.string.chapter_number)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(source, { source = it.take(2048); error = false }, label = { Text(stringResource(R.string.source_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(post, { post = it.take(2048); error = false }, label = { Text(stringResource(R.string.post_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            if (store.addVersion(series, number, source.trim(), post.trim())) { number = ""; post = ""; onChange() } else error = true
        }) { Text(stringResource(R.string.add_version)) }
        if (error) Text(stringResource(R.string.invalid_entry), color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()
        OutlinedTextField(search, { search = it.take(120) }, label = { Text(stringResource(R.string.search_series)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val shown = versions.filter { CatalogKeys.title(it.series).contains(CatalogKeys.title(search)) }
        if (shown.isEmpty()) Text(stringResource(R.string.no_catalog))
        shown.groupBy { it.seriesKey }.values.forEach { sameSeries ->
            Text(sameSeries.first().series, style = MaterialTheme.typography.titleLarge)
            sameSeries.groupBy { it.chapter }.forEach { (chapter, alternatives) ->
                Text(stringResource(R.string.chapter_label, chapter), style = MaterialTheme.typography.titleMedium)
                alternatives.forEachIndexed { i, item ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(stringResource(R.string.alternative_number, i + 1))
                            if (item.guessed) Text(stringResource(R.string.unverified_guess), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Text(item.source, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Text(item.post, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Text(stringResource(R.string.local_page_count, item.pageCount), style = MaterialTheme.typography.bodySmall)
                            if (item.partial) Text(stringResource(R.string.partial_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(onClick = { onOpen(item) }) { Text(stringResource(R.string.open_local)) }
                                TextButton(onClick = { onDownload(item) }) { Text(stringResource(R.string.download_public)) }
                            }
                            Row {
                                TextButton(onClick = { editSeries = item.series; editChapter = item.chapter; editError = false; editing = item }) { Text(stringResource(R.string.edit)) }
                                TextButton(onClick = { deleting = item }) { Text(stringResource(R.string.remove)) }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { item ->
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(stringResource(R.string.correct_entry)) },
            text = {
                Column {
                    Text(stringResource(R.string.correct_hint))
                    OutlinedTextField(editSeries, { editSeries = it.take(120); editError = false }, label = { Text(stringResource(R.string.series_name)) }, singleLine = true)
                    OutlinedTextField(editChapter, { editChapter = it.take(12); editError = false }, label = { Text(stringResource(R.string.chapter_number)) }, singleLine = true)
                    if (editError) Text(stringResource(R.string.invalid_entry), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (store.correctVersion(item.id, editSeries, editChapter)) { editing = null; onChange() } else editError = true
            }) { Text(stringResource(R.string.save_changes)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { item ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.remove_entry)) },
            text = { Text(stringResource(R.string.remove_entry_info)) },
            confirmButton = { TextButton(onClick = { store.removeVersion(item.id); deleting = null; onChange() }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
