package com.freedata.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
    private val sharedLink = mutableStateOf<String?>(null)
    private fun acceptShared(intent: Intent?) {
        val text = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") intent.getStringExtra(Intent.EXTRA_TEXT) else null
        val url = text?.take(8192)?.let { Regex("https://[^\\s<>]+", RegexOption.IGNORE_CASE).find(it)?.value }
            ?.trimEnd('.', ',', ')', ']', '}', '!', '?')
        sharedLink.value = url?.takeIf { it.length <= 2048 && PostInspector.allowedUrl(it) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); acceptShared(intent) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        acceptShared(intent)
        val store = ChapterStore(applicationContext)
        setContent { MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) { ReaderApp(store) } }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable private fun ReaderApp(store: ChapterStore) {
        var selectedTab by remember { mutableIntStateOf(1) }
        val syncPrefs = remember { getSharedPreferences("source_sync", MODE_PRIVATE) }
        var pages by remember { mutableStateOf(store.load()) }
        var sources by remember {
            if (!syncPrefs.getBoolean("seeded", false)) {
                // The owner's example Page is a removable starting source, not a fixed catalog.
                if (store.loadSources().isEmpty()) store.addSource("https://www.facebook.com/share/1K9zmxFsNg/")
                syncPrefs.edit().putBoolean("seeded", true).apply()
            }
            mutableStateOf(store.loadSources())
        }
        var autoSync by remember { mutableStateOf(syncPrefs.getBoolean("enabled", true)) }
        var syncing by remember { mutableStateOf(false) }
        var syncReport by remember { mutableStateOf<SyncReport?>(null) }
        var versions by remember { mutableStateOf(store.versions()) }
        var currentVersion by remember { mutableStateOf<CatalogVersion?>(null) }
        var importMessage by remember { mutableStateOf<Boolean?>(null) }
        var scanResult by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var scanning by remember { mutableStateOf(false) }
        var downloadTarget by remember { mutableStateOf<CatalogVersion?>(null) }
        var downloading by remember { mutableStateOf(false) }
        var downloadNotice by remember { mutableStateOf<Int?>(null) }
        var paged by remember { mutableStateOf(false) }
        var keepAwake by remember { mutableStateOf(getSharedPreferences("reader_settings", MODE_PRIVATE).getBoolean("keep_awake", false)) }
        var address by remember { mutableStateOf("") }
        var preview by remember { mutableStateOf<PostPreview?>(null) }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun runSync() {
            if (syncing || sources.isEmpty()) return
            val current = sources.toList()
            val offset = syncPrefs.getInt("offset", 0).coerceAtLeast(0) % current.size
            val ordered = current.drop(offset) + current.take(offset)
            syncing = true; syncReport = null
            syncPrefs.edit().putLong("last_attempt", System.currentTimeMillis()).apply()
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { SourceSync.run(store, ordered) } }
                syncReport = result.getOrNull() ?: SyncReport(0, 0, 0, 1)
                versions = store.versions()
                syncPrefs.edit().putInt("offset", (offset + minOf(3, current.size)) % current.size).apply()
                syncing = false
            }
        }
        LaunchedEffect(Unit) {
            if (autoSync && System.currentTimeMillis() - syncPrefs.getLong("last_attempt", 0) >= 6L * 60 * 60 * 1000) runSync()
        }
        LaunchedEffect(sharedLink.value) {
            sharedLink.value?.let { address = it; preview = null; failed = false; selectedTab = 2; sharedLink.value = null }
        }
        SideEffect {
            if (keepAwake && selectedTab == 0) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        fun persist(next: List<String>, partial: Boolean = currentVersion?.partial ?: false) {
            val version = currentVersion
            if (version == null) store.save(next) else store.savePages(version.id, next, partial)
            pages = next; versions = store.versions()
            if (version != null) currentVersion = versions.firstOrNull { it.id == version.id }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                val allowed = uris.take(200).mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        uri.toString().takeIf { it.startsWith("content://") }
                    } catch (_: SecurityException) { null }
                }
                if (allowed.isNotEmpty()) persist(allowed.distinct(), partial = false)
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
                    if (currentVersion?.partial == true) Text(stringResource(R.string.partial_warning), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.choose_images)) }
                        TextButton(onClick = { paged = !paged }) { Text(stringResource(if (paged) R.string.vertical else R.string.paged)) }
                        TextButton(onClick = {
                            keepAwake = !keepAwake
                            getSharedPreferences("reader_settings", MODE_PRIVATE).edit().putBoolean("keep_awake", keepAwake).apply()
                        }) { Text(stringResource(if (keepAwake) R.string.screen_on else R.string.screen_off)) }
                    }
                    if (pages.isEmpty()) Text(stringResource(R.string.empty), modifier = Modifier.padding(16.dp))
                    else if (paged) {
                        val versionId = currentVersion?.id
                        val initial = remember(versionId, pages.size) { versionId?.let { store.lastPage(it).coerceIn(0, pages.lastIndex) } ?: 0 }
                        val pager = key(versionId, pages.size) { rememberPagerState(initialPage = initial, pageCount = { pages.size }) }
                        LaunchedEffect(versionId, pager) { if (versionId != null) snapshotFlow { pager.currentPage }.collect { store.setLastPage(versionId, it) } }
                        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                            Column(Modifier.fillMaxSize()) {
                                Text(stringResource(R.string.page, page + 1, pages.size), modifier = Modifier.padding(8.dp))
                                AsyncImage(model = Uri.parse(pages[page]), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        val versionId = currentVersion?.id
                        val initial = remember(versionId, pages.size) { versionId?.let { store.lastPage(it).coerceIn(0, pages.lastIndex) } ?: 0 }
                        val listState = key(versionId, pages.size) { rememberLazyListState(initialFirstVisibleItemIndex = initial) }
                        LaunchedEffect(versionId, listState) { if (versionId != null) snapshotFlow { listState.firstVisibleItemIndex }.collect { store.setLastPage(versionId, it) } }
                        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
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
                    }, onDownload = { if (!downloading) downloadTarget = it }, onRefresh = { runSync() }, syncing = syncing, report = syncReport)
                }
            } else {
                Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.source_title), style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.automatic_refresh), modifier = Modifier.weight(1f).padding(top = 12.dp))
                        Switch(checked = autoSync, onCheckedChange = { enabled ->
                            autoSync = enabled; syncPrefs.edit().putBoolean("enabled", enabled).apply()
                        })
                    }
                    Text(stringResource(R.string.auto_refresh_info), style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !syncing && sources.isNotEmpty(), onClick = { runSync() }) {
                        Text(stringResource(if (syncing) R.string.refreshing_catalog else R.string.refresh_catalog))
                    }
                    syncReport?.let { result -> Text(stringResource(R.string.refresh_summary, result.sources, result.links, result.added, result.unavailable)) }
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
        downloadTarget?.let { item ->
            AlertDialog(onDismissRequest = { downloadTarget = null }, title = { Text(stringResource(R.string.download_title)) },
                text = { Text(stringResource(R.string.download_confirm)) },
                confirmButton = { TextButton(onClick = {
                    downloadTarget = null; downloading = true; downloadNotice = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { PublicPostMedia.download(applicationContext, item.id, item.post) } }
                        val data = result.getOrNull()
                        if (data != null) {
                            val saved = runCatching { store.savePages(item.id, data.uris, partial = true) }.isSuccess
                            if (saved) {
                                versions = store.versions()
                                currentVersion = versions.firstOrNull { it.id == item.id }
                                pages = store.loadPages(item.id); selectedTab = 0
                                withContext(Dispatchers.IO) {
                                    data.generation.parentFile?.listFiles()?.filter { it != data.generation }?.forEach { it.deleteRecursively() }
                                }
                                downloadNotice = R.string.download_success
                            } else { data.generation.deleteRecursively(); downloadNotice = R.string.download_failed }
                        } else downloadNotice = R.string.download_failed
                        downloading = false
                    }
                }) { Text(stringResource(R.string.download_public)) } },
                dismissButton = { TextButton(onClick = { downloadTarget = null }) { Text(stringResource(R.string.cancel)) } })
        }
        if (downloading) AlertDialog(onDismissRequest = {}, title = { Text(stringResource(R.string.downloading)) }, text = { Text(stringResource(R.string.please_wait)) }, confirmButton = {})
        downloadNotice?.let { notice -> AlertDialog(onDismissRequest = { downloadNotice = null }, text = { Text(stringResource(notice)) }, confirmButton = { TextButton(onClick = { downloadNotice = null }) { Text(stringResource(R.string.ok)) } }) }
    }
}
