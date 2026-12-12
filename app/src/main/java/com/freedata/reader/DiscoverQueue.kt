package com.freedata.reader

import android.content.SharedPreferences

/**
 * Turns "find me series" into a trickle instead of a flood.
 *
 * Facebook has far more series than any phone should pull in one go, and a user who opens the app
 * for the first time should not pay for a thousand page loads. So a pass introduces at most
 * [DEFAULT_BATCH] brand-new series and then stops taking new ones; the next pass picks up the next
 * batch and continues. A series that has already been added is never re-imported — it is matched by
 * [CatalogKeys.title] and only its *new chapters* are imported, which does not count against the
 * batch.
 *
 * The batch only limits *discovery*. Chapters of series already in the library keep arriving even
 * while the batch is full, so an established library still updates.
 */
object DiscoverQueue {

    /** How many brand-new series one pass may introduce. */
    const val DEFAULT_BATCH = 10

    /** Batch size is user-visible and clamped, so the setting can never become absurd. */
    fun batchSize(prefs: SharedPreferences): Int =
        prefs.getInt(KEY_BATCH, DEFAULT_BATCH).coerceIn(1, 50)

    fun setBatchSize(prefs: SharedPreferences, size: Int) {
        prefs.edit().putInt(KEY_BATCH, size.coerceIn(1, 50)).apply()
    }

    const val KEY_BATCH = "discover_batch"
}
