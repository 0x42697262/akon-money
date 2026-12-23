package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.YearMonth

private const val TALL = "w360dp-h1700dp-night-xhdpi"
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h2600dp-night-xhdpi"
private val PESO = CurrencyFormat("₱", 2)
private val THIS_MONTH = YearMonth.parse("2026-11")

private fun loaded(data: ProjectionData, tab: ProjectionTab = ProjectionTab.Projection) = ProjectionState(
    load = LoadState.Content,
    tab = tab,
    method = data.method,
    projection = projectionUi(data, PESO, THIS_MONTH),
    yearEnd = data.yearEnd?.let { yearEndUi(it, PESO) },
)

private val RECORDED =
    (1L..6L).map { back ->
        val month = THIS_MONTH.minusMonths(back)
        val actual = ACTUAL.first { it.month == month }.totalMinor
        StoredProjection(
            month.toString(),
            ProjectionMethod.Weighted,
            actual * (100 + (back % 3 - 1) * 8) / 100,
            0L,
            0L,
            "x",
        )
    }.reversed()

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class ProjectionScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t094-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun projection() = capture("projection") { ProjectionContent(loaded(projectionData()), ProjectionActions()) }

    @Test
    @Config(qualifiers = TALL)
    fun accuracy() = capture("accuracy") {
        val state = loaded(projectionData(recorded = RECORDED))
        ProjectionContent(
            state.copy(projection = state.projection?.copy(categories = emptyList())),
            ProjectionActions(),
        )
    }

    @Test
    @Config(qualifiers = TALL)
    fun yearEnd() = capture("year-end") {
        ProjectionContent(loaded(projectionData(), ProjectionTab.YearEnd), ProjectionActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun projectionLargeText() = capture("projection-font-200") {
        ProjectionContent(loaded(projectionData(recorded = RECORDED)), ProjectionActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun yearEndLargeText() = capture("year-end-font-200") {
        ProjectionContent(loaded(projectionData(), ProjectionTab.YearEnd), ProjectionActions())
    }

    @Test
    fun empty() = capture("empty") {
        ProjectionContent(ProjectionState(load = LoadState.Content, empty = true), ProjectionActions())
    }
}
