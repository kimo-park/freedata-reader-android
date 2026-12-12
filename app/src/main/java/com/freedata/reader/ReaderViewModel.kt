package com.freedata.reader

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Top-level navigation target. Keeps the screens independent of each other. */
sealed interface Screen {
    data object Library : Screen
    data class SeriesDetail(val id: Long) : Screen
    data object Discover : Screen
    data class Reader(val chapterId: Long) : Screen
}

data class UiState(
    val screen: Screen = Screen.Library,
    val series: List<Series> = emptyList(),
    val detail: SeriesDetail? = null,
    val reader: ReaderState? = null,
    val sources: List<String> = emptyList(),
    val scanning: Boolean = false,
    val scan: ScanState = ScanState(),
    val lastReport: ScanReport? = null,
    val autoRefresh: Boolean = true,
    val paged: Boolean = true,
    val busyChapterId: Long? = null,
    val message: String? = null,
    val loading: Boolean = true,
)

/** One-off user feedback that should not be re-shown on rotation. */
sealed interface Event {
    data class Notice(val text: String) : Event
    data class OpenReader(val chapterId: Long) : Event
}

/**
 * Owns every database and network operation so the UI thread never touches SQLite and a
 * rotation cannot cancel an in-flight download or scan.
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {

    private val store = Store(app.applicationContext)
    private val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val syncPrefs = app.getSharedPreferences("source_sync", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UiState(
        paged = prefs.getBoolean("paged", true),
        autoRefresh = syncPrefs.getBoolean("enabled", true)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private var scanJob: Job? = null
    private var downloadJob: Job? = null
    private var saveJob: Job? = null
    private var progressJob: Job? = null

    init {
        launchIo { seedAndLoad() }
    }

    // ------------------------------------------------------------ library

    private suspend fun seedAndLoad() {
        if (!syncPrefs.getBoolean("seeded", false)) {
            if (store.sources().isEmpty()) store.addSource(DEFAULT_SOURCE)
            syncPrefs.edit().putBoolean("seeded", true).apply()
        }
        // A generation directory with no page rows is left over from a killed download.
        sweepOrphans()
        val all = store.series()
        _state.update {
            it.copy(series = all, sources = store.sources(), loading = false)
        }
        maybeAutoScan()
    }

    private suspend fun sweepOrphans() {
        val root = java.io.File(getApplication<Application>().filesDir, "chapters")
        if (!root.isDirectory) return
        val live = store.chapterIdsWithPages()
        root.listFiles()?.forEach { dir ->
            val id = dir.name.toLongOrNull()
            if (id == null || id !in live) dir.deleteRecursively()
        }
    }

    /** Automatic library refresh: only when it has actually been a while, and only on success. */
    private suspend fun maybeAutoScan() {
        if (!_state.value.autoRefresh) return
        val sources = _state.value.sources
        if (sources.isEmpty()) return
        val last = syncPrefs.getLong("last_success", 0)
        if (System.currentTimeMillis() - last < AUTO_REFRESH_MS) return
        scan()
    }

    fun openSeries(id: Long) {
        _state.update { it.copy(screen = Screen.SeriesDetail(id), detail = null) }
        launchIo {
            val detail = store.seriesDetail(id)
            _state.update { if (it.screen is Screen.SeriesDetail && it.detail == null) it.copy(detail = detail) else it }
        }
    }

    fun back() {
        val screen = _state.value.screen
        _state.update {
            when (screen) {
                is Screen.Reader -> it.copy(screen = screen.let { _ -> Screen.Library }, reader = null)
                is Screen.SeriesDetail, Screen.Discover -> it.copy(screen = Screen.Library, detail = null)
                Screen.Library -> it
            }
        }
    }

    fun openLibrary() {
        _state.update { it.copy(screen = Screen.Library, detail = null, reader = null) }
        refreshLibrary()
    }

    fun openDiscover() { _state.update { it.copy(screen = Screen.Discover) } }

    fun refreshLibrary() {
        launchIo {
            val all = store.series()
            _state.update { it.copy(series = all, sources = store.sources()) }
        }
    }

    // ------------------------------------------------------------ scanning

    fun scan() {
        if (scanJob?.isActive == true) return
        val sources = _state.value.sources
        if (sources.isEmpty()) {
            _events.tryEmit(Event.Notice(message = NO_SOURCES_KEY))
            return
        }
        scanJob = viewModelScope.launch {
            _state.update { it.copy(scanning = true, scan = ScanState(running = true, sourceTotal = sources.size)) }
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    Scanner.run(
                        store = store,
                        sources = sources,
                        onProgress = { s -> _state.update { it.copy(scan = s) } })
                }
            }.getOrNull()

            if (report == null) {
                // Network-wide failure: do NOT record last_success, so the next open retries.
                _state.update { it.copy(scanning = false) }
                _events.tryEmit(Event.Notice(message = SCAN_FAILED_KEY))
            } else {
                syncPrefs.edit().putLong("last_success", System.currentTimeMillis()).apply()
                _state.update {
                    it.copy(
                        scanning = false,
                        lastReport = report,
                        series = store.series(),
                        detail = it.detail?.let { d -> store.seriesDetail(d.series.id) })
                }
            }
        }
    }

    fun cancelScan() { scanJob?.cancel() }

    // ------------------------------------------------------------ sources

    fun addSource(url: String): Boolean {
        if (!PostInspector.allowedUrl(url)) return false
        return store.addSource(url).also {
            if (it) _state.update { s -> s.copy(sources = store.sources()) }
        }
    }

    fun removeSource(url: String) {
        store.removeSource(url)
        _state.update { it.copy(sources = store.sources()) }
    }

    fun resetChecks(url: String) {
        store.resetChecks(url)
        _events.tryEmit(Event.Notice(message = RESET_OK_KEY))
    }

    fun setAutoRefresh(enabled: Boolean) {
        _state.update { it.copy(autoRefresh = enabled) }
        syncPrefs.edit().putBoolean("enabled", enabled).apply()
    }

    /** Public Page search, used to add an explicit source by name. */
    suspend fun searchPages(query: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            PostInspector.searchPages(query).map { (url, name, _) -> url to name }
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------ chapters

    /** Opens a chapter that already has pages, restoring the saved position. */
    fun openChapter(chapterId: Long) {
        launchIo {
            val chapter = store.chapter(chapterId) ?: return@launchIo
            val pages = store.pages(chapterId)
            if (pages.isEmpty()) {
                _events.tryEmit(Event.Notice(message = NO_PAGES_KEY))
                return@launchIo
            }
            _state.update { it.copy(screen = Screen.Reader(chapterId), reader = ReaderState(chapter, pages)) }
        }
    }

    /** Downloads the public embed images for a chapter, keeping the previous set on failure. */
    fun fetchChapter(chapterId: Long) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            val chapter = withContext(Dispatchers.IO) { store.chapter(chapterId) } ?: return@launch
            _state.update { it.copy(busyChapterId = chapterId) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    PublicPostMedia.download(getApplication(), chapterId, chapter.post)
                }
            }
            result.onSuccess { download ->
                val saved = runCatching {
                    store.savePages(chapterId, download.uris, partial = true)
                }.isSuccess
                if (saved) {
                    withContext(Dispatchers.IO) {
                        download.generation.parentFile?.listFiles()
                            ?.filter { it != download.generation }
                            ?.forEach { it.deleteRecursively() }
                    }
                    _state.update {
                        it.copy(
                            busyChapterId = null,
                            detail = it.detail?.let { d -> store.seriesDetail(d.series.id) },
                            series = store.series())
                    }
                    _events.tryEmit(Event.Notice(message = if (download.hasMore) FETCH_PARTIAL_KEY else FETCH_OK_KEY))
                    openChapter(chapterId)
                } else {
                    download.generation.deleteRecursively()
                    _state.update { it.copy(busyChapterId = null) }
                    _events.tryEmit(Event.Notice(message = FETCH_FAILED_KEY))
                }
            }.onFailure {
                _state.update { it.copy(busyChapterId = null) }
                _events.tryEmit(Event.Notice(message = FETCH_FAILED_KEY))
            }
        }
    }

    fun toggleRead(chapter: Chapter, read: Boolean) {
        launchIo {
            store.markRead(chapter.id, read)
            _state.update {
                it.copy(
                    detail = it.detail?.let { d -> store.seriesDetail(d.series.id) },
                    series = store.series())
            }
        }
    }

    fun removeChapter(chapterId: Long) {
        launchIo {
            store.removeChapter(chapterId)
            _state.update {
                it.copy(
                    detail = it.detail?.let { d -> store.seriesDetail(d.series.id) },
                    series = store.series())
            }
        }
    }

    fun removeSeries(seriesId: Long) {
        launchIo {
            store.removeSeries(seriesId)
            _state.update { it.copy(screen = Screen.Library, detail = null, series = store.series()) }
        }
    }

    fun renameSeries(seriesId: Long, title: String) {
        launchIo {
            val ok = store.renameSeries(seriesId, title)
            _events.tryEmit(Event.Notice(message = if (ok) RENAME_OK_KEY else RENAME_FAILED_KEY))
            _state.update {
                it.copy(
                    detail = it.detail?.let { d -> store.seriesDetail(d.series.id) },
                    series = store.series())
            }
        }
    }

    /** Attaches user-picked local images to the open chapter (or the scratch chapter). */
    fun attachImages(uris: List<String>) {
        if (uris.isEmpty()) return
        val chapterId = (_state.value.screen as? Screen.Reader)?.chapterId
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (chapterId != null) store.savePages(chapterId, uris, partial = false)
                else store.saveScratchPages(uris)
            }
            if (chapterId != null) openChapter(chapterId) else refreshLibrary()
        }
    }

    // ------------------------------------------------------------ reader

    fun setPaged(paged: Boolean) {
        _state.update { it.copy(paged = paged) }
        prefs.edit().putBoolean("paged", paged).apply()
    }

    /** Debounced so scrolling a long chapter does not write to SQLite on every row. */
    fun saveProgress(chapterId: Long, page: Int) {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            kotlinx.coroutines.delay(400)
            withContext(Dispatchers.IO) { store.saveProgress(chapterId, page) }
        }
    }

    fun nextChapter(): Chapter? {
        val reader = _state.value.reader ?: return null
        return store.nextChapter(reader.chapter.seriesId, reader.chapter.number)
    }

    fun openNextChapter() {
        val next = nextChapter() ?: return
        if (next.hasPages) openChapter(next.id) else fetchChapter(next.id)
    }

    fun consumeMessage(text: String) {
        _state.update { if (it.message == text) it.copy(message = null) else it }
    }

    override fun onCleared() {
        super.onCleared()
        store.close()
    }

    private fun launchIo(block: suspend () -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { block() } }
    }

    companion object {
        private const val AUTO_REFRESH_MS = 6L * 60 * 60 * 1000
        private const val DEFAULT_SOURCE = "https://www.facebook.com/share/1K9zmxFsNg/"
        private const val NO_SOURCES_KEY = "No sources saved yet"
        private const val SCAN_FAILED_KEY = "Scan failed — check your connection"
        private const val RESET_OK_KEY = "Scan progress cleared"
        private const val NO_PAGES_KEY = "This chapter has no local pages yet"
        private const val FETCH_OK_KEY = "Images saved"
        private const val FETCH_PARTIAL_KEY = "Partial preview saved — more pages exist"
        private const val FETCH_FAILED_KEY = "Could not fetch images"
        private const val RENAME_OK_KEY = "Series renamed"
        private const val RENAME_FAILED_KEY = "Another series already uses that name"
    }
}

/** Chapter ids that actually still own page rows, used for orphan sweeping. */
fun Store.chapterIdsWithPages(): Set<Long> =
    readableDatabase.rawQuery("SELECT DISTINCT version_id FROM catalog_pages", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getLong(0)) }
    }
