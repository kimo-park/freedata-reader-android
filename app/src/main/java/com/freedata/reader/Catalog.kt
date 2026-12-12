package com.freedata.reader

import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

/** A chapter key is scoped to one explicitly named series. No fuzzy title merging. */
object CatalogKeys {
    fun title(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
        .replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    fun chapter(value: String): String? {
        val ascii = value.trim().map { c ->
            val n = Character.digit(c, 10)
            if (n in 0..9) ('0'.code + n).toChar() else if (c == '٫') '.' else c
        }.joinToString("")
        if (!Regex("[0-9]{1,6}(?:\\.[0-9]{1,4})?").matches(ascii)) return null
        return BigDecimal(ascii).stripTrailingZeros().toPlainString()
    }
    /** Conservative title : number only; ambiguous captions need human review. */
    fun guess(caption: String?): Pair<String, String>? {
        val match = Regex("^\\s*(.{1,120}?)\\s*[:：]\\s*([0-9٠-٩۰-۹]+(?:[.٫][0-9٠-٩۰-۹]+)?)\\s*$")
            .matchEntire(caption ?: return null) ?: return null
        val title = match.groupValues[1].trim()
        return title to (chapter(match.groupValues[2]) ?: return null)
    }
}

data class CatalogVersion(val id: Long, val series: String, val seriesKey: String, val chapter: String,
                          val source: String, val post: String, val pageCount: Int, val guessed: Boolean, val partial: Boolean)
