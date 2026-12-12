package com.freedata.reader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {

    private var pendingShare: String? = null

    private fun acceptShared(intent: Intent?) {
        val text = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain")
            intent.getStringExtra(Intent.EXTRA_TEXT) else null
        val url = text?.take(8192)?.let { Regex("https://[^\\s<>]+", RegexOption.IGNORE_CASE).find(it)?.value }
            ?.trimEnd('.', ',', ')', ']', '}', '!', '?')
        val candidate = url?.takeIf { it.length <= 2048 && PostInspector.allowedUrl(it) }
        if (candidate != null) pendingShare = candidate
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); acceptShared(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        acceptShared(intent)
        setContent {
            ReaderTheme {
                val vm: ReaderViewModel = viewModel()
                ReaderRoot(vm, pendingShare) { pendingShare = null }
            }
        }
    }
}

@Composable
private fun ReaderRoot(vm: ReaderViewModel, shared: String?, onSharedConsumed: () -> Unit) {
    val activity = LocalContext.current as ComponentActivity

    // Android 13+ requires runtime notification permission. The engine shows an ongoing
    // "looking for new chapters" notification, so ask once and start the service afterwards.
    val notifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) {
        if (vm.state.value.syncEnabled) SyncService.start(activity)
    }
    LaunchedEffect(Unit) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        when {
            needsPermission ->
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            vm.state.value.syncEnabled -> SyncService.start(activity)
        }
    }

    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    // A shared Facebook link is treated as a source to add, not as a one-off post to inspect.
    LaunchedEffect(shared) {
        if (shared != null) {
            val ok = vm.addSource(shared)
            snackbar.showSnackbar(if (ok) "Source added" else "That link is not a public Facebook page")
            vm.openSettings()
            onSharedConsumed()
        }
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is Event.Notice -> snackbar.showSnackbar(event.text)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val allowed = uris.take(200).mapNotNull { uri ->
            try {
                activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                uri.toString().takeIf { it.startsWith("content://") }
            } catch (_: SecurityException) { null }
        }
        if (allowed.isNotEmpty()) vm.attachImages(allowed.distinct())
    }

    val keepAwake = state.screen is Screen.Reader
    LaunchedEffect(keepAwake) {
        if (keepAwake) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // The reader is intentionally full-bleed; every other screen honours the system bars so the
    // header and tab row never sit under the status bar on Android 15+.
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        val isReader = state.screen is Screen.Reader
        androidx.compose.foundation.layout.Box(
            if (isReader) Modifier else Modifier.padding(insets)) {
        when (val screen = state.screen) {
            Screen.Library -> LibraryScreen(
                series = state.series,
                onOpen = { vm.openSeries(it.id) },
                onSettings = { vm.openSettings() },
                lastSyncAt = state.lastSyncAt,
                coolingSources = state.coolingSources,
                loading = state.loading,
                checkingNow = state.checkingNow,
                onCheckNow = { vm.checkNow() })

            is Screen.SeriesDetail -> {
                BackHandler { vm.back() }
                val detail = state.detail
                if (detail == null || detail.series.id != screen.id) {
                    LoadingPane()
                } else {
                    SeriesScreen(
                        detail = detail,
                        onBack = { vm.back() },
                        onOpenChapter = { vm.openChapter(it.id) },
                        onFetchChapter = { vm.fetchChapter(it.id) },
                        onToggleRead = { chapter, read -> vm.toggleRead(chapter, read) },
                        onRemoveChapter = { vm.removeChapter(it.id) },
                        onRemoveSeries = { vm.removeSeries(detail.series.id) },
                        onRename = { vm.renameSeries(detail.series.id, it) },
                        busyChapterId = state.busyChapterId)
                }
            }

            Screen.Settings -> {
                BackHandler { vm.back() }
                SettingsScreen(
                    sources = state.sources,
                    syncEnabled = state.syncEnabled,
                    intervalMinutes = state.intervalMinutes,
                    lastSyncAt = state.lastSyncAt,
                    coolingSources = state.coolingSources,
                    onBack = { vm.back() },
                    onSyncEnabled = { vm.setSyncEnabled(it) },
                    onInterval = { vm.setIntervalMinutes(it) },
                    onAddSource = { vm.addSource(it) },
                    onRemoveSource = { vm.removeSource(it) },
                    batchSize = state.batchSize,
                    onBatchSize = { vm.setBatchSize(it) })
            }

            is Screen.Reader -> {
                val reader = state.reader
                if (reader == null || reader.chapter.id != screen.chapterId) {
                    LoadingPane()
                } else {
                    ReaderScreen(
                        state = reader,
                        startPage = reader.chapter.lastPage,
                        paged = state.paged,
                        onToggleMode = { vm.setPaged(!state.paged) },
                        onBack = { vm.back() },
                        onNextChapter = { vm.openNextChapter() },
                        onPageChanged = { vm.saveProgress(reader.chapter.id, it) })
                }
            }
        }
        }
    }
}

@Composable
private fun LoadingPane() {
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize(),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator()
    }
}
