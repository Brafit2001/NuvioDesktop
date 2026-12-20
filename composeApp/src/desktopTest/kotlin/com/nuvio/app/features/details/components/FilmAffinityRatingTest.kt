package com.nuvio.app.features.details.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.Test

class FilmAffinityRatingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun identifiesTheSourceAndScoreTogether() {
        compose.setContent {
            NuvioTheme {
                FilmAffinityRating("7,9", MaterialTheme.typography.titleMedium)
            }
        }
        compose.onNode(hasContentDescription("FilmAffinity") and hasText("7,9")).assertIsDisplayed()
        compose.onNodeWithText("FA", substring = true).assertDoesNotExist()
    }
}
