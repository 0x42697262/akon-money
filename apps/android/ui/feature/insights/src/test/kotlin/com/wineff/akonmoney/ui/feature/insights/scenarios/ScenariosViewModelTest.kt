package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioPresetBlock
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CENTS = 100L
private const val REFUSAL = "synthetic refusal"
private val LESS_EATING_OUT =
    SavedScenario("Less eating out", listOf(ScenarioRule("Eating Out", ScenarioRuleKind.Multiplier, 0.5)))
private val OLD_COMBINED =
    SavedScenario(
        "Old",
        listOf(
            ScenarioRule("Grocery", ScenarioRuleKind.Multiplier, 0.9),
            ScenarioRule("Grocery", ScenarioRuleKind.CapMonthly, 7_000.0),
            ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 1.5),
        ),
    )

class ScenariosViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scenarios = FakeScenariosRepository(saved = listOf(LESS_EATING_OUT))
    private val tags = FakeTagRepository(SCENARIO_TAGS)
    private val preferences = FakePreferencesRepository(Preferences())
    private val currency =
        FakeCurrencyRepository().apply {
            evaluate = { text, _ ->
                text.trim().toLongOrNull()?.let { it * CENTS }
                    ?: throw DomainError.Validation(ErrorCode.AmountInvalid, REFUSAL)
            }
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        handle: SavedStateHandle = SavedStateHandle(),
        adjust: Boolean = false,
    ): ScenariosViewModel {
        val viewModel = ScenariosViewModel(handle, adjust, scenarios, tags, preferences, currency)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun ScenariosViewModel.editor(): EditorUi = assertNotNull(state.value.editor)

    private fun ScenariosViewModel.tagSheet(): TagSheetUi = assertIs<ScenarioSheet.TagChange>(state.value.sheet).ui

    @Test
    fun `home shows the yearly spending and each saved what-if with its savings and tags`() = runTest(dispatcher) {
        val viewModel = ScenariosViewModel(SavedStateHandle(), false, scenarios, tags, preferences, currency)
        assertEquals(LoadState.Loading, viewModel.state.value.load)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        val state = viewModel.state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(ScenariosPage.Home, state.page)
        assertNull(state.empty)
        val home = assertNotNull(state.home)
        assertEquals("₱319,044", home.yearly)
        val card = home.cards.single()
        assertEquals("Less eating out", card.name)
        assertEquals("₱12,012", card.savings)
        assertEquals(listOf("Eating Out"), card.tags.map { it.name })
        assertNull(home.unreadable)
        assertEquals(1, scenarios.reportCalls)
    }

    @Test
    fun `no spending and no complete month are empty states, and a report failure retries`() = runTest(dispatcher) {
        scenarios.reports.value = EMPTY_SCENARIOS
        val viewModel = started()
        assertEquals(ScenariosEmpty.NoSpending, viewModel.state.value.empty)
        scenarios.reports.value = EMPTY_SCENARIOS.copy(historyCount = 3)
        advanceUntilIdle()
        assertEquals(ScenariosEmpty.NoCompleteMonth, viewModel.state.value.empty)

        scenarios.failure.failing = true
        val failing = started()
        assertEquals(LoadState.Error, failing.state.value.load)
        scenarios.failure.failing = false
        failing.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, failing.state.value.load)
    }

    @Test
    fun `retry also restarts after the tags fail to load`() = runTest(dispatcher) {
        tags.failure.failing = true
        val viewModel = started()
        assertEquals(LoadState.Error, viewModel.state.value.load)
        tags.failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `the sticky bar closes the tag sheet before it opens the details`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        viewModel.openTag("Grocery")
        viewModel.openDetails()
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
        assertEquals(ScenariosPage.Details, viewModel.state.value.page)
        viewModel.back()
        advanceUntilIdle()
        assertEquals(ScenariosPage.Editor, viewModel.state.value.page)
    }

    @Test
    fun `unreadable saved what-ifs show an error on home and are never written`() = runTest(dispatcher) {
        scenarios.unreadable = true
        val viewModel = started()
        assertEquals(ErrorCode.SavedScenariosUnreadable, viewModel.state.value.home?.unreadable)
        viewModel.startScratch("New what-if")
        advanceUntilIdle()
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        assertTrue(scenarios.replaced.isEmpty())
    }

    @Test
    fun `unreadable saved what-ifs block a new what-if and retry reads them again`() = runTest(dispatcher) {
        scenarios.unreadable = true
        val viewModel = started()
        viewModel.openNew()
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
        scenarios.unreadable = false
        viewModel.retry()
        advanceUntilIdle()
        assertNull(viewModel.state.value.home?.unreadable)
        assertEquals(listOf("Less eating out"), viewModel.state.value.home?.cards?.map { it.name })
    }

    @Test
    fun `the new sheet starts from a preset, the solver or scratch`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        advanceUntilIdle()
        assertEquals(NewStep.Menu, assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).step)
        viewModel.newStep(NewStep.Suggest)
        advanceUntilIdle()
        val presets = assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).presets
        assertEquals(ScenarioPresetBlock.SavesNothing, presets.first { it.code == ScenarioPresetCode.CapSpikes }.block)
        assertEquals("₱31,080", presets.first { it.code == ScenarioPresetCode.TrimTop }.savings)

        viewModel.startPreset(ScenarioPresetCode.CapSpikes, "Smooth the spikes")
        advanceUntilIdle()
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)

        viewModel.startPreset(ScenarioPresetCode.TrimTop, "Trim the top 3")
        advanceUntilIdle()
        val editor = viewModel.editor()
        assertEquals(ScenariosPage.Editor, viewModel.state.value.page)
        assertNull(viewModel.state.value.sheet)
        assertEquals("Trim the top 3", editor.name)
        assertTrue(editor.dirty)
        assertEquals(listOf("Eating Out", "Gadgets", "Coffee"), editor.changed.map { it.name })
        assertEquals(listOf("Rent", "Grocery"), editor.others.map { it.name })
        assertEquals(ChangeWords.Half, editor.changed.first().words)
    }

    @Test
    fun `the solver previews changes live, leaves bills alone by default and refuses a bad amount`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.openNew()
            viewModel.newStep(NewStep.Solve)
            viewModel.setSolveText("50000")
            advanceUntilIdle()
            val solver = assertNotNull(assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).solver)
            assertTrue(solver.leaveBills)
            assertEquals(listOf("Grocery"), solver.rows.map { it.name })
            assertEquals("₱50,000", solver.achieved)
            assertFalse(solver.short)
            assertTrue(solver.canApply)

            viewModel.setLeaveBills(false)
            advanceUntilIdle()
            val all = assertNotNull(assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).solver)
            assertEquals(listOf("Rent"), all.rows.map { it.name })

            viewModel.setSolveText("lots")
            advanceUntilIdle()
            val bad = assertNotNull(assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).solver)
            assertEquals(ErrorCode.AmountInvalid, bad.error)
            assertFalse(bad.canApply)

            viewModel.setLeaveBills(true)
            viewModel.setSolveText("50000")
            viewModel.startSolve("Save ₱50,000 a year")
            advanceUntilIdle()
            assertEquals("Save ₱50,000 a year", viewModel.editor().name)
            assertEquals(listOf("Grocery"), viewModel.editor().changed.map { it.name })
        }

    @Test
    fun `leave bills and rent alone is on again at every new solver start`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        viewModel.newStep(NewStep.Solve)
        viewModel.setLeaveBills(false)
        viewModel.closeSheet()
        viewModel.openNew()
        viewModel.newStep(NewStep.Solve)
        viewModel.setSolveText("50000")
        advanceUntilIdle()
        assertTrue(assertNotNull(assertIs<ScenarioSheet.New>(viewModel.state.value.sheet).solver).leaveBills)

        viewModel.setLeaveBills(false)
        viewModel.startScratch("New what-if")
        viewModel.addSolver()
        advanceUntilIdle()
        assertTrue(assertNotNull(assertIs<ScenarioSheet.Solve>(viewModel.state.value.sheet).solver).leaveBills)
    }

    @Test
    fun `the tag sheet sets one change per tag in each mode and the changed tag moves up`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.startScratch("New what-if")
        advanceUntilIdle()
        assertFalse(viewModel.editor().dirty)
        assertFalse(viewModel.editor().hasChanges)

        viewModel.openTag("Grocery")
        advanceUntilIdle()
        assertNull(viewModel.tagSheet().mode)
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        assertEquals(25, viewModel.tagSheet().cutPct)
        viewModel.setCut(50)
        advanceUntilIdle()
        assertEquals("₱4,688", viewModel.tagSheet().next)
        assertEquals("₱56,250", viewModel.tagSheet().savings)
        assertEquals(listOf("Grocery"), viewModel.editor().changed.map { it.name })
        assertTrue(viewModel.editor().dirty)

        viewModel.chooseMode(ScenarioRuleKind.CapMonthly)
        advanceUntilIdle()
        assertEquals("7000", viewModel.tagSheet().capText)
        viewModel.setCapText("3000")
        advanceUntilIdle()
        assertEquals(300_000L, viewModel.tagSheet().capMinor)
        assertEquals(ChangeWords.AtMost("₱3,000"), viewModel.editor().changed.single().words)
        viewModel.setCapText("")
        advanceUntilIdle()
        assertEquals(ErrorCode.AmountInvalid, viewModel.tagSheet().capError)
        viewModel.setCapText("0")
        advanceUntilIdle()
        assertEquals(0L, viewModel.tagSheet().capMinor)
        viewModel.setCap(1_200_000L)
        advanceUntilIdle()
        assertEquals("12000", viewModel.tagSheet().capText)

        viewModel.chooseMode(ScenarioRuleKind.ZeroMonths)
        advanceUntilIdle()
        assertEquals(2, viewModel.tagSheet().pauseMonths)
        viewModel.setPause(13)
        advanceUntilIdle()
        assertEquals(12, viewModel.tagSheet().pauseMonths)
        viewModel.setPause(0)
        advanceUntilIdle()
        assertEquals(1, viewModel.tagSheet().pauseMonths)
        assertEquals(1, viewModel.editor().changed.size)

        viewModel.removeChange()
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
        assertTrue(viewModel.editor().changed.isEmpty())
        assertFalse(viewModel.editor().dirty)
    }

    @Test
    fun `any monthly limit that does not read shows its own error, keeps the last limit and blocks done`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.startScratch("New what-if")
            viewModel.openTag("Grocery")
            viewModel.chooseMode(ScenarioRuleKind.CapMonthly)
            advanceUntilIdle()
            viewModel.setCapText("3000")
            advanceUntilIdle()
            assertTrue(viewModel.tagSheet().canFinish)
            for ((text, code) in listOf(
                "-500" to ErrorCode.AmountNotPositive,
                "abc" to ErrorCode.AmountInvalid,
                "." to ErrorCode.AmountInvalid,
            )) {
                viewModel.setCapText(text)
                advanceUntilIdle()
                assertEquals(code, viewModel.tagSheet().capError, text)
                assertEquals(300_000L, viewModel.tagSheet().capMinor, text)
                assertFalse(viewModel.tagSheet().canFinish, text)
            }
            viewModel.setCapText("0")
            advanceUntilIdle()
            assertEquals(null, viewModel.tagSheet().capError)
            assertEquals(0L, viewModel.tagSheet().capMinor)
            assertTrue(viewModel.tagSheet().canFinish)
        }

    @Test
    fun `an old entry with several rules per tag stays byte-for-byte until that tag is edited`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(OLD_COMBINED)
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        val grocery = viewModel.editor().changed.first()
        assertEquals(ChangeWords.Combined(2), grocery.words)
        viewModel.openTag("Grocery")
        advanceUntilIdle()
        assertNull(viewModel.tagSheet().mode)
        assertEquals(2, viewModel.tagSheet().combined)
        viewModel.closeSheet()
        viewModel.rename()
        viewModel.setNameText("Old but renamed")
        viewModel.confirmName()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(OLD_COMBINED.rules, scenarios.stored.value.single().rules)

        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.ZeroMonths)
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(
            listOf(
                ScenarioRule("Grocery", ScenarioRuleKind.ZeroMonths, 2.0),
                ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 1.5),
            ),
            scenarios.stored.value.single().rules,
        )
    }

    @Test
    fun `editing one tag of an old entry leaves every other tag's several rules byte for byte and in order`() =
        runTest(dispatcher) {
            val coffee =
                listOf(
                    ScenarioRule("Coffee", ScenarioRuleKind.ZeroMonths, 1.5),
                    ScenarioRule("Coffee", ScenarioRuleKind.Multiplier, 0.30000000000000004),
                )
            scenarios.stored.value = listOf(SavedScenario("Two old tags", OLD_COMBINED.rules.take(2) + coffee))
            val viewModel = started()
            viewModel.openSaved(0)
            viewModel.openTag("Grocery")
            viewModel.chooseMode(ScenarioRuleKind.ZeroMonths)
            advanceUntilIdle()
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                listOf(ScenarioRule("Grocery", ScenarioRuleKind.ZeroMonths, 2.0)) + coffee,
                scenarios.stored.value.single().rules,
            )
        }

    @Test
    fun `opening a saved what-if and going back asks nothing and is not dirty`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(OLD_COMBINED)
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        assertFalse(viewModel.editor().dirty)
        assertTrue(viewModel.back())
        advanceUntilIdle()
        assertFalse(viewModel.state.value.unsavedDialog)
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)
        assertTrue(scenarios.replaced.isEmpty())
    }

    @Test
    fun `a rule for a tag without spending is shown as doing nothing and can be removed`() = runTest(dispatcher) {
        scenarios.stored.value =
            listOf(SavedScenario("Gone", listOf(ScenarioRule("Old tag", ScenarioRuleKind.Multiplier, 0.5))))
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        val row = viewModel.editor().changed.single()
        assertTrue(row.noSpending)
        assertNull(row.savings)
        viewModel.openTag("Old tag")
        advanceUntilIdle()
        assertTrue(viewModel.tagSheet().noSpending)
        viewModel.removeChange()
        advanceUntilIdle()
        assertTrue(viewModel.editor().changed.isEmpty())
    }

    @Test
    fun `merging suggestions keeps your own changes, counts them and undoes`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        viewModel.openTag("Eating Out")
        viewModel.chooseMode(ScenarioRuleKind.ZeroMonths)
        advanceUntilIdle()
        viewModel.closeSheet()
        val before = viewModel.editor().changed.map { it.name to it.words }
        val events = mutableListOf<ScenariosEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.addSuggestions()
        viewModel.mergePreset(ScenarioPresetCode.TrimTop)
        advanceUntilIdle()

        val merged = assertIs<ScenariosEvent.Merged>(events.single())
        assertEquals(2 to 1, merged.added to merged.kept)
        val changed = viewModel.editor().changed
        assertEquals(listOf("Eating Out", "Gadgets", "Coffee"), changed.map { it.name })
        assertEquals(ChangeWords.Paused(2), changed.first().words)
        assertNull(viewModel.state.value.sheet)

        viewModel.undo(merged.undo)
        advanceUntilIdle()
        assertEquals(before, viewModel.editor().changed.map { it.name to it.words })
    }

    @Test
    fun `leaving with unsaved changes asks, and keep, discard and save do what they say`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.startScratch("New what-if")
        advanceUntilIdle()
        assertTrue(viewModel.back())
        advanceUntilIdle()
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)

        viewModel.startPreset(ScenarioPresetCode.PauseTag, "Pause one tag")
        advanceUntilIdle()
        assertTrue(viewModel.back())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.unsavedDialog)
        viewModel.keepEditing()
        advanceUntilIdle()
        assertEquals(ScenariosPage.Editor, viewModel.state.value.page)
        assertFalse(viewModel.state.value.unsavedDialog)

        viewModel.back()
        viewModel.discard()
        advanceUntilIdle()
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)
        assertTrue(scenarios.replaced.isEmpty())

        viewModel.startPreset(ScenarioPresetCode.PauseTag, "Pause one tag")
        advanceUntilIdle()
        viewModel.back()
        viewModel.saveAndLeave()
        advanceUntilIdle()
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)
        assertEquals(listOf("Less eating out", "Pause one tag"), scenarios.stored.value.map { it.name })
        assertFalse(viewModel.back())
    }

    @Test
    fun `a same-name save asks first and then replaces the saved one in place`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(LESS_EATING_OUT, OLD_COMBINED)
        val viewModel = started()
        viewModel.startPreset(ScenarioPresetCode.PauseTag, "Less eating out")
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        val name = assertIs<ScenarioSheet.Name>(viewModel.state.value.sheet).ui
        assertTrue(name.replaces)
        assertTrue(name.thenSave)
        assertTrue(scenarios.replaced.isEmpty())

        viewModel.confirmName()
        advanceUntilIdle()
        assertEquals(listOf("Less eating out", "Old"), scenarios.stored.value.map { it.name })
        assertEquals(ScenarioRuleKind.ZeroMonths, scenarios.stored.value.first().rules.single().kind)
        assertFalse(viewModel.editor().dirty)
    }

    @Test
    fun `save in the unsaved dialog leaves after a same-name save is confirmed`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(LESS_EATING_OUT, OLD_COMBINED)
        val viewModel = started()
        viewModel.startPreset(ScenarioPresetCode.PauseTag, "Less eating out")
        advanceUntilIdle()
        viewModel.back()
        viewModel.saveAndLeave()
        advanceUntilIdle()
        assertTrue(assertIs<ScenarioSheet.Name>(viewModel.state.value.sheet).ui.replaces)
        viewModel.confirmName()
        advanceUntilIdle()
        assertEquals(ScenariosPage.Home, viewModel.state.value.page)
        assertEquals(ScenarioRuleKind.ZeroMonths, scenarios.stored.value.first().rules.single().kind)
    }

    @Test
    fun `a draft open across a tag rename picks up the new name and never writes the old one back`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.openSaved(0)
            advanceUntilIdle()
            tags.items.value = SCENARIO_TAGS.map { if (it.name == "Eating Out") it.copy(name = "Dining") else it }
            scenarios.stored.value =
                listOf(
                    SavedScenario("Less eating out", listOf(ScenarioRule("Dining", ScenarioRuleKind.Multiplier, 0.5))),
                )
            scenarios.reports.value =
                SAMPLE_SCENARIOS.copy(
                    baseline =
                    SAMPLE_BASELINE.copy(
                        tags = SAMPLE_BASELINE.tags.map {
                            if (it.name ==
                                "Eating Out"
                            ) {
                                it.copy(name = "Dining")
                            } else {
                                it
                            }
                        },
                    ),
                )
            advanceUntilIdle()
            assertFalse(viewModel.editor().dirty)
            assertEquals(listOf("Dining"), viewModel.editor().changed.map { it.name })

            viewModel.openTag("Grocery")
            viewModel.chooseMode(ScenarioRuleKind.Multiplier)
            advanceUntilIdle()
            viewModel.save()
            advanceUntilIdle()
            assertEquals(listOf("Dining", "Grocery"), scenarios.stored.value.single().rules.map { it.tag })
        }

    private fun renamedEverywhere(newId: Long) {
        tags.items.value =
            SCENARIO_TAGS.map { if (it.name == "Eating Out") it.copy(id = newId, name = "Dining") else it }
        scenarios.stored.value =
            listOf(SavedScenario("Less eating out", listOf(ScenarioRule("Dining", ScenarioRuleKind.Multiplier, 0.5))))
    }

    @Test
    fun `a draft follows a renumber with a new name from the stored rewrite`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        renamedEverywhere(newId = 4_242L)
        advanceUntilIdle()
        assertEquals(listOf("Dining"), viewModel.editor().changed.map { it.name })
        assertFalse(viewModel.editor().dirty)
    }

    @Test
    fun `a tag deleted and its id reused by a new tag in one emission is not a rename`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        advanceUntilIdle()
        tags.items.value = SCENARIO_TAGS.map { if (it.name == "Eating Out") it.copy(name = "Brand new") else it }
        advanceUntilIdle()
        assertEquals(listOf("Eating Out"), viewModel.editor().changed.map { it.name })
        viewModel.rename()
        viewModel.setNameText("Still eating out")
        viewModel.confirmName()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(listOf("Eating Out"), scenarios.stored.value.single().rules.map { it.tag })
    }

    @Test
    fun `after a process death a rename made meanwhile is followed`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        started(handle).openSaved(0)
        advanceUntilIdle()
        val restoredHandle = handle.afterProcessDeath()
        renamedEverywhere(newId = 3L)
        val restored = started(restoredHandle)
        assertEquals(listOf("Dining"), restored.editor().changed.map { it.name })
        assertFalse(restored.editor().dirty)
    }

    @Test
    fun `saving a new what-if whose tag was renamed meanwhile is refused with a reason`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.startPreset(ScenarioPresetCode.TrimTop, "Trim the top 3")
        advanceUntilIdle()
        tags.items.value = SCENARIO_TAGS.map { if (it.name == "Eating Out") it.copy(name = "Dining") else it }
        advanceUntilIdle()
        val event = async { viewModel.events.first() }
        viewModel.save()
        advanceUntilIdle()
        assertEquals(ScenariosEvent.StaleTags, event.await())
        assertEquals(listOf("Less eating out"), scenarios.stored.value.map { it.name })
    }

    @Test
    fun `rename and delete from home write at once and delete can be undone`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(LESS_EATING_OUT, OLD_COMBINED)
        val viewModel = started()
        viewModel.renameSaved(1)
        viewModel.setNameText("Older")
        viewModel.confirmName()
        advanceUntilIdle()
        assertEquals(listOf("Less eating out", "Older"), scenarios.stored.value.map { it.name })
        assertEquals(OLD_COMBINED.rules, scenarios.stored.value.last().rules)

        val events = mutableListOf<ScenariosEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.deleteSaved(0)
        advanceUntilIdle()
        assertEquals(listOf("Older"), scenarios.stored.value.map { it.name })
        val deleted = assertIs<ScenariosEvent.Deleted>(events.single())
        assertEquals("Less eating out", deleted.name)
        viewModel.undo(deleted.undo)
        advanceUntilIdle()
        assertEquals(listOf("Less eating out", "Older"), scenarios.stored.value.map { it.name })
    }

    @Test
    fun `tag-sheet edits land in the order they were made, even when an earlier one is slower`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.startScratch("New what-if")
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        scenarios.ruleDelays.addAll(listOf(100L, 0L))
        viewModel.setCut(10)
        viewModel.setCut(50)
        advanceUntilIdle()
        assertEquals(50, viewModel.tagSheet().cutPct)

        scenarios.ruleDelays.add(100L)
        viewModel.setCut(20)
        viewModel.removeChange()
        advanceUntilIdle()
        assertTrue(viewModel.editor().changed.isEmpty())
    }

    @Test
    fun `an edit made while a save is being written is kept and reads as unsaved`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        scenarios.saveDelay = 100L
        viewModel.save()
        advanceTimeBy(10L)
        viewModel.setCut(50)
        advanceUntilIdle()

        assertEquals(0.75, scenarios.stored.value.single().rules.first { it.tag == "Grocery" }.value)
        assertEquals(50, viewModel.tagSheet().cutPct)
        assertTrue(viewModel.editor().dirty)
    }

    @Test
    fun `a merge's undo after a later edit leaves the rules alone`() = runTest(dispatcher) {
        val viewModel = started()
        val events = mutableListOf<ScenariosEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.openSaved(0)
        viewModel.addSuggestions()
        viewModel.mergePreset(ScenarioPresetCode.TrimTop)
        advanceUntilIdle()
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        val edited = viewModel.editor().changed.map { it.name }

        viewModel.undo(assertIs<ScenariosEvent.Merged>(events.single()).undo)
        advanceUntilIdle()
        assertEquals(edited, viewModel.editor().changed.map { it.name })
    }

    @Test
    fun `a delete's undo does nothing once a what-if with that name exists again`() = runTest(dispatcher) {
        val viewModel = started()
        val events = mutableListOf<ScenariosEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.deleteSaved(0)
        advanceUntilIdle()
        viewModel.startPreset(ScenarioPresetCode.PauseTag, "Less eating out")
        viewModel.save()
        advanceUntilIdle()

        viewModel.undo(assertIs<ScenariosEvent.Deleted>(events.first()).undo)
        advanceUntilIdle()
        assertEquals(listOf("Less eating out"), scenarios.stored.value.map { it.name })
        assertEquals(ScenarioRuleKind.ZeroMonths, scenarios.stored.value.single().rules.single().kind)
    }

    @Test
    fun `save writes an edit still queued when it was tapped`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openSaved(0)
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.Multiplier)
        advanceUntilIdle()
        scenarios.ruleDelays.add(100L)
        viewModel.setCut(50)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(0.5, scenarios.stored.value.single().rules.first { it.tag == "Grocery" }.value)
        assertFalse(viewModel.editor().dirty)
    }

    @Test
    fun `two quick deletes undo each one by its own snackbar`() = runTest(dispatcher) {
        scenarios.stored.value = listOf(LESS_EATING_OUT, OLD_COMBINED, SavedScenario("Third", emptyList()))
        val viewModel = started()
        val events = mutableListOf<ScenariosEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.deleteSaved(0)
        advanceUntilIdle()
        viewModel.deleteSaved(0)
        advanceUntilIdle()
        val (first, second) = events.map { assertIs<ScenariosEvent.Deleted>(it) }
        assertEquals("Less eating out" to "Old", first.name to second.name)

        viewModel.undo(first.undo)
        advanceUntilIdle()
        assertEquals(listOf("Less eating out", "Third"), scenarios.stored.value.map { it.name })

        viewModel.undo(second.undo)
        advanceUntilIdle()
        assertEquals(setOf("Less eating out", "Old", "Third"), scenarios.stored.value.map { it.name }.toSet())
        assertEquals(OLD_COMBINED.rules, scenarios.stored.value.first { it.name == "Old" }.rules)
    }

    @Test
    fun `a delete's undo after a merge restores the deleted what-if and leaves the merge alone`() =
        runTest(dispatcher) {
            scenarios.stored.value = listOf(LESS_EATING_OUT, OLD_COMBINED)
            val viewModel = started()
            val events = mutableListOf<ScenariosEvent>()
            backgroundScope.launch { viewModel.events.collect { events += it } }
            viewModel.deleteSaved(1)
            advanceUntilIdle()
            viewModel.openSaved(0)
            viewModel.addSuggestions()
            viewModel.mergePreset(ScenarioPresetCode.TrimTop)
            advanceUntilIdle()
            val merged = viewModel.editor().changed.map { it.name }

            viewModel.undo(assertIs<ScenariosEvent.Deleted>(events.first()).undo)
            advanceUntilIdle()

            assertEquals(listOf("Less eating out", "Old"), scenarios.stored.value.map { it.name })
            assertEquals(merged, viewModel.editor().changed.map { it.name })
            assertEquals(listOf("Eating Out", "Gadgets", "Coffee"), merged)
        }

    @Test
    fun `the draft, the page and the open tag sheet survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.startPreset(ScenarioPresetCode.TrimTop, "Trim the top 3")
        advanceUntilIdle()
        viewModel.openTag("Grocery")
        viewModel.chooseMode(ScenarioRuleKind.CapMonthly)
        advanceUntilIdle()
        viewModel.setCapText("5000")
        advanceUntilIdle()

        val second = handle.afterProcessDeath()
        val restored = started(second)
        assertEquals(ScenariosPage.Editor, restored.state.value.page)
        assertEquals("Trim the top 3", restored.editor().name)
        assertTrue(restored.editor().dirty)
        assertEquals(listOf("Eating Out", "Gadgets", "Coffee", "Grocery"), restored.editor().changed.map { it.name })
        assertEquals("5000", restored.tagSheet().capText)
        assertEquals(500_000L, restored.tagSheet().capMinor)
        restored.back()
        restored.openDetails()
        advanceUntilIdle()
        val details = started(second.afterProcessDeath())
        assertEquals(ScenariosPage.Details, details.state.value.page)
        assertTrue(details.back())
        advanceUntilIdle()
        assertEquals(ScenariosPage.Editor, details.state.value.page)
    }

    @Test
    fun `details show savings by tag, growth over the chosen years and the goal saved in its currency`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.openSaved(0)
            advanceUntilIdle()
            viewModel.openDetails()
            advanceUntilIdle()
            val details = assertNotNull(viewModel.state.value.details)
            assertEquals(ScenariosPage.Details, viewModel.state.value.page)
            assertEquals("₱12,012", details.savingsYear)
            assertEquals("₱1,001", details.savingsMonth)
            assertEquals(listOf("Eating Out"), details.byTag.map { it.name })
            assertEquals(11, details.growth.size)
            assertEquals("6%", details.rate)
            assertNull(details.goal)
            assertEquals(600 to 10, scenarios.applied.last())

            viewModel.setGoalText("200000")
            viewModel.setSetAsideText("5000")
            advanceUntilIdle()
            val goal = assertNotNull(viewModel.state.value.details?.goal)
            assertEquals(40L to 34L, goal.baselineMonths to goal.scenarioMonths)
            assertEquals(
                ScenariosSettings(goalMinor = 20_000_000L, setAsideMinor = 500_000L, currency = "PHP"),
                preferences.preferences().first().scenarios,
            )

            viewModel.setSetAsideText("abc")
            advanceUntilIdle()
            assertEquals(ErrorCode.AmountInvalid, viewModel.state.value.details?.setAsideError)
            assertEquals(500_000L, preferences.preferences().first().scenarios.setAsideMinor)
        }

    @Test
    fun `opening scenarios never rewrites a goal saved in another currency`() = runTest(dispatcher) {
        val stored = ScenariosSettings(goalMinor = 5_000_000L, setAsideMinor = 100_000L, currency = "USD")
        preferences.setScenariosSettings(stored)
        started()
        advanceUntilIdle()
        assertEquals(stored, preferences.preferences().first().scenarios)
    }

    @Test
    fun `opening scenarios never rewrites a partly valid settings value`() = runTest(dispatcher) {
        val decoded = ScenariosSettings(growthBasisPoints = 650, goalMinor = 5_000_000L)
        preferences.setScenariosSettings(decoded)
        val viewModel = started()
        viewModel.openSaved(0)
        viewModel.openDetails()
        advanceUntilIdle()
        assertEquals(decoded, preferences.preferences().first().scenarios)
    }

    @Test
    fun `a goal typed just before a process death is still saved after the restore`() = runTest(dispatcher) {
        val restored =
            SavedStateHandle(
                mapOf(ScenariosConstants.GOAL_TEXT_KEY to "200000", ScenariosConstants.SET_ASIDE_TEXT_KEY to "5000"),
            )
        started(restored)
        assertEquals(
            ScenariosSettings(goalMinor = 20_000_000L, setAsideMinor = 500_000L, currency = "PHP"),
            preferences.preferences().first().scenarios,
        )
    }

    @Test
    fun `adjust changes the growth and years only on done, reset goes back to the rules`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.setRate(650)
        viewModel.setYears(20)
        viewModel.setYears(7)
        advanceUntilIdle()
        val adjust = assertIs<ScenarioSheet.Adjust>(viewModel.state.value.sheet).ui
        assertEquals(650 to 20, adjust.rateBp to adjust.years)
        assertEquals("6.5%", adjust.rate)
        assertEquals(ScenariosSettings.DEFAULT, preferences.preferences().first().scenarios)
        viewModel.saveAdjust()
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
        assertEquals(
            ScenariosSettings(growthBasisPoints = 650, chartYears = 20),
            preferences.preferences().first().scenarios,
        )

        viewModel.openAdjust()
        viewModel.resetAdjust()
        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(ScenariosSettings.DEFAULT, preferences.preferences().first().scenarios)
    }

    @Test
    fun `a process death before the first load still opens the deep link's adjust sheet once`() = runTest(dispatcher) {
        scenarios.silent = true
        val first = SavedStateHandle()
        assertNull(started(first, adjust = true).state.value.sheet)

        scenarios.silent = false
        val restored = started(first.afterProcessDeath(), adjust = true)

        assertIs<ScenarioSheet.Adjust>(restored.state.value.sheet)
    }

    @Test
    fun `the deep link opens adjust once, not again after a rebuilt saved state`() = runTest(dispatcher) {
        val first = SavedStateHandle()
        assertIs<ScenarioSheet.Adjust>(started(first, adjust = true).state.value.sheet)
        val second = first.afterProcessDeath()
        val stillOpen = started(second, adjust = true)
        assertIs<ScenarioSheet.Adjust>(stillOpen.state.value.sheet)

        stillOpen.closeSheet()
        advanceUntilIdle()
        val restored = started(second.afterProcessDeath(), adjust = true)
        assertNull(restored.state.value.sheet)
        assertNull(started(adjust = false).state.value.sheet)
    }
}
