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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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

/**
 * Settings exist for the same reason a scope knob exists on a radio: the engine works without
 * being touched, but it should be possible to see and steer it.
 *
 * Nothing here triggers a scan. The app is already doing that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    sources: List<String>,
    syncEnabled: Boolean,
    intervalMinutes: Int,
    lastSyncAt: Long,
    coolingSources: Int,
    onBack: () -> Unit,
    onSyncEnabled: (Boolean) -> Unit,
    onInterval: (Int) -> Unit,
    onAddSource: (String) -> Boolean,
    onRemoveSource: (String) -> Unit,
    batchSize: Int,
    onBatchSize: (Int) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var newSource by rememberSaveable { mutableStateOf("") }
    var addFailed by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            })
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.sync_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.sync_explanation),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.sync_enabled), modifier = Modifier.weight(1f))
                        Switch(checked = syncEnabled, onCheckedChange = onSyncEnabled)
                    }
                    if (syncEnabled) {
                        Text(
                            stringResource(R.string.sync_interval, intervalMinutes),
                            style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = intervalMinutes.toFloat(),
                            onValueChange = { onInterval(it.toInt()) },
                            valueRange = SyncSchedule.MIN_MINUTES.toFloat()..SyncSchedule.MAX_MINUTES.toFloat(),
                            steps = 11)
                    }
                    Text(
                        when {
                            lastSyncAt == 0L -> stringResource(R.string.sync_never)
                            else -> stringResource(R.string.sync_last, relativeTime(lastSyncAt))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (coolingSources > 0) {
                        Text(
                            stringResource(R.string.empty_library_cooling, coolingSources),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.batch_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.batch_info),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.batch_value, batchSize), style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = batchSize.toFloat(),
                        onValueChange = { onBatchSize(it.toInt()) },
                        valueRange = 1f..50f,
                        steps = 48)
                }
            }

            Text(stringResource(R.string.sources_optional), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.sources_optional_info),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            sources.forEach { saved ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        saved,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    IconButton(onClick = { onRemoveSource(saved) }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.remove))
                    }
                }
            }

            if (adding) {
                OutlinedTextField(
                    value = newSource,
                    onValueChange = { newSource = it.take(2048); addFailed = false },
                    label = { Text(stringResource(R.string.source_hint)) },
                    singleLine = true,
                    isError = addFailed,
                    modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        addFailed = !onAddSource(newSource.trim())
                        if (!addFailed) { newSource = ""; adding = false }
                    }) { Text(stringResource(R.string.save_source)) }
                    TextButton(onClick = { adding = false; addFailed = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
                if (addFailed) {
                    Text(
                        stringResource(R.string.source_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(onClick = { adding = true }) { Text(stringResource(R.string.add_source)) }
            }

            HorizontalDivider()
            Text(
                stringResource(R.string.rights_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
