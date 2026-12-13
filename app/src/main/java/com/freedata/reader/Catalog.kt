package com.freedata.reader

import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

/**
 * Series and chapter keys. A chapter key is scoped to one explicitly named series; titles are
 * never fuzzy-merged beyond the conservative Arabic folding below.
 */
object CatalogKeys {

    /** Invisible formatting characters that Arabic publishers paste in constantly. */
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
    private val TATWEEL = Regex("\\u0640")
    private val HARAKAT = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]")
    private val WHITESPACE = Regex("\\s+")
    private val GENERIC_CONTEXT_TITLES = setOf("facebook", "watch", "reels", "login", "log in", "فيسبوك", "تسجيل الدخول")

    /**
     * Normalises a series name for grouping. Beyond NFKC/lowercase this folds the Arabic
     * variants that make the same series split into two rows: alef forms, alef maqsura,
     * tatweel, diacritics and Arabic-Indic digits.
     */
    fun title(value: String): String = fold(value).trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

    /** Display form: the folding above minus the lowercasing, so casing survives in the UI. */
    fun display(value: String): String? {
        val cleaned = fold(value).trim().replace(WHITESPACE, " ")
        return cleaned.takeIf { it.isNotEmpty() && cleaned.length <= 120 }
    }

    private fun fold(value: String): String {
        var s = Normalizer.normalize(value, Normalizer.Form.NFKC)
        s = INVISIBLE.replace(s, "")
        s = TATWEEL.replace(s, "")
        s = HARAKAT.replace(s, "")
        s = s.replace('\u0623', '\u0627') // أ
            .replace('\u0625', '\u0627') // إ
            .replace('\u0622', '\u0627') // آ
            .replace('\u0671', '\u0627') // ٱ
            .replace('\u0649', '\u064A') // ى -> ي
            .replace('\u0629', '\u0647') // ة -> ه
        return foldDigits(s)
    }

    private fun foldDigits(value: String): String = buildString(value.length) {
        for (c in value) {
            when {
                c in '\u0660'..'\u0669' -> append('0' + (c - '\u0660')) // Arabic-Indic
                c in '\u06F0'..'\u06F9' -> append('0' + (c - '\u06F0')) // Extended Arabic-Indic
                else -> append(c)
            }
        }
    }

    /** Canonical chapter number, or null when the input is not a single number. */
    fun chapter(value: String): String? {
        val ascii = buildString {
            for (c in foldDigits(value.trim())) {
                val n = Character.digit(c, 10)
                when {
                    n in 0..9 -> append('0' + n)
                    c == '\u066B' || c == '\u066C' -> append('.')
                    else -> append(c)
                }
            }
        }
        if (!Regex("[0-9]{1,6}(?:\\.[0-9]{1,4})?").matches(ascii)) return null
        return BigDecimal(ascii).stripTrailingZeros().toPlainString()
    }

    /**
     * Conservative caption parsing. Only clear "Title : 12" and "Title - Chapter 12" shapes
     * (optionally followed by a hashtag/CTA tail) are accepted; everything stays marked unverified.
     */
    fun guess(caption: String?): Pair<String, String>? {
        val text = caption?.trim()?.take(400) ?: return null
        val number = "([0-9\u0660-\u0669\u06F0-\u06F9]+(?:[.\u066B][0-9\u0660-\u0669\u06F0-\u06F9]+)?)"
        // Allow a trailing hashtag / "Join" / "تابعونا" tail after the number.
        // A tail is only allowed when it is clearly a hashtag or a call to action. Free prose
        // after the number must NOT match, or "we will post chapter 3 tomorrow" becomes a chapter.
        val tail = "(?:[.!؟،]\\s*)?(?:\\s*\\n?\\s*(?:#[^\\n]{0,40}|" +
            "(?:like|share|follow|join|subscribe|\u062A\u0627\u0628\u0639\u0648\u0646\u0627|\u0627\u0646\u0636\u0645\u0648\u0627|\u0634\u0627\u0631\u0643\u0648\u0627)[^\\n]{0,50}))?"
        val options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        val separator = Regex("^\\s*(.{1,120}?)\\s*[:\uFF1A]\\s*$number\\s*$tail\\s*$", options)
        val labelled = Regex(
            "^\\s*(.{1,120}?)\\s*(?:[-\u2013\u2014:\uFF1A]\\s*)?(?:chapter|ch\\.?|\u0627\u0644\u0641\u0635\u0644|\u0641\u0635\u0644)\\s*[:\uFF1A#-]?\\s*$number\\s*$tail\\s*$",
            options)
        val firstLine = text.substringBefore('\n')
        val firstTwoLines = text.lines().take(2).joinToString("\n")
        val match = separator.matchEntire(text) ?: labelled.matchEntire(text)
            ?: separator.matchEntire(firstLine) ?: labelled.matchEntire(firstLine)
            ?: separator.matchEntire(firstTwoLines) ?: labelled.matchEntire(firstTwoLines)
        if (match != null) {
            val title = display(match.groupValues[1]) ?: return null
            // Do not split the Arabic definite article off "الفصل" and call it a series title.
            if (title == "ال" || title.equals("the", ignoreCase = true)) return null
            return title to (chapter(match.groupValues[2]) ?: return null)
        }
        // Some publishers put the chapter label and number before the title.
        val numberFirst = Regex(
            "^\\s*(?:chapter|ch\\.?|\u0627\u0644\u0641\u0635\u0644|\u0641\u0635\u0644)\\s*[:\uFF1A#-]?\\s*$number\\s*[-\u2013\u2014:\uFF1A]\\s*(.{1,120}?)\\s*$tail\\s*$",
            options)
        val reverse = numberFirst.matchEntire(text)
            ?: numberFirst.matchEntire(firstLine)
            ?: numberFirst.matchEntire(firstTwoLines)
            ?: return null
        val title = display(reverse.groupValues[2]) ?: return null
        return title to (chapter(reverse.groupValues[1]) ?: return null)
    }

    /**
     * Adds a narrow fallback for posts such as "12" or "\u0627\u0644\u0641\u0635\u0644 \u0661\u0662" on a page whose public
     * title supplies the series name. Explicit title+caption matches always win in [guess].
     */
    fun guessWithContext(caption: String?, contextTitle: String?): Pair<String, String>? {
        guess(caption)?.let { return it }
        val title = display(contextTitle ?: return null) ?: return null
        if (title.lowercase(Locale.ROOT) in GENERIC_CONTEXT_TITLES) return null
        // A post titled "Chapter 12" is not a series name.
        if (Regex("(?:chapter|ch\\.?|\u0627\u0644\u0641\u0635\u0644|\u0641\u0635\u0644).*\\d", RegexOption.IGNORE_CASE).containsMatchIn(title)) return null
        val text = caption?.trim()?.take(400) ?: return null
        val number = "([0-9\u0660-\u0669\u06F0-\u06F9]+(?:[.\u066B][0-9\u0660-\u0669\u06F0-\u06F9]+)?)"
        val tail = "(?:[.!؟،]\\s*)?(?:\\s*\\n?\\s*(?:#[^\\n]{0,40}|" +
            "(?:like|share|follow|join|subscribe|\u062A\u0627\u0628\u0639\u0648\u0646\u0627|\u0627\u0646\u0636\u0645\u0648\u0627|\u0634\u0627\u0631\u0643\u0648\u0627)[^\\n]{0,50}))?"
        val onlyNumber = Regex(
            "^\\s*(?:(?:chapter|ch\\.?|\u0627\u0644\u0641\u0635\u0644|\u0641\u0635\u0644)\\s*[:\uFF1A#-]?\\s*)?$number\\s*$tail\\s*$",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val match = onlyNumber.matchEntire(text)
            ?: onlyNumber.matchEntire(text.substringBefore('\n'))
            ?: return null
        return title to (chapter(match.groupValues[1]) ?: return null)
    }

    /**
     * Identity of the *page* a post came from, not the post itself. Two posts of the same chapter
     * published by the same page must collapse to one row even if the links differ (`?ref=`,
     * different ids for a re-upload, a group vs its slug path).
     */
    fun sourceKey(url: String): String? {
        val uri = try { java.net.URI(url) } catch (_: Exception) { return null }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.path ?: return null
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        // Normalise the shapes that matter: /groups/<id>/posts/.., /<page>/posts/.., /profile.php
        val owner = when {
            segments[0] == "groups" && segments.size >= 2 -> "groups/${segments[1]}"
            segments[0] == "profile.php" -> "profile.php"
            segments[0] == "share" -> "share"
            else -> segments[0]
        }
        return "$host/$owner".lowercase(Locale.ROOT)
    }

    /**
     * Strips the parts of a post URL that change without the post changing, so the same chapter
     * reposted or re-linked is recognised. Query strings are dropped entirely: Facebook's
     * tracking params (`?ref=`, `?__tn__`, `?sfnsn`) are noise.
     */
    fun postKey(url: String): String? {
        val uri = try { java.net.URI(url) } catch (_: Exception) { return null }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = (uri.path ?: return null).trimEnd('/')
        return "$host$path".lowercase(Locale.ROOT)
    }

    /** Cover image host allowlist is the same one used for post media. */
    fun isCover(value: String?): Boolean = value != null && value.length <= 8192 && PostInspector.allowedUrl(value, image = true)
}
