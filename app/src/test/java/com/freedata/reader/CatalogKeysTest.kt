package com.freedata.reader
import org.junit.Assert.*
import org.junit.Test
class CatalogKeysTest {
    @Test fun titleNormalizationIsConservative() {
        assertEquals(CatalogKeys.title("  Solo   LEVELING "), CatalogKeys.title("solo leveling"))
        assertNotEquals(CatalogKeys.title("Solo Leveling"), CatalogKeys.title("Solo Leveling Ragnarok"))
    }
    @Test fun chapterNumbersAreCanonicalAndSupportArabicDigits() {
        assertEquals("2", CatalogKeys.chapter("٠٠٢.٠٠"))
        assertEquals("12.5", CatalogKeys.chapter("۱۲٫۵۰"))
        assertEquals("0", CatalogKeys.chapter("0.000"))
        assertNull(CatalogKeys.chapter("2-3")); assertNull(CatalogKeys.chapter("-1"))
        assertNull(CatalogKeys.chapter("1.12345")); assertNull(CatalogKeys.chapter("NaN"))
    }
    @Test fun onlyClearCaptionShapesAreGuessed() {
        assertEquals("Divine Card Creator" to "2", CatalogKeys.guess("Divine Card Creator : 2"))
        assertEquals("عمل" to "12.5", CatalogKeys.guess("عمل：١٢٫٥"))
        assertEquals("Solo Leveling" to "60", CatalogKeys.guess("Solo Leveling - Chapter 60"))
        assertEquals("عمل عربي" to "12.5", CatalogKeys.guess("عمل عربي الفصل ١٢٫٥"))
        assertNull(CatalogKeys.guess("Series chapter 2 is here")); assertNull(CatalogKeys.guess(null))
    }
}
