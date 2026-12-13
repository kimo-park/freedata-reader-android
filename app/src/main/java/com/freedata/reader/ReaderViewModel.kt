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

/** Top-level screen. There is no "discover" screen any more: the engine has no UI. */
sealed interface Screen {
    data object Library : Screen
    data class SeriesDetail(val id: Long) : Screen
    data class Reader(val chapterId: Long) : Screen
    data object Settings : Screen
}

data class UiState(
    val screen: Screen = Screen.Library,
    val series: List<Series> = emptyList(),
    val sources: List<String> = emptyList(),
    val detail: SeriesDetail? = null,
    val reader: ReaderState? = null,
    val scanning: Boolean = false,
    val scan: ScanState = ScanState(),
    val lastSyncAt: Long = 0,
    val syncEnabled: Boolean = true,
    val intervalMinutes: Int = SyncSchedule.DEFAULT_MINUTES,
    val paged: Boolean = true,
    val busyChapterId: Long? = null,
    val loading: Boolean = true,
    /** Sources that are currently cooled off, for the "still looking" hint. */
    val coolingSources: Int = 0,
    /** True while a user-triggered pass is running, so the button can show progress. */
    val checkingNow: Boolean = false,
    /** How many new series the last pass was allowed to add. */
    val batchSize: Int = DiscoverQueue.DEFAULT_BATCH,
)

/** One-off user feedback that should not be re-shown on rotation. */
sealed interface Event {
    data class Notice(val text: String) : Event
}

/**
 * Owns the library state and every user-initiated write.
 *
 * It deliberately does NOT own scanning. Discovery runs in [SyncService] (app open) and
 * [BackgroundSyncWorker] (app closed); this class only observes the result. A user never
 * triggers a scan, so there is no scan button to disable and nothing to re-trigger on rotation.
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {

    private val store = Store(app.applicationContext)
    private val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val syncPrefs = app.getSharedPreferences("sync", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UiState(
        paged = prefs.getBoolean("paged", true),
        syncEnabled = syncPrefs.getBoolean("enabled", true),
        intervalMinutes = SyncSchedule.minutes(syncPrefs),
        batchSize = DiscoverQueue.batchSize(syncPrefs)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private var downloadJob: Job? = null
    private var saveJob: Job? = null
    private var progressJob: Job? = null

    init {
        launchIo { bootstrap() }
        // The service publishes after each pass; refresh the grid when that happens.
        viewModelScope.launch {
            LibraryUpdates.events.collect { outcome ->
                _state.update { it.copy(scanning = false) }
                refreshLibrary()
                if (outcome.foundSomething) {
                    _events.tryEmit(
                        Event.Notice("${outcome.newChapters} new chapter${if (outcome.newChapters == 1) "" else "s"}"))
                }
            }
        }
    }

    private suspend fun bootstrap() {
        SeedSources.ensureSeeded(store, prefs)
        sweepOrphans()
        refreshLibrary()
    }

    /** A generation directory with no page rows is left over from a killed download. */
    private suspend fun sweepOrphans() {
        val root = java.io.File(getApplication<Application>().filesDir, "chapters")
        if (!root.isDirectory) return
        val live = store.chapterIdsWithPages()
        root.listFiles()?.forEach { dir ->
            val id = dir.name.toLongOrNull()
            if (id == null || id !in live) dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------ navigation

    fun openSeries(id: Long) {
        _state.update { it.copy(screen = Screen.SeriesDetail(id), detail = null) }
        launchIo {
            val detail = store.seriesDetail(id)
            _state.update {
                if (it.screen is Screen.SeriesDetail && (it.screen as Screen.SeriesDetail).id == id)
                    it.copy(detail = detail) else it
            }
        }
    }

    fun back() {
        when (val screen = _state.value.screen) {
            is Screen.Reader -> {
                val seriesId = _state.value.reader?.chapter?.seriesId
                _state.update { it.copy(screen = Screen.Library, reader = null) }
                if (seriesId != null) openSeries(seriesId) else refreshLibrary()
            }
            is Screen.SeriesDetail -> {
                _state.update { it.copy(screen = Screen.Library, detail = null) }
                refreshLibrary()
            }
            Screen.Settings -> {
                _state.update { it.copy(screen = Screen.Library) }
                refreshLibrary()
            }
            Screen.Library -> Unit
        }
    }

    fun openSettings() {
        _state.update { it.copy(screen = Screen.Settings) }
    }

    fun refreshLibrary() {
        launchIo {
            val all = store.series()
            val health = store.health()
            val now = System.currentTimeMillis()
            _state.update {
                it.copy(
                    series = all,
                    sources = store.sources(),
                    loading = false,
                    lastSyncAt = syncPrefs.getLong("last_pass", 0),
                    coolingSources = health.values.count { h -> !h.eligibleAt(now) })
            }
        }
    }

    fun openChapter(chapterId: Long) {
        launchIo {
            val chapter = store.chapter(chapterId) ?: return@launchIo
            val pages = store.pages(chapterId)
            if (pages.isEmpty()) {
                _events.tryEmit(Event.Notice("This chapter has no pages yet"))
                return@launchIo
            }
            _state.update { it.copy(screen = Screen.Reader(chapterId), reader = ReaderState(chapter, pages)) }
        }
    }

    // ------------------------------------------------------------ chapters

    /** Fetches the public embed images for a chapter, keeping the previous set on failure. */
    fun fetchChapter(chapterId: Long) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            val chapter = withContext(Dispatchers.IO) { store.chapter(chapterId) } ?: return@launch
            _state.update { it.copy(busyChapterId = chapterId) }
            val result = withContext(Dispatchers.IO) {
                runCatching { PublicPostMedia.download(getApplication(), chapterId, chapter.post) }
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
                    _state.update { it.copy(busyChapterId = null) }
                    openChapter(chapterId)
                } else {
                    download.generation.deleteRecursively()
                    _state.update { it.copy(busyChapterId = null) }
                    _events.tryEmit(Event.Notice("Could not fetch images"))
                }
            }.onFailure {
                _state.update { it.copy(busyChapterId = null) }
                _events.tryEmit(Event.Notice("Could not fetch images"))
            }
        }
    }

    fun toggleRead(chapter: Chapter, read: Boolean) {
        launchIo {
            store.markRead(chapter.id, read)
            refreshDetailAndLibrary()
        }
    }

    fun removeChapter(chapterId: Long) {
        launchIo {
            store.removeChapter(chapterId)
            refreshDetailAndLibrary()
        }
    }

    fun removeSeries(seriesId: Long) {
        launchIo {
            store.removeSeries(seriesId)
            _state.update { it.copy(screen = Screen.Library, detail = null) }
            refreshLibrary()
        }
    }

    fun renameSeries(seriesId: Long, title: String) {
        launchIo {
            val ok = store.renameSeries(seriesId, title)
            _events.tryEmit(Event.Notice(if (ok) "Series renamed" else "Another series uses that name"))
            refreshDetailAndLibrary()
        }
    }

    /** Attaches user-picked local images to the open chapter. */
    fun attachImages(uris: List<String>) {
        if (uris.isEmpty()) return
        val chapterId = (_state.value.screen as? Screen.Reader)?.chapterId ?: return
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            withContext(Dispatchers.IO) { store.savePages(chapterId, uris, partial = false) }
            openChapter(chapterId)
        }
    }

    // ------------------------------------------------------------ sources (optional)

    fun addSource(url: String): Boolean {
        if (!PostInspector.allowedUrl(url)) return false
        val ok = store.addSource(url)
        if (ok) {
            // Ask for a pass soon rather than waiting for the next scheduled window.
            SyncService.nudge(getApplication())
            BackgroundSyncWorker.syncNow(getApplication())
        }
        return ok
    }

    fun removeSource(url: String) {
        launchIo { store.removeSource(url); refreshLibrary() }
    }

    /**
     * The one manual control: "I don't see anything, go look now".
     *
     * It is a nudge, not a different code path. It runs the same engine, respects the same
     * cooldowns, and adds the same small batch. Pressing it repeatedly cannot flood the library or
     * hammer Facebook, because the retry policy still decides what is actually eligible.
     */
    fun checkNow() {
        if (_state.value.checkingNow) return
        _state.update { it.copy(checkingNow = true) }
        viewModelScope.launch {
            val prefs = getApplication<Application>().getSharedPreferences("sync", Context.MODE_PRIVATE)
            val outcome = withContext(Dispatchers.IO) {
                runCatching { SyncEngine.runOnce(getApplication(), store) }.getOrNull()
            }
            prefs.edit().putLong("last_pass", System.currentTimeMillis()).apply()
            _state.update { it.copy(checkingNow = false) }
            refreshLibrary()
            _events.tryEmit(
                Event.Notice(
                    when {
                        outcome == null -> "Could not reach anything — will retry on its own"
                        outcome.foundSomething -> "${outcome.newChapters} new chapters found"
                        outcome.report?.batchFull == true -> "Batch full — new series arrive on the next pass"
                        outcome.report?.results?.any { it.failure == Failure.LOGIN_WALL } == true ->
                            "Facebook requires login for a source"
                        outcome.report?.results?.any {
                            it.failure == Failure.BLOCKED || it.failure == Failure.RATE_LIMITED
                        } == true -> "A source blocked or rate-limited the request"
                        outcome.report?.results?.any {
                            it.failure == Failure.NETWORK || it.failure == Failure.UNEXPECTED_SHAPE
                        } == true -> "Could not read public sources — will retry automatically"
                        outcome.blockedSources > 0 -> "Some sources are cooling down; retrying automatically"
                        outcome.report?.results?.let { results ->
                            results.isNotEmpty() && results.all { it.failure == Failure.EMPTY }
                        } == true -> "No public post links found on your sources"
                        (outcome.report?.postsInspected ?: 0) > 0 ->
                            "Read ${outcome.report?.postsInspected ?: 0} posts, but found no new chapter captions"
                        else -> "Nothing new right now"
                    }))
        }
    }

    fun setBatchSize(size: Int) {
        DiscoverQueue.setBatchSize(syncPrefs, size)
        _state.update { it.copy(batchSize = DiscoverQueue.batchSize(syncPrefs)) }
    }

    fun setSyncEnabled(enabled: Boolean) {
        _state.update { it.copy(syncEnabled = enabled) }
        syncPrefs.edit().putBoolean("enabled", enabled).apply()
        if (enabled) {
            SyncService.start(getApplication())
            BackgroundSyncWorker.schedule(getApplication())
        } else {
            SyncService.stop(getApplication())
            BackgroundSyncWorker.cancel(getApplication())
        }
    }

    fun setIntervalMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(SyncSchedule.MIN_MINUTES, SyncSchedule.MAX_MINUTES)
        syncPrefs.edit().putInt("interval_minutes", clamped).apply()
        _state.update { it.copy(intervalMinutes = clamped) }
        BackgroundSyncWorker.schedule(getApplication())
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
            kotlinx.coroutines.delay(500)
            withContext(Dispatchers.IO) { store.saveProgress(chapterId, page) }
        }
    }

    fun openNextChapter() {
        val reader = _state.value.reader ?: return
        val next = store.nextChapter(reader.chapter.seriesId, reader.chapter.number) ?: return
        if (next.hasPages) openChapter(next.id) else fetchChapter(next.id)
    }

    private suspend fun refreshDetailAndLibrary() {
        val detail = _state.value.detail
        val refreshed = detail?.let { store.seriesDetail(it.series.id) }
        val all = store.series()
        _state.update { it.copy(detail = refreshed, series = all) }
    }

    override fun onCleared() {
        super.onCleared()
        store.close()
    }

    private fun launchIo(block: suspend () -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { block() } }
    }
}

/** Chapter ids that actually still own page rows, used for orphan sweeping. */
fun Store.chapterIdsWithPages(): Set<Long> =
    readableDatabase.rawQuery("SELECT DISTINCT version_id FROM catalog_pages", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getLong(0)) }
    }
