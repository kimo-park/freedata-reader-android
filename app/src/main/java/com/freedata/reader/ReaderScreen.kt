package com.freedata.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Full-screen reader. Immersive by default: taps toggle a thin chrome bar, the left and right
 * thirds page, and both reading modes remember the page you stopped on.
 *
 * Gestures live on the pager/list itself rather than on overlays, so swipe-to-page and
 * scroll-to-read keep working.
 */
@Composable
fun ReaderScreen(
    state: ReaderState,
    startPage: Int,
    paged: Boolean,
    onToggleMode: () -> Unit,
    onBack: () -> Unit,
    onNextChapter: (() -> Unit)?,
    onPageChanged: (Int) -> Unit,
) {
    val pages = state.pages
    var chrome by rememberSaveable { mutableStateOf(true) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val safeStart = startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    var index by remember(state.chapter.id) { mutableIntStateOf(safeStart) }
    var sliderValue by remember(state.chapter.id) { mutableFloatStateOf(safeStart.toFloat()) }

    // The bottom bar lives outside the pager/list, so it seeks them through these handles.
    var pagerStateRef by remember { mutableStateOf<PagerState?>(null) }
    var listStateRef by remember { mutableStateOf<androidx.compose.foundation.lazy.LazyListState?>(null) }

    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            pages.isEmpty() -> Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.reader_empty), color = Color.White)
                Text(
                    stringResource(R.string.reader_tap_hint),
                    color = Color.White.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 8.dp))
            }

            paged -> {
                val pager = rememberPagerState(initialPage = safeStart, pageCount = { pages.size })
                androidx.compose.runtime.SideEffect { pagerStateRef = pager }
                LaunchedEffect(pager) {
                    snapshotFlow { pager.currentPage }.distinctUntilChanged().collect {
                        index = it
                        sliderValue = it.toFloat()
                        onPageChanged(it)
                    }
                }
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize().pointerInput(pages.size) {
                        detectTapGestures { offset ->
                            val third = size.width / 3f
                            when {
                                offset.x < third -> if (pager.currentPage > 0) {
                                    scope.launch { pager.scrollToPage(pager.currentPage - 1) }
                                } else chrome = !chrome
                                offset.x > 2 * third -> if (pager.currentPage < pages.lastIndex) {
                                    scope.launch { pager.scrollToPage(pager.currentPage + 1) }
                                } else onNextChapter?.invoke()
                                else -> chrome = !chrome
                            }
                        }
                    }) { page ->
                    AsyncImage(
                        model = pages[page],
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize())
                }
            }

            else -> {
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeStart)
                androidx.compose.runtime.SideEffect { listStateRef = listState }
                LaunchedEffect(listState) {
                    snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect {
                        index = it
                        sliderValue = it.toFloat()
                        onPageChanged(it)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val third = size.width / 3f
                            // In vertical mode a left/right tap still scrolls by a screenful so
                            // the mode behaves the same way for someone used to paging.
                            when {
                                offset.x < third -> chrome = !chrome
                                offset.x > 2 * third -> onNextChapter?.invoke()
                                else -> chrome = !chrome
                            }
                        }
                    }) {
                    itemsIndexed(pages, key = { i, uri -> "$i:$uri" }) { _, uri ->
                        AsyncImage(
                            model = uri,
                            contentDescription = null,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(color = Color.Black.copy(alpha = 0.72f)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.chapter_label, state.chapter.number),
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall)
                        Text(
                            state.chapter.seriesTitle,
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onToggleMode) {
                        Text(
                            stringResource(if (paged) R.string.vertical else R.string.paged),
                            color = Color.White)
                    }
                }
            }
        }

        if (pages.isNotEmpty()) {
            AnimatedVisibility(
                visible = chrome,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)) {
                Surface(color = Color.Black.copy(alpha = 0.72f)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                        Text(
                            stringResource(
                                R.string.page,
                                (index + 1).coerceIn(1, pages.size),
                                pages.size),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall)
                        if (pages.size > 1) {
                            Slider(
                                value = sliderValue.coerceIn(0f, (pages.size - 1).toFloat()),
                                onValueChange = { sliderValue = it },
                                onValueChangeFinished = {
                                    val target = sliderValue.toInt().coerceIn(0, pages.lastIndex)
                                    index = target
                                    onPageChanged(target)
                                    scope.launch {
                                        pagerStateRef?.scrollToPage(target)
                                        listStateRef?.scrollToItem(target)
                                    }
                                },
                                valueRange = 0f..(pages.size - 1).toFloat())
                        }
                    }
                }
            }
        }
    }
}
