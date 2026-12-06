package app.simple.felicity.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the state the search filter button reads to decide whether it should look "active".
 * A full category set means the panel returns everything it finds, so the button must stay in
 * its resting look; any switched-off category is a filter narrowing the results.
 */
class SearchCategoryFilterTest {

    @Test
    fun defaultFilterNarrowsNothing() {
        assertFalse(SearchCategoryFilter().isNarrowed)
    }

    @Test
    fun switchingOffOneCategoryNarrowsResults() {
        assertTrue(SearchCategoryFilter(albumsEnabled = false).isNarrowed)
    }

    @Test
    fun everyCategoryCanNarrowResults() {
        assertTrue(SearchCategoryFilter(songsEnabled = false).isNarrowed)
        assertTrue(SearchCategoryFilter(albumsEnabled = false).isNarrowed)
        assertTrue(SearchCategoryFilter(artistsEnabled = false).isNarrowed)
        assertTrue(SearchCategoryFilter(genresEnabled = false).isNarrowed)
        assertTrue(SearchCategoryFilter(composersEnabled = false).isNarrowed)
        assertTrue(SearchCategoryFilter(yearsEnabled = false).isNarrowed)
    }

    @Test
    fun allCategoriesOffStillNarrowsResults() {
        val filter = SearchCategoryFilter(
                songsEnabled = false,
                albumsEnabled = false,
                artistsEnabled = false,
                genresEnabled = false,
                composersEnabled = false,
                yearsEnabled = false
        )

        assertTrue(filter.isNarrowed)
    }
}
