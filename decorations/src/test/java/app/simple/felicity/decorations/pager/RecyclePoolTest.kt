package app.simple.felicity.decorations.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the recycle-pool pickup rule behind the pager crash fixed upstream in #206: a page
 * that is still attached to the pager must never be handed back out for rebinding, and the
 * pool has to survive the skipped entries.
 */
class RecyclePoolTest {

    private class Page(val name: String, val parent: String?)

    private val isFree: (Page) -> Boolean = { it.parent == null }

    @Test
    fun `empty pool yields nothing`() {
        val pool = mutableListOf<Page>()

        assertNull(pool.takeLastUsable(isFree))
        assertTrue(pool.isEmpty())
    }

    @Test
    fun `pool with only attached pages yields nothing and stays intact`() {
        val pool = mutableListOf(Page("a", "pager"), Page("b", "pager"))

        assertNull(pool.takeLastUsable(isFree))
        assertEquals(listOf("a", "b"), pool.map { it.name })
    }

    @Test
    fun `the last detached page is handed out and removed`() {
        val free = Page("free", null)
        val pool = mutableListOf(Page("attached", "pager"), free)

        val picked = pool.takeLastUsable(isFree)

        assertEquals(free, picked)
        assertEquals(listOf("attached"), pool.map { it.name })
    }

    @Test
    fun `an attached page sitting behind a detached one is skipped`() {
        val free = Page("free", null)
        val pool = mutableListOf(free, Page("attached", "pager"))

        assertEquals(free, pool.takeLastUsable(isFree))
        assertEquals(listOf("attached"), pool.map { it.name })
    }

    @Test
    fun `repeated pickups drain only the detached pages`() {
        val pool = mutableListOf(
                Page("free-1", null),
                Page("attached-1", "pager"),
                Page("free-2", null),
                Page("attached-2", "pager")
        )

        assertEquals("free-2", pool.takeLastUsable(isFree)?.name)
        assertEquals("free-1", pool.takeLastUsable(isFree)?.name)
        assertNull(pool.takeLastUsable(isFree))
        assertEquals(listOf("attached-1", "attached-2"), pool.map { it.name })
    }

    @Test
    fun `a page that detached since the last attempt becomes usable`() {
        val page = Page("late", "pager")
        val pool = mutableListOf(page)
        assertNull(pool.takeLastUsable(isFree))

        val detached = Page("late", null)
        pool.add(detached)

        assertEquals(detached, pool.takeLastUsable(isFree))
        assertFalse(pool.contains(detached))
    }
}
