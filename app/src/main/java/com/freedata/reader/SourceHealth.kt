package com.freedata.reader

import java.util.concurrent.ThreadLocalRandom

/**
 * Why a source attempt failed. The taxonomy drives the retry policy, so a rate limit is not
 * treated like a dropped packet and a private group is not retried every two minutes forever.
 */
enum class Failure {
    NONE,
    /** DNS, timeout, connection reset. Transient, retry soon with backoff. */
    NETWORK,
    /** HTTP 429 or an explicit rate-limit page. Back off hard and respect the hint. */
    RATE_LIMITED,
    /** Login interstitial or consent wall. The source will not yield links while logged out. */
    LOGIN_WALL,
    /** 403/blocked/robots. Treat as unavailable; long cool-off. */
    BLOCKED,
    /** Reached the page but nothing parseable. Not a failure, just no news. */
    EMPTY,
    /** Reached and parsed, but the shape was not what we expected (Facebook changed). */
    UNEXPECTED_SHAPE,
}

/**
 * Per-source health. Persisted so a cold start does not immediately hammer a source that was
 * blocked an hour ago.
 */
data class SourceHealth(
    val source: String,
    val failures: Int = 0,
    val successes: Int = 0,
    val lastAttemptAt: Long = 0,
    val lastSuccessAt: Long = 0,
    val nextEligibleAt: Long = 0,
    val lastFailure: Failure = Failure.NONE,
    /** Set when a response told us how long to wait (Retry-After). */
    val cooldownUntil: Long = 0,
) {
    val isBlocked: Boolean get() = lastFailure == Failure.BLOCKED || lastFailure == Failure.LOGIN_WALL
    val neverSucceeded: Boolean get() = successes == 0

    fun eligibleAt(now: Long): Boolean = now >= maxOf(nextEligibleAt, cooldownUntil)
}

/**
 * The retry policy. Every rule here exists because of a specific wall the scanner can hit.
 *
 * - Transient network trouble retries quickly, then backs off exponentially.
 * - A rate limit parks the source for a long time; hammering it is how an app gets banned.
 * - A login wall or hard block parks it for hours, and success is required to un-park it.
 * - Consecutive failures never overflow or schedule a retry in the past.
 */
object RetryPolicy {

    /** Fast retry after the first transient failure: the source may simply have been slow. */
    const val BASE_BACKOFF_MS = 60_000L
    const val MAX_BACKOFF_MS = 60L * 60 * 1000

    /** Rate limits and blocks are measured in hours, not minutes. */
    const val RATE_LIMIT_MS = 30L * 60 * 1000

    /** Even a "retry after 1 second" response is held for this long. */
    const val MIN_RATE_LIMIT_MS = 2L * 60 * 1000
    const val BLOCKED_MS = 6L * 60 * 60 * 1000
    const val LOGIN_WALL_MS = 12L * 60 * 60 * 1000

    /** After this many consecutive failures a source is considered stale and cooled off. */
    const val STALE_AFTER_FAILURES = 6

    /** A source that has never yielded anything gets the longest leash. */
    const val NEVER_SUCCEEDED_MS = 24L * 60 * 60 * 1000

    private const val MAX_EXPONENT = 10

    /**
     * Applies one attempt result. [now] is injected so the policy is deterministic in tests.
     */
    fun apply(health: SourceHealth, failure: Failure, now: Long, retryAfterMs: Long? = null): SourceHealth {
        if (failure == Failure.NONE || failure == Failure.EMPTY) {
            // Reaching the page counts as a success even when there is nothing new today.
            return health.copy(
                failures = 0,
                successes = health.successes + 1,
                lastAttemptAt = now,
                lastSuccessAt = now,
                nextEligibleAt = now,
                cooldownUntil = 0,
                lastFailure = Failure.NONE)
        }

        val failures = (health.failures + 1).coerceAtMost(1000)
        val delay = when (failure) {
            // If the server told us how long to wait, that wins over our default: ignoring a
            // "retry after 10 minutes" hint and waiting 30 is how a client gets a longer ban.
            // A nonsense hint (zero or negative) still cannot drop below the floor.
            Failure.RATE_LIMITED -> retryAfterMs?.coerceAtLeast(MIN_RATE_LIMIT_MS) ?: RATE_LIMIT_MS
            Failure.BLOCKED -> BLOCKED_MS
            Failure.LOGIN_WALL -> LOGIN_WALL_MS
            Failure.NETWORK -> backlog(failures)
            Failure.UNEXPECTED_SHAPE -> maxOf(backlog(failures), BASE_BACKOFF_MS)
            Failure.EMPTY, Failure.NONE -> 0
        }
        // A source that has produced nothing ever is probably not a chapter source at all.
        val stale = neverProvenUseful(health) && failures >= STALE_AFTER_FAILURES
        val effective = if (stale) maxOf(delay, NEVER_SUCCEEDED_MS) else delay

        return health.copy(
            failures = failures,
            lastAttemptAt = now,
            lastFailure = failure,
            nextEligibleAt = now + effective,
            cooldownUntil = if (retryAfterMs != null)
                now + retryAfterMs.coerceAtLeast(MIN_RATE_LIMIT_MS) else health.cooldownUntil)
    }

    private fun neverProvenUseful(health: SourceHealth) = health.successes == 0

    /** Exponential backoff with jitter, capped. */
    fun backlog(failures: Int): Long {
        val exponent = failures.coerceIn(1, MAX_EXPONENT)
        val base = BASE_BACKOFF_MS shl (exponent - 1)
        val capped = base.coerceAtMost(MAX_BACKOFF_MS)
        // +/-20% so a hundred devices waking together do not all retry in the same second.
        val jitter = (capped * 0.2).toLong()
        return (capped + ThreadLocalRandom.current().nextLong(-jitter, jitter + 1)).coerceAtLeast(1_000L)
    }

    /** Deterministic variant used by tests and by anything that must be reproducible. */
    fun backlogExact(failures: Int): Long {
        val exponent = failures.coerceIn(1, MAX_EXPONENT)
        return (BASE_BACKOFF_MS shl (exponent - 1)).coerceAtMost(MAX_BACKOFF_MS)
    }

    /**
     * Sources are attempted in this order: ones that have never been tried, then ones that are
     * due and have worked before, then the blind. Within a bucket, the longest-waiting goes first.
     */
    fun order(healths: List<SourceHealth>, now: Long): List<SourceHealth> = healths
        .sortedWith(
            compareBy<SourceHealth> { it.lastAttemptAt != 0L }
                .thenByDescending { it.successes }
                .thenBy { if (it.eligibleAt(now)) 0 else 1 }
                .thenBy { it.lastAttemptAt })
}
