package com.freedata.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = ChapterStore(applicationContext)
        setContent { MaterialTheme { ReaderApp(store) } }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable private fun ReaderApp(store: ChapterStore) {
        var selectedTab by remember { mutableIntStateOf(0) }
        var pages by remember { mutableStateOf(store.load()) }
        var sources by remember { mutableStateOf(store.loadSources()) }
        var versions by remember { mutableStateOf(store.versions()) }
        var currentVersion by remember { mutableStateOf<CatalogVersion?>(null) }
        var importMessage by remember { mutableStateOf<Boolean?>(null) }
        var scanResult by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var scanning by remember { mutableStateOf(false) }
        var paged by remember { mutableStateOf(false) }
        var address by remember { mutableStateOf("") }
        var preview by remember { mutableStateOf<PostPreview?>(null) }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun persist(next: List<String>) {
            val version = currentVersion
            if (version == null) store.save(next) else store.savePages(version.id, next)
            pages = next; versions = store.versions()
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                val allowed = uris.take(200).mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        uri.toString().takeIf { it.startsWith("content://") }
                    } catch (_: SecurityException) { null }
                }
                if (allowed.isNotEmpty()) persist(allowed.distinct())
            }
        }
        Scaffold(topBar = {
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp))
                TabRow(selectedTabIndex = selectedTab) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(stringResource(R.string.local)) })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(stringResource(R.string.catalog)) })
                    Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(stringResource(R.string.sources)) })
                }
            }
        }) { padding ->
            if (selectedTab == 0) {
                Column(Modifier.padding(padding).fillMaxSize()) {
                    currentVersion?.let { v ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${v.series} • ${v.chapter}", modifier = Modifier.weight(1f).padding(8.dp))
                            TextButton(onClick = { currentVersion = null; pages = store.load() }) { Text(stringResource(R.string.scratch_chapter)) }
                        }
                    }
                    Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.choose_images)) }
                        TextButton(onClick = { paged = !paged }) { Text(stringResource(if (paged) R.string.vertical else R.string.paged)) }
                    }
                    if (pages.isEmpty()) Text(stringResource(R.string.empty), modifier = Modifier.padding(16.dp))
                    else if (paged) {
                        val pager = rememberPagerState(pageCount = { pages.size })
                        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                            Column(Modifier.fillMaxSize()) {
                                Text(stringResource(R.string.page, page + 1, pages.size), modifier = Modifier.padding(8.dp))
                                AsyncImage(model = Uri.parse(pages[page]), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                            itemsIndexed(pages, key = { index, value -> "$index:$value" }) { index, uri ->
                                Column {
                                    Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("${index + 1}", modifier = Modifier.padding(8.dp))
                                        TextButton(enabled = index > 0, onClick = {
                                            val next = pages.toMutableList(); java.util.Collections.swap(next, index, index - 1); persist(next)
                                        }) { Text("↑") }
                                        TextButton(enabled = index < pages.lastIndex, onClick = {
                                            val next = pages.toMutableList(); java.util.Collections.swap(next, index, index + 1); persist(next)
                                        }) { Text("↓") }
                                        TextButton(onClick = { persist(pages.toMutableList().apply { removeAt(index) }) }) { Text(stringResource(R.string.remove)) }
                                    }
                                    AsyncImage(model = Uri.parse(uri), contentDescription = null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            } else if (selectedTab == 1) {
                Box(Modifier.padding(padding)) {
                    CatalogScreen(store, versions, onChange = {
                        versions = store.versions()
                        if (currentVersion != null) {
                            val updated = versions.firstOrNull { it.id == currentVersion?.id }
                            if (updated == null) { currentVersion = null; pages = store.load() } else currentVersion = updated
                        }
                    }, onOpen = { item ->
                        currentVersion = item; pages = store.loadPages(item.id); selectedTab = 0
                    })
                }
            } else {
                Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.source_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.source_info))
                    OutlinedTextField(value = address, onValueChange = { address = it.take(2048); preview = null; failed = false; importMessage = null }, label = { Text(stringResource(R.string.source_hint)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy && address.length <= 2048 && PostInspector.allowedUrl(address.trim()) && sources.size < 100, onClick = {
                        store.addSource(address.trim()); sources = store.loadSources()
                    }) { Text(stringResource(R.string.save_source)) }
                    Button(enabled = !busy, onClick = {
                        busy = true; failed = false; preview = null
                        val requested = address
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { PostInspector.inspect(requested) } }
                            if (address == requested) { preview = result.getOrNull(); failed = result.isFailure }
                            busy = false
                        }
                    }) { Text(stringResource(if (busy) R.string.checking else R.string.check)) }
                    }
                    if (failed) Text(stringResource(R.string.failed), color = MaterialTheme.colorScheme.error)
                    preview?.let { info ->
                        info.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                        info.description?.let { Text(it) }
                        Text(stringResource(if (info.hasFacebookImage) R.string.image_found else R.string.no_image))
                        Text(stringResource(R.string.incomplete))
                        CatalogKeys.guess(info.description)?.let { (name, number) ->
                            Text(stringResource(R.string.suggested, name, number))
                            OutlinedButton(onClick = {
                                importMessage = store.addVersion(name, number, address.trim(), address.trim(), guessed = true)
                                versions = store.versions()
                            }) { Text(stringResource(R.string.add_suggestion)) }
                        }
                        importMessage?.let { added -> Text(stringResource(if (added) R.string.suggestion_added else R.string.invalid_entry)) }
                    }
                    if (sources.isNotEmpty()) {
                        Text(stringResource(R.string.saved_sources), style = MaterialTheme.typography.titleMedium)
                        sources.forEach { saved ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { address = saved; preview = null; failed = false }, modifier = Modifier.weight(1f)) { Text(saved, maxLines = 2) }
                                TextButton(onClick = { store.removeSource(saved); sources = store.loadSources() }) { Text(stringResource(R.string.remove)) }
                            }
                        }
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.scan_explanation), style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !busy && !scanning && address.trim() in sources, onClick = {
                        val selected = address.trim(); val alreadyChecked = store.checkedPosts(selected)
                        scanning = true; scanResult = null
                        scope.launch {
                            val found = withContext(Dispatchers.IO) {
                                runCatching {
                                    val links = PostInspector.discover(selected).filterNot { it in alreadyChecked }.take(10)
                                    links.map { link -> link to runCatching { PostInspector.inspect(link) }.getOrNull() }
                                }
                            }
                            val results = found.getOrNull()
                            if (results != null && selected in store.loadSources()) {
                                var added = 0
                                results.forEach { (link, preview) ->
                                    if (preview != null) {
                                        CatalogKeys.guess(preview.description)?.let { (name, chapter) ->
                                            if (store.addVersion(name, chapter, selected, link, guessed = true)) added++
                                        }
                                        store.markChecked(selected, link)
                                    }
                                }
                                versions = store.versions(); scanResult = results.size to added
                            } else scanResult = -1 to 0
                            scanning = false
                        }
                    }) { Text(stringResource(if (scanning) R.string.scanning else R.string.scan_source)) }
                    TextButton(enabled = !busy && !scanning && address.trim() in sources, onClick = {
                        store.resetChecks(address.trim()); scanResult = null
                    }) { Text(stringResource(R.string.reset_scan)) }
                    scanResult?.let { (checked, added) ->
                        Text(if (checked < 0) stringResource(R.string.scan_failed) else stringResource(R.string.scan_summary, checked, added))
                    }
                    Text(stringResource(R.string.cost_warning), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
