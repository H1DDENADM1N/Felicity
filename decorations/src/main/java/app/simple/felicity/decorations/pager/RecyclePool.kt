package app.simple.felicity.decorations.pager

/**
 * Removes and returns the last element that [isFree] accepts, or null when every element
 * is still considered in use.
 *
 * <p>This is the recycle-pool pickup used by [FelicityPager]: pooled pages are kept in an
 * [ArrayDeque] and handed back out on the next bind. A page is only reusable once it has
 * been detached from the pager, otherwise rebinding it would either crash inside an
 * animation transition or leave two parents fighting over the same view — the
 * `IllegalStateException` reported upstream in #206 came from exactly that race.</p>
 *
 * <p>Extracted so the selection rule can be verified without inflating a pager.</p>
 *
 * @author Hamza417
 */
internal fun <T> MutableList<T>.takeLastUsable(isFree: (T) -> Boolean): T? {
    val index = indexOfLast(isFree)
    return if (index >= 0) removeAt(index) else null
}
