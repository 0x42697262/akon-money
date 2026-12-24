package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

private const val LARGE_TEXT = 2f
private const val SHORT_PHONE = "w360dp-h740dp-night-xhdpi"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h1400dp")
class ScenariosContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `home reads the year and the saved cards, and its buttons open what they say`() {
        val calls = mutableListOf<String>()
        val actions =
            ScenariosActions(
                onNew = { calls += "new" },
                onOpenSaved = { calls += "open $it" },
                onDeleteSaved = { calls += "delete $it" },
                onAdjust = { calls += "adjust" },
            )
        compose.setContent { AkonTheme { ScenariosContent(homeState(), actions) } }

        compose.onNodeWithText("You spend ₱319,044 a year. Try a change and see what it frees up.").assertIsDisplayed()
        compose.onNodeWithText("Saves ₱12,012 a year").assertIsDisplayed()
        compose.onNodeWithText("+1").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_NEW).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_CARD_PREFIX + 1).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_CARD_MENU_PREFIX + 0).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_DELETE).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_SETTINGS).performClick()
        assertEquals(listOf("new", "open 1", "delete 0", "adjust"), calls)
    }

    @Test
    fun `unreadable saved what-ifs say why new ones are off and offer a retry`() {
        var retried = 0
        compose.setContent {
            AkonTheme { ScenariosContent(homeState(unreadable = true), ScenariosActions(onRetry = { retried++ })) }
        }

        compose.onNodeWithTag(TestTags.SCENARIOS_NEW).assertIsNotEnabled()
        compose.onNodeWithText("New what-ifs are off until the saved ones can be read.").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_RETRY).performClick()
        assertEquals(1, retried)
    }

    @Test
    fun `the editor shows the sticky savings, the changed tags first and opens a tag or the details`() {
        val calls = mutableListOf<String>()
        val actions =
            ScenariosActions(
                onOpenTag = { calls += "tag $it" },
                onDetails = { calls += "details" },
                onSave = { calls += "save" },
                onRename = { calls += "rename" },
            )
        compose.setContent { AkonTheme { ScenariosContent(editorState(), actions) } }

        compose.onNodeWithText("Saves ₱40,512\u00A0a\u00A0year\u00A0· ₱3,376\u00A0a\u00A0month").assertIsDisplayed()
        compose.onNodeWithText("Half as much").assertIsDisplayed()
        compose.onNodeWithText("At most ₱7,000 a month").assertIsDisplayed()
        compose.onNodeWithText("₱9,375 → ₱7,000 /mo").assertIsDisplayed()
        compose.onNodeWithText("Changed").assertIsDisplayed()
        compose.onNodeWithText("Other tags").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_DIRTY, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_TAG_PREFIX + "Rent").performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_STICKY).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_SAVE).assertIsEnabled().performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_NAME).performClick()
        assertEquals(listOf("tag Rent", "details", "save", "rename"), calls)
    }

    @Test
    fun `tag and card names that look like list keys never clash`() {
        val rules =
            listOf(
                ScenarioRule("tag:Coffee", ScenarioRuleKind.Multiplier, 0.5),
                ScenarioRule("header_changed", ScenarioRuleKind.Multiplier, 0.5),
                ScenarioRule("header_others", ScenarioRuleKind.Multiplier, 0.5),
            )
        compose.setContent { AkonTheme { ScenariosContent(editorState(rules), ScenariosActions()) } }
        compose.onNodeWithText("tag:Coffee").assertIsDisplayed()
        compose.onNodeWithText("Coffee").assertExists()
    }

    @Test
    fun `saved cards with clashing or repeated names all show`() {
        val names = listOf("a", "1x") + (2..10).map { "n$it" } + listOf("x", "Same", "Same")
        val saved = names.map { SavedScenario(it, emptyList()) }
        compose.setContent { AkonTheme { ScenariosContent(homeState(saved), ScenariosActions()) } }
        compose.onNodeWithText("1x").assertExists()
        compose.onNodeWithTag(TestTags.SCENARIOS_HOME).performScrollToNode(hasText("x"))
        compose.onNodeWithTag(
            TestTags.SCENARIOS_HOME,
        ).performScrollToNode(hasTestTag(TestTags.SCENARIOS_CARD_PREFIX + 13))
    }

    @Test
    fun `an unchanged what-if asks for a tap and save is off`() {
        compose.setContent {
            AkonTheme {
                ScenariosContent(
                    editorState(emptyList(), "New what-if").let {
                        it.copy(editor = it.editor?.copy(dirty = false))
                    },
                    ScenariosActions(),
                )
            }
        }

        compose.onNodeWithText("No changes yet · tap a tag to try one").assertIsDisplayed()
        compose.onNodeWithText("Your tags · a month").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_SAVE).assertIsNotEnabled()
    }

    @Test
    fun `the tag sheet sends its mode, chip, remove and done`() {
        val calls = mutableListOf<String>()
        val actions =
            ScenariosActions(
                onMode = { calls += "mode $it" },
                onCut = { calls += "cut $it" },
                onRemoveChange = { calls += "remove" },
                onCloseSheet = { calls += "done" },
            )
        val sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Eating Out"))
        compose.setContent { AkonTheme { ScenariosContent(editorState(sheet = sheet), actions) } }

        compose.onNodeWithText("This tag: ₱2,002 → ₱1,001 a month · saves ₱12,012 a year").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_CUT_PREFIX + 25).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_MODE_PREFIX + ScenarioRuleKind.ZeroMonths.name).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_REMOVE_CHANGE).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_TAG_DONE).performClick()
        assertEquals(listOf("cut 25", "mode ZeroMonths", "remove", "done"), calls)
    }

    @Test
    fun `a monthly limit that does not read names its error and turns done off`() {
        val sheet = tagSheet(EAT_IN_MORE, "Grocery", "abc").copy(capError = ErrorCode.AmountInvalid)
        compose.setContent {
            AkonTheme { ScenariosContent(editorState(sheet = ScenarioSheet.TagChange(sheet)), ScenariosActions()) }
        }

        compose.onNodeWithText("Enter an amount like 245 or 120+35*2").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_TAG_DONE).assertIsNotEnabled()
    }

    @Test
    fun `the monthly limit reads grouped and its slider names the chosen amount`() {
        val sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Grocery", "7000"))
        compose.setContent { AkonTheme { ScenariosContent(editorState(sheet = sheet), ScenariosActions()) } }

        compose.onNodeWithTag(TestTags.SCENARIOS_CAP_FIELD).assertTextContains("7,000", substring = true)
        compose.onNodeWithText("₱7,000").assertIsDisplayed()
    }

    @Test
    fun `details without savings show only the growth hint`() {
        compose.setContent {
            AkonTheme { ScenariosContent(detailsState(emptyList(), goal = false), ScenariosActions()) }
        }

        compose.onNodeWithText("Make a change to see what the savings could grow to.").assertIsDisplayed()
        compose.onAllNodesWithText("after 10\u00A0years").assertCountEquals(0)
        compose.onAllNodesWithText("Year 10").assertCountEquals(0)
    }

    @Test
    fun `adjust explains which months the amounts come from`() {
        compose.setContent {
            AkonTheme {
                ScenarioSheetFrame {
                    AdjustContent(AdjustUi(600, 1_200, 50, "6%", 10, listOf(5, 10, 20), 6), ScenariosActions())
                }
            }
        }

        compose.onNodeWithText(
            "Monthly amounts use your last 6 complete months; recent months weigh more. Transfers are left out.",
        ).assertIsDisplayed()
    }

    @Test
    fun `a tag that gets a change keeps its row and moves up into changed`() {
        val rules = mutableStateOf(EAT_IN_MORE.take(1))
        compose.setContent { AkonTheme { ScenariosContent(editorState(rules.value), ScenariosActions()) } }
        val before = compose.onNodeWithTag(TestTags.SCENARIOS_TAG_PREFIX + "Grocery").fetchSemanticsNode().id

        rules.value = EAT_IN_MORE
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithTag(TestTags.SCENARIOS_TAG_PREFIX + "Grocery").fetchSemanticsNode().id)
    }

    @Test
    fun `unreadable saved what-ifs read as full sentences and the intro does not invite a change`() {
        compose.setContent { AkonTheme { ScenariosContent(homeState(unreadable = true), ScenariosActions()) } }

        compose.onNodeWithText("left as they are.", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Try a change", substring = true).assertCountEquals(0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `reset to defaults stays on one line`() {
        compose.setContent {
            AkonTheme {
                ScenarioSheetFrame {
                    AdjustContent(AdjustUi(600, 1_200, 50, "6%", 10, listOf(5, 10, 20), 6), ScenariosActions())
                }
            }
        }

        assertEquals(1, lineCount(compose.onNodeWithText("Reset to defaults")))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(fontScale = LARGE_TEXT, qualifiers = SHORT_PHONE)
    fun `at 200 percent on a phone the tag sheet's live line and done stay on screen`() {
        val sheet = ScenarioSheet.TagChange(tagSheet(EAT_IN_MORE, "Grocery", "7000"))
        compose.setContent { AkonTheme { ScenariosContent(editorState(sheet = sheet), ScenariosActions()) } }

        compose.onNodeWithText("This tag:", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_TAG_DONE).assertIsDisplayed()
    }

    @Test
    fun `the pause stepper stops at its limits`() {
        val calls = mutableListOf<Int>()
        val rules = listOf(ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 12.0))
        val sheet = ScenarioSheet.TagChange(tagSheet(rules, "Coffee"))
        compose.setContent {
            AkonTheme {
                ScenariosContent(
                    editorState(rules, sheet = sheet),
                    ScenariosActions(onPause = {
                        calls +=
                            it
                    }),
                )
            }
        }

        compose.onNodeWithTag(TestTags.SCENARIOS_PAUSE_MORE).assertIsNotEnabled()
        compose.onNodeWithTag(TestTags.SCENARIOS_PAUSE_LESS).performClick()
        assertEquals(listOf(11), calls)
    }

    @Test
    fun `a blocked preset says why and cannot be picked`() {
        val picked = mutableListOf<ScenarioPresetCode>()
        compose.setContent {
            AkonTheme {
                ScenarioSheetFrame {
                    NewSheetContent(
                        ScenarioSheet.New(NewStep.Suggest, presetSamples(), null, "₱"),
                        ScenariosActions(onStartPreset = { code, _ -> picked += code }),
                    )
                }
            }
        }

        compose.onNodeWithText("Saves nothing right now").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_PRESET_PREFIX + ScenarioPresetCode.CapSpikes.name).assertIsNotEnabled()
        compose.onNodeWithText("+₱31,080 a year").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_PRESET_PREFIX + ScenarioPresetCode.TrimTop.name).performClick()
        assertEquals(listOf(ScenarioPresetCode.TrimTop), picked)
    }

    @Test
    fun `the trim preset names the cut the rules give it`() {
        val presets = presetSamples().map {
            if (it.code ==
                ScenarioPresetCode.TrimTop
            ) {
                it.copy(trimCutPct = 40)
            } else {
                it
            }
        }
        compose.setContent {
            AkonTheme {
                ScenarioSheetFrame {
                    NewSheetContent(ScenarioSheet.New(NewStep.Suggest, presets, null, "₱"), ScenariosActions())
                }
            }
        }

        compose.onNodeWithText("Spends 40% less on your 3 biggest flexible tags").assertIsDisplayed()
    }

    @Test
    fun `the unsaved dialog keeps, discards or saves`() {
        val calls = mutableListOf<String>()
        val actions =
            ScenariosActions(
                onKeepEditing = { calls += "keep" },
                onDiscard = { calls += "discard" },
                onSaveAndLeave = { calls += "save" },
            )
        compose.setContent { AkonTheme { UnsavedDialog("Eat in more", actions) } }

        compose.onNodeWithText("“Eat in more” has changes that aren’t saved.").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_DIALOG_KEEP).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_DIALOG_DISCARD).performClick()
        compose.onNodeWithTag(TestTags.SCENARIOS_DIALOG_SAVE).performClick()
        assertEquals(listOf("keep", "discard", "save"), calls)
    }

    @Test
    fun `a goal centuries away still reads its real number of years`() {
        val details = detailsState().let {
            it.copy(details = it.details?.copy(goal = GoalUi(36_000_000_000L, 36_000_000_001L)))
        }
        compose.setContent { AkonTheme { ScenariosContent(details, ScenariosActions()) } }

        compose.onNodeWithText("At your current pace: 3000000000\u00A0years").assertExists()
    }

    @Test
    fun `details read the savings, the growth and the goal timelines`() {
        var adjusted = 0
        compose.setContent {
            AkonTheme { ScenariosContent(detailsState(), ScenariosActions(onAdjust = { adjusted++ })) }
        }

        compose.onNodeWithText("₱40,512").assertIsDisplayed()
        compose.onNodeWithText("At your current pace: 3\u00A0years 4\u00A0months").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.SCENARIOS_GROWTH).assertIsDisplayed()
        compose.onNodeWithText("6%").performClick()
        assertEquals(1, adjusted)
    }
}

private fun lineCount(node: SemanticsNodeInteraction): Int {
    val layouts = mutableListOf<TextLayoutResult>()
    node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single().lineCount
}
