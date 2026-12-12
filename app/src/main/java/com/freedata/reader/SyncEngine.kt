package com.freedata.reader

import android.content.Context

/** What one automatic pass did. Used for the notification text and for scheduling. */
data class SyncOutcome(
    val report: ScanReport?,
    val newChapters: Int,
    val seriesTouched: Int,
    val dueSources: Int,
    val blockedSources: Int,
) {
    val foundSomething: Boolean get() = newChapters > 0
}

/**
 * One automatic refresh pass: run the scanner over the due sources, then write the per-source
 * health so the next pass knows what to skip.
 *
 * This is the only place the app decides to touch the network on its own, which keeps the
 * throttling rules in one auditable spot.
 */
object SyncEngine {

    /** Sources that are worth keeping are the ones in the user's library. */
    fun dueSources(store: Store, health: Map<String, SourceHealth>, now: Long): List<String> {
        val all = store.sources()
        return RetryPolicy.order(all.map { health[it] ?: SourceHealth(source = it) }, now)
            .filter { it.eligibleAt(now) }
            .map { it.source }
    }

    fun runOnce(
        context: Context,
        store: Store,
        clock: Clock = Clock { System.currentTimeMillis() },
        onProgress: (ScanState) -> Unit = {},
        discover: (String) -> List<String> = PostInspector::discover,
        meta: (String) -> PostInspector.Meta = PostInspector::inspectMeta,
    ): SyncOutcome {
        val now = clock.now()
        val health = store.health()
        val sources = store.sources()

        if (sources.isEmpty()) {
            return SyncOutcome(null, 0, 0, 0, 0)
        }

        val due = dueSources(store, health, now)
        if (due.isEmpty()) {
            val blocked = sources.count { s -> (health[s]?.eligibleAt(now) ?: true).not() }
            return SyncOutcome(null, 0, 0, 0, blocked)
        }

        // The batch size is a user preference, so it must reach the scanner on every path
        // (automatic service pass, worker, and the "Check now" button) rather than defaulting.
        val batch = DiscoverQueue.batchSize(
            context.getSharedPreferences("sync", Context.MODE_PRIVATE))
        val report = Scanner.run(
            store = store,
            sources = sources,
            health = health,
            options = Scanner.Options(newSeriesBudget = batch),
            clock = clock,
            onProgress = onProgress,
            discover = discover,
            meta = meta)

        // Persist the verdict for every source the scan touched.
        for (result in report.results) {
            val previous = health[result.source] ?: SourceHealth(source = result.source)
            val next = RetryPolicy.apply(previous, result.failure, clock.now(), result.retryAfterMs)
            store.saveHealth(next)
        }

        // Sources skipped this pass still count as "blocked" for the UI summary.
        val blocked = sources.size - due.size

        return SyncOutcome(
            report = report,
            newChapters = report.added,
            seriesTouched = report.series,
            dueSources = due.size,
            blockedSources = blocked)
    }
}
