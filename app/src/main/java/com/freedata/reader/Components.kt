package com.freedata.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/** Stable pastel derived from the series name, so a coverless series is still recognisable. */
private fun placeholderBrush(key: String): Brush {
    val hue = (key.hashCode() * 47).and(0xFF)
    val a = Color.hsl(hue.toFloat(), 0.32f, 0.30f)
    val b = Color.hsl(((hue + 40) % 256).toFloat(), 0.38f, 0.18f)
    return Brush.linearGradient(listOf(a, b))
}

private fun initials(title: String): String =
    title.trim().split(' ').filter { it.isNotEmpty() }.take(2).joinToString(" ") { it.first().uppercase() }

/**
 * A cover with a generated fallback. Never shows a blank white square: series without art get a
 * deterministic coloured tile with their initials, matching how the library sorts them.
 */
@Composable
fun Cover(
    model: String?,
    title: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(placeholderBrush(title))) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize())
        }
        if (model == null) {
            Text(
                text = initials(title),
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(8.dp))
        }
    }
}

/** Grid tile used by the library: cover, unread badge, title, progress. */
@Composable
fun SeriesGridCard(series: Series, onClick: () -> Unit) {
    Column(Modifier.clickableCard(onClick)) {
        Box {
            Cover(
                model = series.cover,
                title = series.title,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.7f))
            if (series.unread > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(6.dp).align(Alignment.TopEnd)) {
                    Text(
                        text = series.unread.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
        Text(
            series.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp))
        Text(
            stringResource(R.string.chapter_count, series.chapterCount),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Wide list row used by the library's list mode and search results. */
@Composable
fun SeriesRow(series: Series, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickableCard(onClick).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Cover(model = series.cover, title = series.title, modifier = Modifier.size(width = 56.dp, height = 78.dp))
        Column(Modifier.fillMaxWidth()) {
            Text(series.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            series.description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                stringResource(R.string.progress_line, series.readCount, series.chapterCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
            if (series.chapterCount > 0) {
                LinearProgressIndicator(
                    progress = { series.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
    }
}

/** One chapter alternative row: number, source, page state, unread dot. */
@Composable
fun ChapterRow(
    chapter: Chapter,
    onClick: () -> Unit,
    onToggleRead: () -> Unit,
    onMenu: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickableCard(onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.padding(end = 12.dp)) {
            Text(
                stringResource(R.string.chapter_label, chapter.number),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (chapter.read) FontWeight.Normal else FontWeight.SemiBold,
                color = if (chapter.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text(
                when {
                    chapter.pageCount > 0 -> stringResource(R.string.pages_local, chapter.pageCount)
                    else -> stringResource(R.string.pages_none)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.fillMaxWidth()) {
            Text(
                chapter.seriesTitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chapter.guessed || chapter.partial) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (chapter.guessed) Badge(stringResource(R.string.badge_auto), MaterialTheme.colorScheme.secondary)
                    if (chapter.partial) Badge(stringResource(R.string.badge_partial), MaterialTheme.colorScheme.error)
                }
            }
        }
        androidx.compose.material3.Checkbox(checked = chapter.read, onCheckedChange = { onToggleRead() })
    }
}

@Composable
fun Badge(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(4.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

/**
 * Clickable without a ripple-heavy Material default so long lists stay readable. Kept as a
 * named helper so every row/card in the app behaves identically.
 */
fun Modifier.clickableCard(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)
