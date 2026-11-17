package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.assertEquals

private val TODAY = LocalDate.of(2026, 11, 14)
private val PESO = CurrencyFormat("₱", 2)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class MonthsPageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a day bar selects in place and only the month header opens the month`() {
        val selected = mutableListOf<LocalDate?>()
        val opened = mutableListOf<YearMonth>()
        val day = TODAY.minusDays(1)
        val state =
            HistoryState(
                today = TODAY,
                loading = false,
                months =
                monthCards(
                    listOf(DaySummary(day, 122_375, 2, 0), DaySummary(TODAY, 52_000, 3, 0)),
                    TODAY,
                    PESO,
                ),
            )
        compose.setContent {
            AkonTheme {
                MonthsPage(
                    state,
                    HistoryActions(onSelectDay = { selected += it }, onShowMonth = { opened += it }),
                    PaddingValues(),
                )
            }
        }

        compose.onNodeWithTag(TestTags.HISTORY_DAY_BAR_PREFIX + day).performClick()
        compose.waitForIdle()

        assertEquals(listOf<LocalDate?>(day), selected)
        assertEquals(emptyList(), opened)

        compose.onNodeWithTag(TestTags.HISTORY_MONTH_PREFIX + YearMonth.from(TODAY)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(YearMonth.from(TODAY)), opened)
    }
}
