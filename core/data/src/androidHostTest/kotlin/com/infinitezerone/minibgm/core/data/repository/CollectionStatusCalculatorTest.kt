package com.infinitezerone.minibgm.core.data.repository

import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.UserCollection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CollectionStatusCalculatorTest {
    @Test
    fun isFinished_collectOrCompletedProgress_returnsTrue() {
        assertTrue(
            CollectionStatusCalculator.isFinished(
                collectionTypeValue = CollectionType.COLLECT.value,
                epStatus = 0,
                totalEpisodes = 12,
                airDateStr = "",
            ),
        )
        assertTrue(
            CollectionStatusCalculator.isFinished(
                collectionTypeValue = CollectionType.DOING.value,
                epStatus = 12,
                totalEpisodes = 12,
                airDateStr = "",
            ),
        )
    }

    @Test
    fun isFinished_airDateAlreadyPastFinale_returnsTrue() {
        assertTrue(
            CollectionStatusCalculator.isFinished(
                collectionTypeValue = CollectionType.DOING.value,
                epStatus = 1,
                totalEpisodes = 2,
                airDateStr = "2000-01-01",
            ),
        )
    }

    @Test
    fun isFinished_stillAiringAndUnwatched_returnsFalse() {
        assertFalse(
            CollectionStatusCalculator.isFinished(
                collectionTypeValue = CollectionType.DOING.value,
                epStatus = 1,
                totalEpisodes = 24,
                airDateStr = "2099-01-01",
            ),
        )
        assertFalse(
            CollectionStatusCalculator.isFinished(
                collectionTypeValue = CollectionType.WISH.value,
                epStatus = 0,
                totalEpisodes = 0,
                airDateStr = "",
            ),
        )
    }

    @Test
    fun currentAiredEpisode_blankDateUsesTotalOrZero() {
        assertEquals(12, CollectionStatusCalculator.currentAiredEpisode(totalEpisodes = 12, airDateStr = ""))
        assertEquals(0, CollectionStatusCalculator.currentAiredEpisode(totalEpisodes = 0, airDateStr = " "))
    }

    @Test
    fun currentAiredEpisode_capsAtTotalAndKeepsUncappedWhenUnknown() {
        val capped = CollectionStatusCalculator.currentAiredEpisode(totalEpisodes = 2, airDateStr = "2000-01-01")
        assertEquals(2, capped)
        val uncapped = CollectionStatusCalculator.currentAiredEpisode(totalEpisodes = 0, airDateStr = "2000-01-01")
        assertTrue(uncapped >= 1)
        val future = CollectionStatusCalculator.currentAiredEpisode(totalEpisodes = 24, airDateStr = "2099-01-01")
        assertEquals(1, future)
    }

    @Test
    fun collectionOverloads_readSubjectTotalsAndAirDate() {
        val finished =
            UserCollection(
                subjectId = 1L,
                type = CollectionType.DOING.value,
                epStatus = 1,
                subject =
                    Subject(
                        id = 1L,
                        name = "Frieren",
                        totalEpisodes = 2,
                        date = "2000-01-01",
                    ),
            )
        assertTrue(CollectionStatusCalculator.isFinished(finished))
        assertEquals(2, CollectionStatusCalculator.currentAiredEpisode(finished))

        val fallbackEps =
            UserCollection(
                subjectId = 2L,
                type = CollectionType.WISH.value,
                subject =
                    Subject(
                        id = 2L,
                        name = "Unknown",
                        eps = 8,
                        airDate = "",
                    ),
            )
        assertEquals(8, CollectionStatusCalculator.currentAiredEpisode(fallbackEps))
        assertFalse(CollectionStatusCalculator.isFinished(fallbackEps))

        val missingSubject = UserCollection(subjectId = 3L, type = CollectionType.WISH.value)
        assertEquals(0, CollectionStatusCalculator.currentAiredEpisode(missingSubject))
        assertFalse(CollectionStatusCalculator.isFinished(missingSubject))
    }
}
