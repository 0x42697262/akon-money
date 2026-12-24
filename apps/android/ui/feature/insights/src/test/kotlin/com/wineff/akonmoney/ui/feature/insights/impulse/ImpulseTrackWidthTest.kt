package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.report.ImpulseWeekdayTotal
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-xhdpi")
class ImpulseTrackWidthTest {
    @get:Rule
    val compose = createComposeRule()

    private val uneven =
        SAMPLE_IMPULSE.copy(
            weekdays =
            listOf(
                ImpulseWeekdayTotal(DayOfWeek.MONDAY, 120, 1_221_600L),
                ImpulseWeekdayTotal(DayOfWeek.TUESDAY, 9, 85_000L),
                ImpulseWeekdayTotal(DayOfWeek.WEDNESDAY, 124, 1_262_320L),
                ImpulseWeekdayTotal(DayOfWeek.THURSDAY, 1, 500L),
                ImpulseWeekdayTotal(DayOfWeek.FRIDAY, 37, 351_981L),
                ImpulseWeekdayTotal(DayOfWeek.SATURDAY, 0, 0L),
                ImpulseWeekdayTotal(DayOfWeek.SUNDAY, 88, 906_020L),
            ),
        )

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun shown(): Map<DayOfWeek, Pair<Rect, Rect>> {
        compose.setContent { AkonTheme { ImpulseContent(impulseState(uneven), ImpulseActions()) } }
        val tags = SAMPLE_IMPULSE.topTags.map { bounds(TestTags.IMPULSE_TOP_TRACK_PREFIX + it.tagId).width }
        assertEquals(1, tags.distinct().size, tags.toString())
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_WEEKDAYS))
        val rows =
            DayOfWeek.entries.associateWith { day ->
                bounds(TestTags.IMPULSE_WEEKDAY_TRACK_PREFIX + day.name) to
                    bounds(TestTags.IMPULSE_WEEKDAY_VALUE_PREFIX + day.name)
            }
        val widths = rows.values.map { it.first.width }
        assertEquals(1, widths.distinct().size, widths.toString())
        assertEquals(1, rows.values.map { it.first.right }.distinct().size)
        return rows
    }

    @Test
    fun `values of different widths keep one track width with the value beside the bar`() {
        val rows = shown()
        assertTrue(rows.values.all { (track, value) -> value.top < track.bottom && value.left >= track.right }, "$rows")
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE)
    fun `at 200 percent text the value moves under its bar and the tracks still share one width`() {
        val rows = shown()
        assertTrue(rows.values.all { (track, value) -> value.top >= track.bottom }, "$rows")
    }
}
