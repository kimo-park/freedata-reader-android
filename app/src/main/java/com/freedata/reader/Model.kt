package com.freedata.reader

/** A series is a local grouping of chapters that came from one or more sources. */
data class Series(
    val id: Long,
    val title: String,
    val key: String,
    val description: String?,
    val cover: String?,
    val chapterCount: Int,
    val readCount: Int,
    val latestChapter: String?,
    val updatedAt: Long,
) {
    val unread: Int get() = (chapterCount - readCount).coerceAtLeast(0)
    val progress: Float get() = if (chapterCount <= 0) 0f else readCount.toFloat() / chapterCount
}

/** One chapter alternative. A post link is a reference, not proof of readable pages. */
data class Chapter(
    val id: Long,
    val seriesId: Long,
    val seriesTitle: String,
    val number: String,
    val source: String,
    val post: String,
    val guessed: Boolean,
    val partial: Boolean,
    val pageCount: Int,
    val lastPage: Int,
    val read: Boolean,
    val addedAt: Long,
    val lastRead: Long,
) {
    val hasPages: Boolean get() = pageCount > 0
}

/**
 * One chapter number, with every source that published it. This is the shape the reader wants:
 * "chapter 60 exists, here are the three pages that posted it, pick one".
 */
data class ChapterGroup(
    val number: String,
    val alternatives: List<Chapter>,
) {
    /** Prefer a fully-downloaded alternative, then one with the most pages. */
    val best: Chapter get() = alternatives
        .sortedWith(compareByDescending<Chapter> { it.hasPages }
            .thenByDescending { it.pageCount }
            .thenBy { it.source })
        .first()

    val anyRead: Boolean get() = alternatives.any { it.read }
    val hasPages: Boolean get() = alternatives.any { it.hasPages }
}

data class SeriesDetail(
    val series: Series,
    val chapters: List<Chapter>,
    val groups: List<ChapterGroup> = emptyList(),
)

data class ReaderState(val chapter: Chapter, val pages: List<String>)
