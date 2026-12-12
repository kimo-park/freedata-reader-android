package com.freedata.reader

/** Bounded, logged-out foreground sync; unknown or blocked feeds remain unknown. */
data class SyncReport(val sources: Int, val links: Int, val added: Int, val unavailable: Int)

object SourceSync {
    fun run(store: ChapterStore, sources: List<String>,
            discover: (String) -> List<String> = PostInspector::discover,
            inspect: (String) -> PostPreview = PostInspector::inspect): SyncReport {
        var checked = 0; var linksChecked = 0; var added = 0; var unavailable = 0
        sources.take(3).forEach sourceLoop@ { source ->
            checked++
            val result = runCatching { discover(source) }.getOrNull()
            if (result == null || result.isEmpty()) { unavailable++; return@sourceLoop }
            val seen = store.checkedPosts(source)
            result.asSequence().distinct().filterNot { it in seen }.take(5).forEach postLoop@ { link ->
                if (source !in store.loadSources()) return@postLoop
                linksChecked++
                val preview = runCatching { inspect(link) }.getOrNull() ?: return@postLoop
                CatalogKeys.guess(preview.description)?.let { (name, number) ->
                    if (store.addVersion(name, number, source, link, guessed = true)) added++
                }
                store.markChecked(source, link)
            }
        }
        return SyncReport(checked, linksChecked, added, unavailable)
    }
}
