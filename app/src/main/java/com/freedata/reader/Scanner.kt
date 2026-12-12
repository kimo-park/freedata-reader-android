package com.freedata.reader

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/** Progress for the UI. Cheap to copy and safe to publish from a worker thread. */
data class ScanState(
    val running: Boolean = false,
    val sourceIndex: Int = 0,
    val sourceTotal: Int = 0,
    val currentSource: String? = null,
    val postsSeen: Int = 0,
    val postsInspected: Int = 0,
    val added: Int = 0,
    val seriesTouched: Int = 0,
    val unavailable: Int = 0,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
)

data class ScanReport(
    val sources: Int,
    val postsSeen: Int,
    val postsInspected: Int,
    val added: Int,
    val series: Int,
    val unavailable: Int,
    val cancelled: Boolean,
)

/**
 * Wide, automatic discovery. Given a source list it walks every source, pulls all post links it
 * can see from logged-out HTML and embedded payloads, reads each post's public metadata once,
 * and files the result into a series with cover, description and ordered chapters.
 *
 * Design rules kept from the original: bounded work, nothing is invented when a feed is
 * unavailable, and every guessed match stays marked unverified.
 */
object Scanner {
    /** Hard ceilings so an automatic run cannot become an unbounded crawl. */
    const val MAX_SOURCES = 12
    const val MAX_POSTS_PER_SOURCE = 60
    private const val MAX_ADDED_PER_RUN = 400
    private const val MAX_FAILURES_PER_SOURCE = 6

    data class Options(
        val maxSources: Int = MAX_SOURCES,
        val maxPostsPerSource: Int = MAX_POSTS_PER_SOURCE,
        val budgetMs: Long = 8 * 60 * 1000,
    )

    fun run(
        store: Store,
        sources: List<String>,
        options: Options = Options(),
        onProgress: (ScanState) -> Unit = {},
        discover: (String) -> List<String> = PostInspector::discover,
        meta: (String) -> PostInspector.Meta = PostInspector::inspectMeta,
    ): ScanReport {
        val selected = sources.distinct().take(options.maxSources.coerceAtLeast(1))
        var state = ScanState(running = true, sourceTotal = selected.size)
        fun publish() = onProgress(state)

        val started = System.currentTimeMillis()
        var inspected = 0
        var seen = 0
        var failures = 0
        var newPosts = 0
        val touched = linkedSetOf<String>()
        publish()

        for ((index, source) in selected.withIndex()) {
            if (System.currentTimeMillis() - started > options.budgetMs) break
            if (store.sources().none { it == source }) continue // removed mid-run
            state = state.copy(sourceIndex = index + 1, currentSource = source)
            publish()

            val links = runCatching { discover(source) }.getOrDefault(emptyList())
            if (links.isEmpty()) {
                state = state.copy(unavailable = state.unavailable + 1)
                publish()
                continue
            }
            seen += links.size

            // Known posts are still revisited (cheap, idempotent) so a series can later gain a
            // cover or description; the set is only used to report how much was genuinely new.
            val known = store.checkedPosts(source)

            for (link in links.take(options.maxPostsPerSource)) {
                if (System.currentTimeMillis() - started > options.budgetMs) break
                if (failures >= MAX_FAILURES_PER_SOURCE) break
                if (state.added >= MAX_ADDED_PER_RUN) break
                // Revisiting a known post is what lets a series later gain a cover or a
                // description once the source exposes one; it is cheap because addChapter
                // is idempotent on (source, post).
                val wasKnown = known.contains(link)

                val info = runCatching { meta(link) }.getOrNull()
                inspected++
                if (info == null) {
                    failures++
                    // Still mark it: a repeatedly failing post must not be re-fetched forever.
                    store.markChecked(source, link)
                    state = state.copy(postsInspected = inspected)
                    publish()
                    continue
                }

                val fromCaption = CatalogKeys.guess(info.description)
                // Only an explicit "Title : number" caption creates a chapter. The Page's own
                // title is used for metadata, never as a chapter heading.
                val seriesTitle = fromCaption?.first
                val number = fromCaption?.second

                if (seriesTitle != null && number != null) {
                    if (store.addChapter(seriesTitle, number, source, link, guessed = true)) {
                        state = state.copy(added = state.added + 1)
                        touched += CatalogKeys.title(seriesTitle)
                    }
                }

                val cover = info.image.takeIf { CatalogKeys.isCover(it) }
                // A post's own description is a chapter caption, not a series synopsis, so only
                // use it when there is nothing better. The Page pass below fills real synopses.
                if (seriesTitle != null && cover != null) {
                    store.enrichSeries(CatalogKeys.title(seriesTitle), null, cover)
                }
                store.markChecked(source, link)
                state = state.copy(
                    postsInspected = inspected,
                    seriesTouched = touched.size,
                    postsSeen = seen)
                publish()
                if (!wasKnown) newPosts++
                if (Thread.currentThread().isInterrupted) break
            }
        }

        // One cheap metadata pass per source. This is what gives a Page's series a real
        // description and cover even when none of its individual captions carry one.
        for (source in selected) {
            if (System.currentTimeMillis() - started > options.budgetMs) break
            val info = runCatching { PostInspector.sourceMeta(source) }.getOrNull() ?: continue
            val title = info.title?.let { CatalogKeys.display(it) } ?: continue
            val key = CatalogKeys.title(title)
            val cover = info.image?.takeIf { CatalogKeys.isCover(it) }
            store.enrichSeries(key, info.description, cover)
            touched += key
        }

        state = state.copy(running = false, finished = true, cancelled = isCancelled())
        publish()
        return ScanReport(
            sources = selected.size, postsSeen = newPosts, postsInspected = inspected,
            added = state.added, series = touched.size, unavailable = state.unavailable,
            cancelled = state.cancelled)
    }

    private fun isCancelled(): Boolean = Thread.currentThread().isInterrupted

    /** Wraps one network step in the shared time budget and cooperative cancellation. */
    suspend fun <T> guarded(block: () -> T): T = withTimeout(PostInspector.REQUEST_BUDGET_MS) {
        currentCoroutineContext().ensureActive()
        block()
    }
}
