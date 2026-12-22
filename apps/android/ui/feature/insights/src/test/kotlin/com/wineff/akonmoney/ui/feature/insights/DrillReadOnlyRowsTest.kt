package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillDay
import com.wineff.akonmoney.ui.feature.insights.drill.DrillRow
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

private const val ROW_ID = 3L
private val DAY = LocalDate.parse("2026-11-14")
private val LUNCH_TIME = LocalTime.of(12, 20)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h1200dp")
class DrillReadOnlyRowsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun drillDownRowsCannotBeOpenedOrSelected() {
        val tag = Tag(1, "Daily Food", "#F59E0B", "Food", false)
        val state =
            DrillState(
                load = LoadState.Content,
                drill = InsightDrill(InsightDrillKind.Category, "Food", DAY.withDayOfMonth(1), DAY),
                today = DAY,
                days = listOf(
                    DrillDay(DAY, "₱189", listOf(DrillRow(ROW_ID, "Lunch", listOf(tag), LUNCH_TIME, "₱189"))),
                ),
            )
        compose.setContent { AkonTheme { DrillContent(state, DrillActions()) } }

        compose
            .onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + ROW_ID, useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
    }
}
