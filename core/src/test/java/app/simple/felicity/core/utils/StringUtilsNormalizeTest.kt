package app.simple.felicity.core.utils

import app.simple.felicity.core.utils.StringUtils.normalizeForSearch
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the folding the search columns are built on.
 *
 * The media loaders write [normalizeForSearch] output into the five `*_normalized` columns and
 * every search query is folded the same way before it reaches SQL, so a drift on either side
 * makes a song silently unfindable. The cases below are the characters the implementation
 * handles specially: everything NFD can decompose, plus the five letters it cannot.
 */
class StringUtilsNormalizeTest {

    @Test
    fun `decomposable diacritics are stripped`() {
        assertEquals("bjork", "Björk".normalizeForSearch())
        assertEquals("motorhead", "Motörhead".normalizeForSearch())
        assertEquals("sigur ros", "Sigur Rós".normalizeForSearch())
        assertEquals("joga", "Jóga".normalizeForSearch())
    }

    @Test
    fun `letters with no decomposition are mapped by hand`() {
        // Ø, Æ, ß, Ł and Đ have no canonical decomposition, so NFD alone leaves them behind.
        assertEquals("bjorn", "Bjørn".normalizeForSearch())
        assertEquals("aether", "Æther".normalizeForSearch())
        assertEquals("strasse", "Straße".normalizeForSearch())
        assertEquals("lodz", "Łódź".normalizeForSearch())
        assertEquals("dorde", "Đorđe".normalizeForSearch())
    }

    @Test
    fun `case is folded`() {
        // The separator is content, not decoration: folding only touches letters.
        assertEquals("ac/dc", "AC/DC".normalizeForSearch())
        assertEquals("nightwish", "NIGHTWISH".normalizeForSearch())
        assertEquals("sigur ros", "SIGUR RÓS".normalizeForSearch())
    }

    @Test
    fun `already folded text is left alone`() {
        assertEquals("plain title", "plain title".normalizeForSearch())
        assertEquals("", "".normalizeForSearch())
    }

    @Test
    fun `folding is idempotent`() {
        // The migration backfills with LOWER() and the next scan writes the real folding, so a
        // value can pass through this function more than once.
        listOf("Björk", "Motörhead", "Æther", "Straße", "Łódź", "Đorđe")
                .forEach { original ->
                    val once = original.normalizeForSearch()
                    assertEquals("second pass changed '$original'", once, once.normalizeForSearch())
                }
    }

    @Test
    fun `scripts without combining marks are untouched`() {
        // Search has to keep working for the non-Latin libraries too; NFD must not touch them.
        assertEquals("晴天", "晴天".normalizeForSearch())
        assertEquals("夜に駆ける", "夜に駆ける".normalizeForSearch())
        assertEquals("песня", "Песня".normalizeForSearch())
    }
}
