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

data class SeriesDetail(val series: Series, val chapters: List<Chapter>)

data class ReaderState(val chapter: Chapter, val pages: List<String>)
