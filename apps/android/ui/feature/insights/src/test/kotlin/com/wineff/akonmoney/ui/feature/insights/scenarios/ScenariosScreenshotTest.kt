package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w360dp-h740dp-night-xhdpi"
private const val TALL_PHONE = "w360dp-h1400dp-night-xhdpi"
private const val LIGHT_PHONE = "w360dp-h1400dp-notnight-xhdpi"
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h2400dp-night-xhdpi"
private const val SCREENSHOTS = "src/test/screenshots/t120-scenarios-"
private val OLD_COMBINED =
    EAT_IN_MORE +
        listOf(
            ScenarioRule("Grocery", ScenarioRuleKind.Multiplier, 0.9),
            ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 2.0),
            ScenarioRule("Old tag", ScenarioRuleKind.Multiplier, 0.5),
        )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ScenariosScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        compose.setContent { AkonTheme(themeMode = theme) { content() } }
        compose.onRoot().captureRoboImage("$SCREENSHOTS$name.png")
    }

    @Test
    fun home() = capture("home") { ScenariosContent(homeState(), ScenariosActions()) }

    @Test
    fun homeNothingSaved() = capture("home-none") { ScenariosContent(homeState(emptyList()), ScenariosActions()) }

    @Test
    fun homeUnreadable() = capture("home-unreadable") {
        ScenariosContent(homeState(unreadable = true), ScenariosActions())
    }

    @Test
    fun emptyNoSpending() = capture("empty") {
        ScenariosContent(
            ScenariosState(load = LoadState.Content, empty = ScenariosEmpty.NoSpending),
            ScenariosActions(),
        )
    }

    @Test
    fun emptyNoCompleteMonth() = capture("empty-month") {
        ScenariosContent(
            ScenariosState(load = LoadState.Content, empty = ScenariosEmpty.NoCompleteMonth),
            ScenariosActions(),
        )
    }

    @Test
    fun error() = capture("error") { ScenariosContent(ScenariosState(load = LoadState.Error), ScenariosActions()) }

    @Test
    fun newSheet() = capture("new") {
        ScenarioSheetFrame {
            NewSheetContent(ScenarioSheet.New(NewStep.Menu, presetSamples(), null, "₱"), ScenariosActions())
        }
    }

    @Test
    fun newSuggestions() = capture("new-suggest") {
        ScenarioSheetFrame {
            NewSheetContent(ScenarioSheet.New(NewStep.Suggest, presetSamples(), null, "₱"), ScenariosActions())
        }
    }

    @Test
    fun newSolver() = capture("new-solve") {
        ScenarioSheetFrame {
            NewSheetContent(ScenarioSheet.New(NewStep.Solve, presetSamples(), solverSample(), "₱"), ScenariosActions())
        }
    }

    @Test
    fun newSolverShort() = capture("new-solve-short") {
        ScenarioSheetFrame {
            NewSheetContent(
                ScenarioSheet.New(NewStep.Solve, presetSamples(), solverSample("900000"), "₱"),
                ScenariosActions(),
            )
        }
    }

    @Test
    @Config(qualifiers = TALL_PHONE)
    fun editor() = capture("editor") { ScenariosContent(editorState(), ScenariosActions()) }

    @Test
    fun editorNoChanges() = capture("editor-none") {
        ScenariosContent(editorState(emptyList(), "New what-if"), ScenariosActions())
    }

    @Test
    fun editorOldCombined() = capture("editor-combined") {
        ScenariosContent(editorState(OLD_COMBINED, "Old one"), ScenariosActions())
    }

    @Test
    fun tagSheetCut() = capture("tag-cut") {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Eating Out"))),
            ScenariosActions(),
        )
    }

    @Test
    fun tagSheetCap() = capture("tag-cap") {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Grocery", "7000"))),
            ScenariosActions(),
        )
    }

    @Test
    fun tagSheetPause() {
        val rules = EAT_IN_MORE + ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 2.0)
        capture("tag-pause") {
            ScenariosContent(
                editorState(rules, sheet = ScenarioSheet.TagChange(tagSheet(rules, "Coffee"))),
                ScenariosActions(),
            )
        }
    }

    @Test
    fun tagSheetUnchanged() = capture("tag-none") {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Rent"))),
            ScenariosActions(),
        )
    }

    @Test
    fun tagSheetCombined() = capture("tag-combined") {
        ScenariosContent(
            editorState(OLD_COMBINED, "Old one", ScenarioSheet.TagChange(tagSheet(OLD_COMBINED, "Grocery"))),
            ScenariosActions(),
        )
    }

    @Test
    fun nameSheetReplaces() = capture("name") {
        ScenarioSheetFrame {
            NameContent(
                NameSheetUi("Less eating out", replaces = true, thenSave = true, forCard = false),
                ScenariosActions(),
            )
        }
    }

    @Test
    @Config(qualifiers = TALL_PHONE)
    fun details() = capture("details") { ScenariosContent(detailsState(), ScenariosActions()) }

    @Test
    fun detailsNoGoal() = capture("details-no-goal") {
        ScenariosContent(detailsState(emptyList(), goal = false), ScenariosActions())
    }

    @Test
    fun adjust() = capture("adjust") {
        ScenarioSheetFrame {
            AdjustContent(AdjustUi(650, 1_200, 50, "6.5%", 20, listOf(5, 10, 20), 6), ScenariosActions())
        }
    }

    @Test
    fun unsavedDialog() {
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) { UnsavedDialog("Eat in more", ScenariosActions()) }
        }
        compose.onNode(isDialog()).captureRoboImage("${SCREENSHOTS}unsaved.png")
    }

    @Test
    @Config(qualifiers = LIGHT_PHONE)
    fun editorLight() = capture("editor-light", ThemeMode.Light) {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Grocery", "7000"))),
            ScenariosActions(),
        )
    }

    @Test
    @Config(qualifiers = LIGHT_PHONE)
    fun detailsLight() = capture("details-light", ThemeMode.Light) {
        ScenariosContent(detailsState(), ScenariosActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun homeLargeText() = capture("home-font-200") { ScenariosContent(homeState(), ScenariosActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun editorLargeText() = capture("editor-font-200") {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Eating Out"))),
            ScenariosActions(),
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = PHONE)
    fun editorLargeTextPhone() = capture("editor-font-200-phone") {
        ScenariosContent(
            editorState(sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Grocery", "7000"))),
            ScenariosActions(),
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun detailsLargeText() = capture("details-font-200") { ScenariosContent(detailsState(), ScenariosActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun suggestionsLargeText() = capture("new-suggest-font-200") {
        ScenarioSheetFrame {
            NewSheetContent(ScenarioSheet.New(NewStep.Suggest, presetSamples(), null, "₱"), ScenariosActions())
        }
    }
}
