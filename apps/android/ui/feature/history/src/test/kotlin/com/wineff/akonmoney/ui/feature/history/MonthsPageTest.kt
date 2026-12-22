package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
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
private const val ROW_ID = 42L
private const val ROW_MINOR = 18_900L
private const val DAILY_MINOR = 211_714L
private const val TOTAL_MINOR = 2_964_000L
private const val NORMAL_DAILY = 180_000L
private const val ABOVE = 0.18
private const val PROJECTED_MINOR = 5_890_000L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class MonthsPageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a day bar selects in place and only the month header opens the month`() {
        val selected = mutableListOf<Pair<YearMonth, BarSelection>>()
        val opened = mutableListOf<YearMonth>()
        val day = TODAY.minusDays(1)
        val state =
            HistoryState(
                today = TODAY,
                load = LoadState.Content,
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
                    HistoryActions(onSelectDays = { month, chosen -> selected += month to chosen }, onShowMonth = {
                        opened +=
                            it
                    }),
                    PaddingValues(),
                )
            }
        }

        compose.onNodeWithTag(TestTags.HISTORY_DAY_BAR_PREFIX + day).performClick()
        compose.waitForIdle()

        assertEquals(listOf(YearMonth.from(day) to BarSelection(included = setOf(day.toString()))), selected)
        assertEquals(emptyList(), opened)

        compose.onNodeWithTag(TestTags.HISTORY_MONTH_PREFIX + YearMonth.from(TODAY)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(YearMonth.from(TODAY)), opened)
    }

    @Test
    fun `the month chart describes the running total against the normal month`() {
        val curve =
            sampleCurve(YearMonth.from(TODAY), List(TODAY.dayOfMonth) { DAILY_MINOR }, TODAY, NORMAL_DAILY, ABOVE)
                .copy(projectedTotalMinor = PROJECTED_MINOR)
        val cards = monthCards(listOf(DaySummary(TODAY, TOTAL_MINOR, 1, 0)), TODAY, PESO, curves = listOf(curve))
        compose.setContent {
            AkonTheme {
                MonthsPage(
                    HistoryState(today = TODAY, load = LoadState.Content, months = cards),
                    HistoryActions(),
                    PaddingValues(),
                )
            }
        }

        compose
            .onNodeWithTag(TestTags.HISTORY_MONTH_CHART_PREFIX + YearMonth.from(TODAY))
            .assertContentDescriptionEquals("Spent ₱29,640 by Nov 14, 18% above your normal month, projected ₱58,900")
    }

    @Test
    fun `the selected day's rows are read only`() {
        val opened = mutableListOf<Long>()
        val item = HistoryItem(ROW_ID, "Lunch", emptyList(), TODAY, null, "₱189", ROW_MINOR, false)
        val cards = monthCards(listOf(DaySummary(TODAY, ROW_MINOR, 1, 0)), TODAY, PESO)
        val withDay = cards.map { it.copy(selectedDays = SelectedDays(listOf(TODAY), "₱189", listOf(item))) }
        compose.setContent {
            AkonTheme {
                MonthsPage(
                    HistoryState(today = TODAY, load = LoadState.Content, months = withDay),
                    HistoryActions(onOpen = { opened += it }),
                    PaddingValues(),
                )
            }
        }

        compose
            .onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + ROW_ID, useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        assertEquals(emptyList(), opened)
    }
}
