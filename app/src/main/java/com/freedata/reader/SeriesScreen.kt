package com.freedata.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource

/** Series detail: cover, description, ordered chapter alternatives and read management. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesScreen(
    detail: SeriesDetail,
    onBack: () -> Unit,
    onOpenChapter: (Chapter) -> Unit,
    onFetchChapter: (Chapter) -> Unit,
    onToggleRead: (Chapter, Boolean) -> Unit,
    onRemoveChapter: (Chapter) -> Unit,
    onRemoveSeries: () -> Unit,
    onRename: (String) -> Unit,
    busyChapterId: Long?,
) {
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(detail.series.title) }
    val chapters = detail.chapters
    val groups = detail.groups.ifEmpty { Store.groupChapters(chapters) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(detail.series.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.rename_series)) },
                            onClick = { menu = false; newName = detail.series.title; renaming = true })
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove_series)) },
                            onClick = { menu = false; confirmRemove = true })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface))
        }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Cover(
                            model = detail.series.cover,
                            title = detail.series.title,
                            modifier = Modifier.size(width = 116.dp, height = 164.dp))
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.progress_line, detail.series.readCount, detail.series.chapterCount),
                                style = MaterialTheme.typography.labelLarge)
                            LinearProgressIndicator(
                                progress = { detail.series.progress },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                            detail.series.latestChapter?.let {
                                Text(
                                    stringResource(R.string.latest_chapter, it),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                stringResource(R.string.series_sources, chapters.map { it.source }.distinct().size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // Surfaces the "one page has all 60 chapters, another has 3" case.
                            val widest = groups.maxOfOrNull { it.alternatives.size } ?: 1
                            if (widest > 1) {
                                Text(
                                    stringResource(R.string.chapters_have_alternatives, widest),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    detail.series.description?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 16.dp))
                    }
                    Text(
                        stringResource(R.string.series_auto_updating),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp))
                    Row(
                        Modifier.padding(top = 16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val next = chapters.firstOrNull { !it.read && it.hasPages }
                            ?: chapters.firstOrNull { !it.read }
                        Button(
                            enabled = next != null,
                            onClick = { next?.let { if (it.hasPages) onOpenChapter(it) else onFetchChapter(it) } },
                            modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(if (next?.hasPages == true) R.string.continue_reading else R.string.fetch_first_chapter))
                        }
                    }
                    OutlinedButton(
                        enabled = chapters.isNotEmpty(),
                        onClick = { confirmRemove = false; chapters.forEach { onToggleRead(it, true) } },
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth()) {
                        Text(stringResource(R.string.mark_all_read))
                    }
                }
                HorizontalDivider()
            }
            items(groups, key = { it.number }) { group ->
                ChapterGroupRow(
                    group = group,
                    onOpenChapter = onOpenChapter,
                    onFetchChapter = onFetchChapter,
                    onToggleRead = onToggleRead)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item {
                TextButton(
                    onClick = { onRemoveChapter(chapters.lastOrNull() ?: return@TextButton) },
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    enabled = chapters.isNotEmpty()) { Text(stringResource(R.string.manage_hint)) }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.remove_series)) },
            text = { Text(stringResource(R.string.remove_series_info)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemoveSeries() }) {
                    Text(stringResource(R.string.remove))
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.rename_series)) },
            text = {
                OutlinedTextField(newName, { newName = it.take(120) }, singleLine = true,
                    label = { Text(stringResource(R.string.series_name)) })
            },
            confirmButton = {
                TextButton(onClick = { renaming = false; onRename(newName) }) { Text(stringResource(R.string.save_changes)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

/**
 * One chapter, with every page that posted it. The chosen alternative is the one with the most
 * local pages, because that is the one most likely to actually be readable; the others stay one
 * tap away so a low-quality scan can be swapped for a better one.
 */
@Composable
private fun ChapterGroupRow(
    group: ChapterGroup,
    onOpenChapter: (Chapter) -> Unit,
    onFetchChapter: (Chapter) -> Unit,
    onToggleRead: (Chapter, Boolean) -> Unit,
) {
    var expanded by remember(group.number) { mutableStateOf(false) }
    val best = group.best
    val extra = group.alternatives.size - 1

    Column {
        ChapterRow(
            chapter = best,
            onClick = { if (best.hasPages) onOpenChapter(best) else onFetchChapter(best) },
            onToggleRead = { onToggleRead(best, !best.read) },
            onMenu = if (extra > 0) { { expanded = !expanded } } else null)

        if (extra > 0) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.alternatives_count, group.alternatives.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.hide_alternatives else R.string.show_alternatives))
                }
            }
        }

        if (expanded) {
            group.alternatives.forEach { alt ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            alt.source.substringAfter("facebook.com/").trimEnd('/'),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1)
                        Text(
                            if (alt.pageCount > 0) stringResource(R.string.pages_local, alt.pageCount)
                            else stringResource(R.string.pages_none),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { if (alt.hasPages) onOpenChapter(alt) else onFetchChapter(alt) }) {
                        Text(stringResource(if (alt.pageCount > 0) R.string.open_local else R.string.fetch_images))
                    }
                }
            }
        }
    }
}
