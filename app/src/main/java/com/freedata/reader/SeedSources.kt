package com.freedata.reader

/**
 * Starting sources, and the answer to "why is my library empty on first launch?"
 *
 * The app never asks the user for a link. That means it has to arrive with something to scan.
 * This list is the single place that seed lives.
 *
 * Only URLs that are actually expected to resolve belong here. Inventing plausible-looking Page
 * URLs would be worse than an empty list: the scanner would spend its first six passes on 404s,
 * the health table would mark them blocked, and the app would look broken rather than quiet.
 *
 * The first entry is the owner's Page from the original build, kept so an existing install does
 * not lose its source. Add real public Pages and groups below it; each is validated on first use
 * and backed off automatically if it stops working.
 */
object SeedSources {

    val pages: List<String> = listOf(
        // Owner's Page, present since the first build.
        "https://www.facebook.com/share/1K9zmxFsNg/",
    )

    /**
     * Applied once per install. Additive: an existing library keeps every source it already has,
     * and a user who deleted all of them is not re-seeded against their wishes on every launch.
     */
    fun ensureSeeded(store: Store, prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        if (store.sources().isEmpty()) {
            pages.forEach { url -> runCatching { store.addSource(url) } }
        }
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    const val KEY_SEEDED = "seeded"
}
