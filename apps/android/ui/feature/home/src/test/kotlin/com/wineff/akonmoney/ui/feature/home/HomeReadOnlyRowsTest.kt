package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val TODAY_ROW = 1L
private const val BIGGEST_ROW = 4L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h1200dp")
class HomeReadOnlyRowsTest {
    @get:Rule
    val compose = createComposeRule()

    private val noClick = SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick)
    private val noLongClick = SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick)

    private fun show(page: HomePage) {
        compose.setContent {
            AkonTheme {
                HomeContent(
                    state = sampleState(),
                    pagerState = rememberPagerState(initialPage = page.ordinal) { HomePage.entries.size },
                    actions = HomeActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
    }

    private fun assertReadOnly(id: Long) {
        val row = compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + id, useUnmergedTree = true)
        row.assertIsDisplayed().assert(noClick).assert(noLongClick)
    }

    @Test
    fun paceTodayRowsAreReadOnly() {
        show(HomePage.Pace)
        assertReadOnly(TODAY_ROW)
    }

    @Test
    fun calendarDayRowsAreReadOnly() {
        show(HomePage.Calendar)
        assertReadOnly(TODAY_ROW)
    }

    @Test
    fun theBiggestExpenseIsReadOnly() {
        show(HomePage.Breakdown)
        assertReadOnly(BIGGEST_ROW)
    }
}
