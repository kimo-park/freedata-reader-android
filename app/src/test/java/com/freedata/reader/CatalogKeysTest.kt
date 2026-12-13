package com.freedata.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogKeysTest {

    @Test fun titleNormalizationKeepsDistinctSeriesApart() {
        assertEquals(CatalogKeys.title("  Solo   LEVELING "), CatalogKeys.title("solo leveling"))
        assertNotEquals(CatalogKeys.title("Solo Leveling"), CatalogKeys.title("Solo Leveling Ragnarok"))
    }

    /**
     * The regression this file exists for: the same Arabic series typed by two publishers must
     * land on one library row, or chapters never merge and the catalog silently forks.
     */
    @Test fun arabicVariantsFoldToTheSameSeriesKey() {
        assertEquals(CatalogKeys.title("الفتى المشاغب"), CatalogKeys.title("الفتي المشاغب")) // alef maqsura
        assertEquals(CatalogKeys.title("أحمد"), CatalogKeys.title("احمد"))                     // alef hamza
        assertEquals(CatalogKeys.title("مجلـة"), CatalogKeys.title("مجلة"))                    // tatweel
        assertEquals(CatalogKeys.title("قصةٌ"), CatalogKeys.title("قصه"))                      // haraka + ta marbuta
        assertEquals(CatalogKeys.title("الفصل\u200F ١٢"), "الفصل 12")                          // bidi mark + digits
    }

    @Test fun foldingIsNotSoAggressiveThatDifferentSeriesCollide() {
        assertNotEquals(CatalogKeys.title("قتال"), CatalogKeys.title("قتادة"))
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
        assertNull(CatalogKeys.guess(null))
    }

    /** Real captions carry a hashtag or a call to action after the number. */
    @Test fun trailingHashtagOrCtaDoesNotHideTheChapter() {
        assertEquals("Solo Leveling" to "60", CatalogKeys.guess("Solo Leveling - Chapter 60\n#manhwa"))
        assertEquals("Solo Leveling" to "60", CatalogKeys.guess("Solo Leveling : 60\n\nLike & share the page"))
        assertEquals("عمل عربي" to "12", CatalogKeys.guess("عمل عربي : ١٢ #مانهوا"))
    }

    @Test fun proseIsNeverTreatedAsAChapterHeading() {
        assertNull(CatalogKeys.guess("Series chapter 2 is here"))
        assertNull(CatalogKeys.guess("We will post chapter 3 tomorrow, stay tuned everyone"))
        assertNull(CatalogKeys.guess("::"))
    }

    @Test fun displayFormIsBoundedAndRejectsBlank() {
        assertEquals("Solo Leveling", CatalogKeys.display("  Solo   Leveling "))
        assertNull(CatalogKeys.display("   "))
        assertNull(CatalogKeys.display("x".repeat(121)))
    }

    @Test fun coversMustComeFromTheImageCdn() {
        assertEquals(true, CatalogKeys.isCover("https://scontent.xx.fbcdn.net/a.jpg"))
        assertEquals(false, CatalogKeys.isCover("https://evil.example/a.jpg"))
        assertEquals(false, CatalogKeys.isCover(null))
    }

    @Test fun multilineAndNumberFirstArabicCaptionsAreUnderstood() {
        assertEquals("عمل عربي" to "12", CatalogKeys.guess("عمل عربي\nالفصل ١٢"))
        assertEquals("عمل عربي" to "12", CatalogKeys.guess("الفصل ١٢ - عمل عربي"))
    }

    @Test fun screenshotCaptionShapesAreRecognised() {
        assertEquals("Sss-class suicide hunter" to "1",
            CatalogKeys.guess("Sss-class suicide hunter ch 1\nالفصل أطول من المانهوا"))
        assertEquals("حارس العوالم اللامحدوده" to "89",
            CatalogKeys.guess("حارس العوالم اللامحدودة الفصل 89."))
        assertEquals("عوده غريزه كلب الصيد" to "41",
            CatalogKeys.guess("عودة غريزة كلب الصيد الفصل 41."))
        assertEquals("Disaster class necromancer" to "175",
            CatalogKeys.guess("Disaster class necromancer\nالفصل 175\nأخر فصل نزل"))
        assertEquals("Pick me up infinite gacha" to "151",
            CatalogKeys.guess("Pick me up infinite gacha\nالفصل 151\nأخر فصل تم تنزيله"))
    }

    @Test fun numberOnlyCaptionsUseAPublicPageTitleAsContext() {
        assertEquals("عمل عربي" to "12", CatalogKeys.guessWithContext("١٢", "عمل عربي"))
        assertEquals("عمل عربي" to "12", CatalogKeys.guessWithContext("الفصل ١٢", "عمل عربي"))
        assertEquals("Solo Leveling" to "60", CatalogKeys.guessWithContext("60 #manhwa", "Solo Leveling"))
    }

    @Test fun numberOnlyCaptionsDoNotInventSeriesFromGenericOrMissingTitles() {
        assertNull(CatalogKeys.guess("الفصل ١٢"))
        assertNull(CatalogKeys.guessWithContext("12", null))
        assertNull(CatalogKeys.guessWithContext("12", "Facebook"))
        assertNull(CatalogKeys.guessWithContext("12", "Chapter 12"))
        assertNull(CatalogKeys.guessWithContext("we will post 12 tomorrow", "عمل عربي"))
    }
}
