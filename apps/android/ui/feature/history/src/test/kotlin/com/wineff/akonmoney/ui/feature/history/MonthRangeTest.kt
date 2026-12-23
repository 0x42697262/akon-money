package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.ui.core.TestTags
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
import kotlin.test.assertNull

private val TODAY = LocalDate.of(2026, 11, 14)
private val NOVEMBER = YearMonth.of(2026, 11)
private val PESO = CurrencyFormat("₱", 2)
private const val DAILY_MINOR = 120_000L
private const val DRAG_STEPS = 10
private const val FRAMES = 20
private const val SMALL_STEP_PX = 2f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class MonthRangeTest {
    @get:Rule
    val compose = createComposeRule()

    private var range by mutableStateOf<DayRange?>(null)
    private val picked = mutableListOf<DayRange?>()
    private var cardCompositions = 0

    private fun card(): MonthCard {
        val summaries = (1..TODAY.dayOfMonth).map { DaySummary(NOVEMBER.atDay(it), DAILY_MINOR, 1, 0) }
        val curve = sampleCurve(NOVEMBER, List(TODAY.dayOfMonth) { DAILY_MINOR }, TODAY)
        return monthCards(summaries, TODAY, PESO, curves = listOf(curve)).first()
    }

    private fun show(initial: DayRange? = null) {
        range = initial
        val base = card()
        compose.setContent {
            AkonTheme {
                CompositionLocalProvider(LocalMonthCardProbe provides { cardCompositions++ }) {
                    val current = range
                    val shown =
                        base.copy(
                            range = current,
                            selectedDays = current?.let { SelectedDays(it, listOf(it.end), "₱7,200", emptyList()) },
                        )
                    MonthsPage(
                        HistoryState(today = TODAY, load = LoadState.Content, months = listOf(shown)),
                        HistoryActions(
                            onSelectRange = { _, chosen ->
                                picked += chosen
                                range = chosen
                            },
                        ),
                        PaddingValues(),
                    )
                }
            }
        }
    }

    private val chartTag = TestTags.HISTORY_MONTH_CHART_PREFIX + NOVEMBER

    private fun dayX(width: Float, day: Int): Float = width / NOVEMBER.lengthOfMonth() * (day - 1 + HALF)

    private fun edgeX(width: Float, dayBoundary: Int): Float = width / NOVEMBER.lengthOfMonth() * dayBoundary

    private fun dragOnChart(from: (Float) -> Float, to: (Float) -> Float) {
        compose.onNodeWithTag(chartTag).performTouchInput {
            val y = centerY
            val start = from(width.toFloat())
            val end = to(width.toFloat())
            down(Offset(start, y))
            repeat(DRAG_STEPS) { step ->
                moveTo(Offset(start + (end - start) * (step + 1) / DRAG_STEPS, y))
            }
            up()
        }
        compose.waitForIdle()
    }

    private fun tapOnChart(at: (Float) -> Float) {
        compose.onNodeWithTag(chartTag).performTouchInput { click(Offset(at(width.toFloat()), centerY)) }
        compose.waitForIdle()
    }

    private fun day(dayOfMonth: Int): LocalDate = NOVEMBER.atDay(dayOfMonth)

    @Test
    fun `dragging across the chart selects a contiguous range`() {
        show()
        dragOnChart({ dayX(it, 4) }, { dayX(it, 9) })
        assertEquals(DayRange(day(4), day(9)), picked.last())
    }

    @Test
    fun `dragging backwards selects the same range and future days are never included`() {
        show()
        dragOnChart({ dayX(it, 9) }, { dayX(it, 4) })
        assertEquals(DayRange(day(4), day(9)), picked.last())

        dragOnChart({ dayX(it, 13) }, { dayX(it, 25) })
        assertEquals(DayRange(day(13), TODAY), picked.last())
    }

    @Test
    fun `a tap selects one day`() {
        show()
        tapOnChart { dayX(it, 12) }
        assertEquals(DayRange(day(12), day(12)), picked.single())
    }

    @Test
    fun `dragging a knob moves only that end of the range`() {
        show(DayRange(day(4), day(9)))
        dragOnChart({ edgeX(it, 9) }, { dayX(it, 12) })
        assertEquals(DayRange(day(4), day(12)), picked.last())

        dragOnChart({ edgeX(it, 3) }, { dayX(it, 1) })
        assertEquals(listOf<DayRange?>(DayRange(day(4), day(12)), DayRange(day(1), day(12))), picked)
    }

    @Test
    fun `a tap outside the band clears the range`() {
        show(DayRange(day(4), day(9)))
        tapOnChart { dayX(it, 13) }
        assertEquals(listOf<DayRange?>(null), picked)
    }

    @Test
    fun `the header shows the range with its day count and total, and the x clears it`() {
        show(DayRange(day(4), day(9)))
        compose.onNodeWithText("Nov 4 – 9 · 6 days").assertExists()
        compose.onNodeWithText("₱7,200").assertExists()

        compose.onNodeWithTag(TestTags.HISTORY_RANGE_CLEAR_PREFIX + NOVEMBER).performClick()
        compose.waitForIdle()
        assertNull(picked.single())
        assertNull(range)
    }

    @Test
    fun `one selected day reads as its date`() {
        show(DayRange(day(12), day(12)))
        compose.onNodeWithText("Nov 12").assertExists()
    }

    @Test
    fun `the card does not recompose while a range is dragged`() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(chartTag).performTouchInput {
            down(Offset(dayX(width.toFloat(), 4), centerY))
            moveBy(Offset(width / NOVEMBER.lengthOfMonth() * 2f, 0f))
        }
        compose.mainClock.advanceTimeByFrame()
        val started = cardCompositions

        repeat(FRAMES) {
            compose.onNodeWithTag(chartTag).performTouchInput { moveBy(Offset(SMALL_STEP_PX * 4, 0f)) }
            compose.mainClock.advanceTimeByFrame()
        }

        assertEquals(started, cardCompositions)
        assertEquals(emptyList(), picked)
        compose.onNodeWithTag(chartTag).performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(1, picked.size)
    }

    private companion object {
        const val HALF = 0.5f
    }
}
