package app.simple.felicity.repository.shuffle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the invariants [Shuffle.smartShuffle] callers rely on. Exact ordering is random by
 * design, so every assertion is order-independent.
 */
class ShuffleTest {

    private fun songs(count: Int, artistCount: Int) =
            (1..count).map { "song-$it" to "artist-${it % artistCount}" }

    @Test
    fun `empty input returns empty list`() {
        val empty = emptyList<Pair<String, String>>()
        assertEquals(empty, Shuffle.smartShuffle(empty, { it.second }))
    }

    @Test
    fun `single item is returned unchanged`() {
        assertEquals(listOf("a" to "artist"), Shuffle.smartShuffle(listOf("a" to "artist"), { it.second }))
    }

    @Test
    fun `keeps every item exactly once`() {
        val input = songs(count = 50, artistCount = 5)
        val shuffled = Shuffle.smartShuffle(input, { it.second })

        assertEquals(input.size, shuffled.size)
        assertEquals(input.toSet(), shuffled.toSet())
    }

    @Test
    fun `does not mutate or alias the input list`() {
        val input = songs(count = 20, artistCount = 4)
        val snapshot = input.toList()

        Shuffle.smartShuffle(input, { it.second })

        assertEquals(snapshot, input)
    }

    @Test
    fun `handles a single artist without losing items`() {
        val input = songs(count = 10, artistCount = 1)
        val shuffled = Shuffle.smartShuffle(input, { it.second })

        assertEquals(input.size, shuffled.size)
        assertEquals(input.toSet(), shuffled.toSet())
    }

    @Test
    fun `current item is anchored first and not duplicated`() {
        val input = songs(count = 10, artistCount = 3)
        val current = input[4]

        val shuffled = Shuffle.smartShuffle(input, { it.second }, current)

        assertEquals(current, shuffled.first())
        assertEquals(input.size, shuffled.size)
        assertEquals(1, shuffled.count { it == current })
    }

    @Test
    fun `only the current item is returned when it is the sole input`() {
        val current = "a" to "artist"

        assertEquals(listOf(current), Shuffle.smartShuffle(listOf(current), { it.second }, current))
    }

    @Test
    fun `round robin keeps an artist from repeating inside one bucket`() {
        // Two artists with two songs each fill two buckets of two; each bucket must
        // hold one song per artist even though order within the bucket is shuffled.
        val input = listOf(
                "a1" to "A", "a2" to "A",
                "b1" to "B", "b2" to "B"
        )
        val firstBucket = Shuffle.smartShuffle(input, { it.second }).take(2)

        assertEquals(2, firstBucket.map { it.second }.toSet().size)
        assertTrue(firstBucket.all { it.second in setOf("A", "B") })
    }
}
