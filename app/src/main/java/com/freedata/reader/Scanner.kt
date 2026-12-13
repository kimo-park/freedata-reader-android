package com.freedata.reader

/** What one source contributed to a scan. Health tracking is built from these. */
data class SourceResult(
    val source: String,
    val failure: Failure,
    val linksSeen: Int,
    val added: Int,
    val retryAfterMs: Long? = null,
)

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
    val results: List<SourceResult> = emptyList(),
    val newSeries: Int = 0,
    val batchFull: Boolean = false,
) {
    val reachedAnything: Boolean get() = results.any { it.failure == Failure.NONE || it.failure == Failure.EMPTY }
}

/** Injected clock so the scan loop is deterministic in tests. */
fun interface Clock { fun now(): Long }

/**
 * The invisible engine. Given a source list it walks the sources that are due, pulls every post
 * link it can see, reads each post's public metadata once, and files recognisable chapters into
 * their series.
 *
 * Every step is bounded and every failure is classified rather than thrown, so one hostile or
 * broken source cannot stop the rest of the scan.
 */
object Scanner {
    const val MAX_SOURCES = 12
    const val MAX_POSTS_PER_SOURCE = 60
    private const val MAX_ADDED_PER_RUN = 400
    private const val MAX_CONSECUTIVE_FAILURES = 5

    /** Once the new-series budget is spent, keep updating known series but with a smaller cap. */
    private const val KNOWN_ONLY_POSTS_PER_SOURCE = 25

    data class Options(
        val maxSources: Int = MAX_SOURCES,
        val maxPostsPerSource: Int = MAX_POSTS_PER_SOURCE,
        val budgetMs: Long = 8 * 60 * 1000,
        /** Skip sources that are not eligible yet. */
        val respectCooldown: Boolean = true,
        /**
         * How many brand-new series one pass may introduce. Existing series keep receiving new
         * chapters without counting against this, so an established library still updates.
         */
        val newSeriesBudget: Int = DiscoverQueue.DEFAULT_BATCH,
    )

    fun run(
        store: Store,
        sources: List<String>,
        health: Map<String, SourceHealth> = emptyMap(),
        options: Options = Options(),
        clock: Clock = Clock { System.currentTimeMillis() },
        onProgress: (ScanState) -> Unit = {},
        discover: (String) -> List<String> = PostInspector::discover,
        meta: (String) -> PostInspector.Meta = PostInspector::inspectMeta,
    ): ScanReport {
        val now = clock.now()
        val distinct = sources.distinct()

        // Only due sources, ordered by the retry policy. This is what stops the app from
        // hammering a blocked source every few minutes.
        val due = if (!options.respectCooldown) distinct else {
            val bySource = health.mapValues { it.value }
            RetryPolicy.order(
                distinct.map { bySource[it] ?: SourceHealth(source = it) }, now)
                .filter { it.eligibleAt(now) }
                .map { it.source }
        }
        val selected = due.take(options.maxSources.coerceAtLeast(1))

        var state = ScanState(running = true, sourceTotal = selected.size)
        fun publish() = onProgress(state)

        val started = clock.now()
        val results = mutableListOf<SourceResult>()
        var inspected = 0
        var newPosts = 0
        // Series already in the library at the start of this pass, so "new" means genuinely new.
        val knownSeries = store.series().map { it.key }.toHashSet()
        var newSeriesUsed = 0
        var budgetExhausted = false
        val touched = linkedSetOf<String>()
        publish()

        for ((index, source) in selected.withIndex()) {
            if (clock.now() - started > options.budgetMs) break
            if (store.sources().none { it == source }) continue // removed mid-run

            state = state.copy(sourceIndex = index + 1, currentSource = source)
            publish()

            val links = try {
                discover(source)
            } catch (e: FetchFailure) {
                results += SourceResult(source, e.failure, 0, 0, e.retryAfterMs)
                state = state.copy(unavailable = state.unavailable + 1)
                publish()
                continue
            } catch (e: Exception) {
                // Unknown failure: treat as unexpected shape so it backs off but keeps a chance.
                results += SourceResult(source, Failure.UNEXPECTED_SHAPE, 0, 0)
                state = state.copy(unavailable = state.unavailable + 1)
                publish()
                continue
            }

            if (links.isEmpty()) {
                // Reached the page, no links today. A success with nothing new.
                results += SourceResult(source, Failure.EMPTY, 0, 0)
                state = state.copy(unavailable = state.unavailable + 1)
                publish()
                continue
            }

            // A full batch does not stop the pass; it only stops *new* series from entering.
            // The remaining posts are still read so existing series get their new chapters.
            val postsToRead = if (newSeriesUsed >= options.newSeriesBudget)
                links.take(KNOWN_ONLY_POSTS_PER_SOURCE)
            else links.take(options.maxPostsPerSource)

            val known = store.checkedPosts(source)
            var perSourceAdded = 0
            var failuresInARow = 0
            var worstFailure = Failure.NONE
            var postsRead = 0
            var retryHint: Long? = null

            for (link in postsToRead) {
                if (clock.now() - started > options.budgetMs) break
                if (failuresInARow >= MAX_CONSECUTIVE_FAILURES) break
                if (state.added >= MAX_ADDED_PER_RUN) break
                if (Thread.currentThread().isInterrupted) break

                val wasKnown = known.contains(link)
                if (wasKnown) continue

                val info = try {
                    meta(link)
                } catch (e: FetchFailure) {
                    failuresInARow++
                    if (e.retryAfterMs != null) retryHint = e.retryAfterMs
                    worstFailure = escalate(worstFailure, e.failure)
                    // "Inspected" counts attempts that reached the network, including refusals,
                    // so a rate-limited run honestly reports one attempt rather than zero.
                    inspected++
                    state = state.copy(postsInspected = inspected)
                    publish()
                    // A rate limit or block on one post means the whole source is in trouble.
                    // Stop before touching the rest of the timeline.
                    if (e.failure == Failure.RATE_LIMITED || e.failure == Failure.BLOCKED) break
                    // Otherwise remember it so a dead post is not re-fetched every pass.
                    store.markChecked(source, link)
                    continue
                } catch (e: Exception) {
                    failuresInARow++
                    worstFailure = escalate(worstFailure, Failure.UNEXPECTED_SHAPE)
                    inspected++
                    state = state.copy(postsInspected = inspected)
                    publish()
                    store.markChecked(source, link)
                    continue
                }

                failuresInARow = 0
                postsRead++
                inspected++

                val captions = (listOfNotNull(info.description) + info.captionCandidates).distinct()
                // Explicit title+number captions are authoritative. Only if none exists may a
                // number-only caption inherit the public page/post title as its series context.
                val fromCaption = captions.asSequence().mapNotNull { CatalogKeys.guess(it) }.firstOrNull()
                    ?: captions.asSequence().mapNotNull { CatalogKeys.guessWithContext(it, info.title) }.firstOrNull()
                if (fromCaption != null) {
                    val (seriesTitle, number) = fromCaption
                    val key = CatalogKeys.title(seriesTitle)
                    val isNewSeries = key !in knownSeries
                    // A brand-new series only gets in while the batch has room. Chapters of a
                    // series we already have are always imported: that is the "update" half.
                    if (isNewSeries && newSeriesUsed >= options.newSeriesBudget) {
                        budgetExhausted = true
                    } else {
                        if (store.addChapter(seriesTitle, number, source, link, guessed = true)) {
                            state = state.copy(added = state.added + 1)
                            perSourceAdded++
                            touched += key
                            if (isNewSeries) {
                                knownSeries += key
                                newSeriesUsed++
                            }
                        }
                        val cover = info.image?.takeIf { CatalogKeys.isCover(it) }
                        if (cover != null) store.enrichSeries(key, null, cover)
                    }
                }

                store.markChecked(source, link)
                state = state.copy(
                    postsInspected = inspected,
                    seriesTouched = touched.size,
                    postsSeen = state.postsSeen + links.size)
                publish()
                if (!wasKnown) newPosts++
            }

            // A rate limit or block anywhere in the timeline marks the source, even if a post
            // or two got through first, because the next pass will be refused too. Otherwise the
            // source is fine as soon as one post was readable.
            val hardStop = worstFailure == Failure.RATE_LIMITED || worstFailure == Failure.BLOCKED
            val sourceFailure = when {
                hardStop -> worstFailure
                postsRead > 0 -> Failure.NONE
                worstFailure != Failure.NONE -> worstFailure
                else -> Failure.NONE
            }
            results += SourceResult(source, sourceFailure, links.size, perSourceAdded, retryHint)
            if (sourceFailure != Failure.NONE) {
                state = state.copy(unavailable = state.unavailable + 1)
                publish()
            }

            // One cheap metadata pass per source, so a Page contributes a real synopsis and cover
            // even when none of its captions carry one.
            if (clock.now() - started <= options.budgetMs) {
                try {
                    val info = PostInspector.sourceMeta(source)
                    info.title?.let { CatalogKeys.display(it) }?.let { title ->
                        val key = CatalogKeys.title(title)
                        val cover = info.image?.takeIf { CatalogKeys.isCover(it) }
                        store.enrichSeries(key, info.description, cover)
                        touched += key
                    }
                } catch (_: Exception) {
                    // Metadata is a bonus; never fail a scan over it.
                }
            }
        }

        state = state.copy(
            running = false,
            finished = true,
            cancelled = Thread.currentThread().isInterrupted)
        publish()
        return ScanReport(
            sources = selected.size,
            postsSeen = newPosts,
            postsInspected = inspected,
            added = state.added,
            series = touched.size,
            unavailable = state.unavailable,
            cancelled = state.cancelled,
            results = results,
            newSeries = newSeriesUsed,
            batchFull = budgetExhausted)
    }

    private fun escalate(current: Failure, next: Failure): Failure = when {
        current == Failure.BLOCKED || next == Failure.BLOCKED -> Failure.BLOCKED
        current == Failure.RATE_LIMITED || next == Failure.RATE_LIMITED -> Failure.RATE_LIMITED
        current == Failure.LOGIN_WALL || next == Failure.LOGIN_WALL -> Failure.LOGIN_WALL
        current == Failure.NETWORK || next == Failure.NETWORK -> Failure.NETWORK
        current == Failure.UNEXPECTED_SHAPE || next == Failure.UNEXPECTED_SHAPE -> Failure.UNEXPECTED_SHAPE
        else -> Failure.NONE
    }
}
