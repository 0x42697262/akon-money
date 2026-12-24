package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeMomentumRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
import com.wineff.akonmoney.ui.feature.insights.MomentumCall
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private val USD = Currency("USD", "$", 2, onlineRates = true)
private const val CENTS = 100L
private const val SYNTHETIC_REFUSAL = "synthetic refusal"
private const val GONE_TAG_ID = 999L
private const val TYPING_GAP_MILLIS = 50L
private const val TOO_LARGE_TEXT = "9999999999999"

class MomentumViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val momentum = FakeMomentumRepository(reportOf = { SAMPLE_MOMENTUM })
    private val tags = FakeTagRepository(MOMENTUM_TAGS)
    private val preferences = FakePreferencesRepository(Preferences(categories = listOf("Shopping", "Bills")))
    private val currency =
        FakeCurrencyRepository().apply {
            evaluate = { text, _ ->
                when {
                    text.trim() == TOO_LARGE_TEXT ->
                        throw DomainError.Validation(ErrorCode.AmountTooLarge, SYNTHETIC_REFUSAL)

                    else ->
                        text.trim().toLongOrNull()?.let { it * CENTS }
                            ?: throw DomainError.Validation(ErrorCode.AmountInvalid, SYNTHETIC_REFUSAL)
                }
            }
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        handle: SavedStateHandle = SavedStateHandle(),
        adjust: Boolean = false,
        prefs: PreferencesRepository = preferences,
    ): MomentumViewModel {
        val viewModel = MomentumViewModel(handle, adjust, momentum, tags, prefs, currency, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `it loads over all time with the saved settings and maps the verdict`() = runTest(dispatcher) {
        val viewModel = MomentumViewModel(SavedStateHandle(), false, momentum, tags, preferences, currency, CLOCK)
        assertEquals(LoadState.Loading, viewModel.state.value.load)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        val state = viewModel.state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(InsightsPeriod(InsightsRange.All), state.period)
        assertEquals(MomentumCall(DateRange(), MomentumOptions()), momentum.calls.single())
        assertNull(state.empty)
        val verdict = assertNotNull(state.verdict)
        assertEquals(MomentumVerdict.Busier, verdict.verdict)
        assertEquals("1.31", verdict.ratio)
        assertEquals("₱6,120", verdict.normalWeek)
        assertEquals("31%", verdict.change)
        assertEquals(ChangeDirection.More, verdict.direction)
        assertEquals(6, verdict.counted)
        assertEquals(1, verdict.stillCounting)
        assertEquals("₱2,000", verdict.threshold)
        assertFalse(verdict.custom)
        assertEquals(emptyList(), verdict.leftOut)
    }

    @Test
    fun `every big purchase is listed newest first with its tag, strip and ratio pill`() = runTest(dispatcher) {
        val purchases = started().state.value.purchases

        assertEquals(MOMENTUM_EVENTS.map { it.id }, purchases.map { it.id })
        val counting = purchases.first()
        assertEquals(GADGETS, counting.tag)
        assertEquals("₱12,499", counting.amount)
        assertTrue(counting.stillCounting)
        assertEquals(2, counting.daysElapsed)
        assertEquals(MOMENTUM_RULES.windowDays, counting.before.size)
        assertEquals(listOf(false, false, true, true, true, true, true), counting.after.map { it.future })
        val withOther = purchases.single { it.id == 503L }
        assertEquals(1, withOther.others.size)
        assertTrue(withOther.after[4].otherBig)
        assertEquals("1.4", withOther.ratio)
        assertEquals("1.42", withOther.ratioExact)
        assertEquals(RatioTone.Warm, withOther.tone)
        assertEquals(RatioTone.Cool, purchases.single { it.id == 502L }.tone)
        assertEquals(1f, (withOther.before + withOther.after).maxOf { it.strip })
    }

    @Test
    fun `a purchase whose tag is gone keeps its engine name and color`() = runTest(dispatcher) {
        tags.items.value = MOMENTUM_TAGS - HEALTH
        val row = started().state.value.purchases.single { it.id == 504L }

        assertEquals(HEALTH.name, row.tag.name)
        assertEquals(HEALTH.color, row.tag.color)
        assertEquals(MomentumConstants.FALLBACK_TAG_ID, row.tag.id)
    }

    @Test
    fun `tones, the gauge, the needed count and the auto floor come from the report's rules`() = runTest(dispatcher) {
        val rules = MOMENTUM_RULES.copy(floorMinor = 300_000L, topPercent = 15.0, busierAt = 2.0, quieterAt = 0.5)
        momentum.reportOf = { SAMPLE_MOMENTUM.copy(rules = rules.copy(minCounted = 9, windowDays = 6)) }
        val viewModel = started()
        val state = viewModel.state.value

        assertEquals(RatioTone.Neutral, state.purchases.single { it.id == 503L }.tone)
        assertEquals(RatioTone.Neutral, state.purchases.single { it.id == 502L }.tone)
        val verdict = assertNotNull(state.verdict)
        assertEquals(9, verdict.needed)
        assertEquals("0.50" to "2.00", verdict.quieterAt to verdict.busierAt)
        assertEquals(gaugeMark(0.5) to gaugeMark(2.0), verdict.lowMark to verdict.highMark)
        assertEquals(6, state.windowDays)
        assertEquals(6, state.purchases.first().windowDays)

        viewModel.openAdjust()
        advanceUntilIdle()
        val adjust = assertNotNull(viewModel.state.value.adjust)
        assertEquals("₱3,000" to "15%", adjust.floor to adjust.topPercent)
    }

    @Test
    fun `bins read their numeric bounds and categories sit around one`() = runTest(dispatcher) {
        val state = started().state.value

        assertEquals(listOf(null, "0.5", "0.8", "1.0", "1.5", "2.0"), state.bins.map { it.min })
        assertEquals(listOf("0.5", "0.8", "1.0", "1.5", "2.0", null), state.bins.map { it.max })
        assertEquals(listOf(true, true, true, false, false, false), state.bins.map { it.cool })
        assertEquals(listOf(0f, 1f / 3, 0f, 1f, 2f / 3, 0f), state.bins.map { it.fraction })
        val gadgets = state.categories.first()
        assertEquals(GADGETS, gadgets.tag)
        assertEquals("1.80", gadgets.ratio)
        assertEquals(0.5f, gadgets.start)
        assertEquals(0.4f, gadgets.width, 0.0001f)
        val eatingOut = state.categories.last()
        assertEquals(EATING_OUT, eatingOut.tag)
        assertEquals(0.255f, eatingOut.start, 0.0001f)
        assertFalse(eatingOut.warm)
    }

    @Test
    fun `no spending and no big purchase are their own empty states`() = runTest(dispatcher) {
        momentum.reportOf = { EMPTY_MOMENTUM }
        val viewModel = started()
        assertEquals(MomentumEmpty.NoSpending, viewModel.state.value.empty)

        momentum.reportOf = { NO_BIG_MOMENTUM }
        momentum.changes.value += 1
        advanceUntilIdle()
        assertEquals(MomentumEmpty.NoBigPurchases, viewModel.state.value.empty)
        assertEquals("₱2,000", viewModel.state.value.threshold)
    }

    @Test
    fun `too few counted purchases keep the list and drop the bins`() = runTest(dispatcher) {
        momentum.reportOf = { ONLY_COUNTING_MOMENTUM }
        val state = started().state.value

        assertNull(state.empty)
        assertEquals(MomentumVerdict.NotEnough, assertNotNull(state.verdict).verdict)
        assertEquals(1, state.purchases.size)
        assertEquals(emptyList(), state.bins)
        assertEquals(emptyList(), state.categories)
    }

    @Test
    fun `a failed report shows the error and retry loads it again`() = runTest(dispatcher) {
        momentum.failure.failing = true
        val viewModel = started()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        momentum.failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `changing the period asks again for the new range`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setRange(InsightsRange.ThreeMonths)
        advanceUntilIdle()

        val range = DateRange(LocalDate.parse("2026-09-01"), LocalDate.parse("2026-11-14"))
        assertEquals(range, momentum.calls.last().range)
        assertEquals(InsightsPeriod(InsightsRange.ThreeMonths), viewModel.state.value.period)
    }

    @Test
    fun `a custom period asks first and then queries its days`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(MomentumDialog.CustomRange, viewModel.state.value.dialog)
        viewModel.setCustomRange(LocalDate.parse("2026-10-31"), LocalDate.parse("2026-10-01"))
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertEquals(
            DateRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31")),
            momentum.calls.last().range,
        )
    }

    @Test
    fun `new saved settings query again with their options`() = runTest(dispatcher) {
        val viewModel = started()

        preferences.setMomentumSettings(MomentumSettings(500_000L, "PHP", listOf(RENT.id)))
        advanceUntilIdle()
        assertEquals(MomentumOptions(500_000L, listOf(RENT.id)), momentum.calls.last().options)
        val verdict = assertNotNull(viewModel.state.value.verdict)
        assertTrue(verdict.custom)
        assertEquals(listOf(RENT.name), verdict.leftOut)

        currency.main.value = USD
        advanceUntilIdle()
        assertEquals(MomentumOptions(null, listOf(RENT.id)), momentum.calls.last().options)
        assertFalse(assertNotNull(viewModel.state.value.verdict).custom)
    }

    @Test
    fun `tapping a purchase opens its sheet and dismissing closes it`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.openEvent(503L)
        advanceUntilIdle()
        val sheet = assertIs<MomentumDialog.Event>(viewModel.state.value.dialog).purchase
        assertEquals(503L, sheet.id)
        assertEquals("₱4,250", sheet.amount)
        assertEquals("₱4,180", sheet.beforeTotal)
        assertEquals("₱8,690", sheet.afterTotal)
        assertEquals("₱2,520", sheet.othersTotal)
        assertEquals(EATING_OUT.name, sheet.others.single().tag.name)

        viewModel.dismissDialog()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `open expense closes the sheet and asks to open the editor`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEvent(503L)
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.openExpense(503L)
            advanceUntilIdle()
            assertEquals(MomentumEvent.OpenExpense(503L), awaitItem())
        }
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `adjust opens with the saved settings and closes without saving`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.openAdjust()
        advanceUntilIdle()
        assertEquals(MomentumDialog.Adjust, viewModel.state.value.dialog)
        val adjust = assertNotNull(viewModel.state.value.adjust)
        assertFalse(adjust.custom)
        assertEquals("2000", adjust.text)
        assertEquals("2,000", adjust.shown)
        assertEquals("₱2,000", adjust.auto)
        assertEquals(MOMENTUM_EVENTS.size, adjust.count)
        assertTrue(adjust.canSave)

        viewModel.dismissDialog()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.state.value.adjust)
        assertEquals(MomentumSettings.DEFAULT, preferences.prefs.value.momentum)
    }

    @Test
    fun `an empty or zero custom amount is an error and Done stays off`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.setCustom(true)
        viewModel.setAmount("")
        advanceUntilIdle()
        val blank = assertNotNull(viewModel.state.value.adjust)
        assertTrue(blank.invalid)
        assertFalse(blank.canSave)
        assertNull(blank.count)

        viewModel.setAmount("0")
        advanceUntilIdle()
        assertTrue(assertNotNull(viewModel.state.value.adjust).invalid)
        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(MomentumSettings.DEFAULT, preferences.prefs.value.momentum)

        viewModel.setAmount("abc")
        advanceUntilIdle()
        assertTrue(assertNotNull(viewModel.state.value.adjust).invalid)

        viewModel.setAmount("2500")
        advanceUntilIdle()
        val valid = assertNotNull(viewModel.state.value.adjust)
        assertFalse(valid.invalid)
        assertTrue(valid.canSave)
        assertEquals(MomentumOptions(250_000L, emptyList()), momentum.calls.last().options)
    }

    @Test
    fun `done saves the exact settings with the main currency and closes`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.setCustom(true)
        viewModel.setAmount("2500")
        viewModel.openPicker()
        viewModel.pickerToggle(RENT.id)
        viewModel.pickerToggle(EATING_OUT.id)
        viewModel.confirmPicker()
        advanceUntilIdle()

        viewModel.saveAdjust()
        advanceUntilIdle()

        assertEquals(
            MomentumSettings(250_000L, "PHP", listOf(EATING_OUT.id, RENT.id)),
            preferences.prefs.value.momentum,
        )
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.state.value.adjust)
    }

    @Test
    fun `auto clears a saved custom amount on done`() = runTest(dispatcher) {
        preferences.prefs.value = preferences.prefs.value.copy(momentum = MomentumSettings(500_000L, "PHP"))
        val viewModel = started()
        viewModel.openAdjust()
        advanceUntilIdle()
        assertTrue(assertNotNull(viewModel.state.value.adjust).custom)
        assertEquals("5000", assertNotNull(viewModel.state.value.adjust).text)

        viewModel.setCustom(false)
        viewModel.saveAdjust()
        advanceUntilIdle()

        assertEquals(MomentumSettings.DEFAULT, preferences.prefs.value.momentum)
    }

    @Test
    fun `reset to defaults clears the draft but saves nothing until done`() = runTest(dispatcher) {
        val saved = MomentumSettings(500_000L, "PHP", listOf(RENT.id))
        preferences.prefs.value = preferences.prefs.value.copy(momentum = saved)
        val viewModel = started()
        viewModel.openAdjust()
        advanceUntilIdle()

        viewModel.resetAdjust()
        advanceUntilIdle()
        val adjust = assertNotNull(viewModel.state.value.adjust)
        assertFalse(adjust.custom)
        assertEquals(emptyList(), adjust.excluded)
        assertEquals(saved, preferences.prefs.value.momentum)

        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(MomentumSettings.DEFAULT, preferences.prefs.value.momentum)
    }

    @Test
    fun `the deep link opens adjust once, not again after a restore`() = runTest(dispatcher) {
        val first = SavedStateHandle()
        assertEquals(MomentumDialog.Adjust, started(first, adjust = true).state.value.dialog)
        val second = first.afterProcessDeath()
        val stillOpen = started(second, adjust = true)
        assertEquals(MomentumDialog.Adjust, stillOpen.state.value.dialog)

        stillOpen.dismissDialog()
        advanceUntilIdle()
        val restored = started(second.afterProcessDeath(), adjust = true)

        assertNull(restored.state.value.dialog)
    }

    @Test
    fun `the period, the adjust draft and the open picker survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.setRange(InsightsRange.TwelveMonths)
        viewModel.openAdjust()
        viewModel.setCustom(true)
        viewModel.setAmount("3500")
        viewModel.openPicker()
        viewModel.pickerToggle(RENT.id)
        advanceUntilIdle()

        val restored = started(handle.afterProcessDeath()).state.value

        assertEquals(InsightsPeriod(InsightsRange.TwelveMonths), restored.period)
        assertEquals(MomentumDialog.Picker, restored.dialog)
        assertEquals(listOf(RENT.id), assertNotNull(restored.picker).selected)
        val adjust = assertNotNull(restored.adjust)
        assertTrue(adjust.custom)
        assertEquals("3500", adjust.text)
    }

    @Test
    fun `the tag picker adds and removes left-out tags and offers no transfer tags`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.openPicker()
        advanceUntilIdle()
        assertEquals(MomentumDialog.Picker, viewModel.state.value.dialog)
        assertFalse(viewModel.state.value.groups.flatMap { it.tags }.any { it.isTransfer })
        assertEquals(listOf("Shopping", "Bills"), viewModel.state.value.groups.take(2).map { it.category })

        viewModel.pickerToggle(RENT.id)
        viewModel.confirmPicker()
        advanceUntilIdle()
        assertEquals(MomentumDialog.Adjust, viewModel.state.value.dialog)
        assertEquals(listOf(RENT), assertNotNull(viewModel.state.value.adjust).excluded)
        assertEquals(MomentumOptions(null, listOf(RENT.id)), momentum.calls.last().options)

        viewModel.openPicker()
        viewModel.pickerToggle(GADGETS.id)
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertEquals(MomentumDialog.Adjust, viewModel.state.value.dialog)
        assertEquals(listOf(RENT), assertNotNull(viewModel.state.value.adjust).excluded)

        viewModel.removeExcluded(RENT.id)
        advanceUntilIdle()
        assertEquals(emptyList(), assertNotNull(viewModel.state.value.adjust).excluded)
    }

    @Test
    fun `a left-out id with no tag behind it is dropped from the options, the draft and the save`() =
        runTest(dispatcher) {
            val saved = MomentumSettings(excludedTagIds = listOf(RENT.id, GONE_TAG_ID))
            preferences.prefs.value = preferences.prefs.value.copy(momentum = saved)
            val viewModel = started()
            assertEquals(MomentumOptions(null, listOf(RENT.id)), momentum.calls.last().options)

            viewModel.openAdjust()
            viewModel.openPicker()
            advanceUntilIdle()
            assertEquals(listOf(RENT.id), assertNotNull(viewModel.state.value.picker).selected)
            viewModel.dismissDialog()
            viewModel.saveAdjust()
            advanceUntilIdle()

            assertEquals(MomentumSettings(excludedTagIds = listOf(RENT.id)), preferences.prefs.value.momentum)
        }

    @Test
    fun `a left-out tag deleted while adjust is open is not saved`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.openPicker()
        viewModel.pickerToggle(RENT.id)
        viewModel.pickerToggle(GADGETS.id)
        viewModel.confirmPicker()
        advanceUntilIdle()

        tags.items.value = MOMENTUM_TAGS - RENT
        advanceUntilIdle()
        viewModel.saveAdjust()
        advanceUntilIdle()

        assertEquals(MomentumSettings(excludedTagIds = listOf(GADGETS.id)), preferences.prefs.value.momentum)
    }

    @Test
    fun `the deep link and an unchanged draft reuse the loaded report instead of asking the store again`() =
        runTest(dispatcher) {
            val viewModel = started(adjust = true)
            assertEquals(MomentumDialog.Adjust, viewModel.state.value.dialog)
            assertEquals(MOMENTUM_EVENTS.size, assertNotNull(viewModel.state.value.adjust).count)
            assertEquals(1, momentum.calls.size)

            viewModel.dismissDialog()
            viewModel.openAdjust()
            advanceUntilIdle()
            assertEquals(1, momentum.calls.size)
        }

    @Test
    fun `typing a custom amount asks the store once the typing pauses`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.setCustom(true)
        advanceUntilIdle()
        val before = momentum.calls.size

        for (text in listOf("3", "35", "350", "3500")) {
            viewModel.setAmount(text)
            advanceTimeBy(TYPING_GAP_MILLIS)
        }
        advanceUntilIdle()

        assertEquals(listOf(MomentumOptions(350_000L, emptyList())), momentum.calls.drop(before).map { it.options })
        assertEquals(MOMENTUM_EVENTS.size, assertNotNull(viewModel.state.value.adjust).count)
    }

    @Test
    fun `done is on without waiting for the preview, in Auto and for a valid custom amount`() = runTest(dispatcher) {
        preferences.prefs.value =
            preferences.prefs.value.copy(momentum = MomentumSettings(excludedTagIds = listOf(RENT.id)))
        val viewModel = started()
        momentum.silent = true
        viewModel.openAdjust()
        viewModel.removeExcluded(RENT.id)
        advanceUntilIdle()
        val auto = assertNotNull(viewModel.state.value.adjust)
        assertNull(auto.count)
        assertTrue(auto.canSave)

        viewModel.setCustom(true)
        viewModel.setAmount("4500")
        advanceUntilIdle()
        val custom = assertNotNull(viewModel.state.value.adjust)
        assertFalse(custom.invalid)
        assertNull(custom.count)
        assertTrue(custom.canSave)
    }

    @Test
    fun `adjust in the error state keeps no hidden draft that would pop open after retry`() = runTest(dispatcher) {
        momentum.failure.failing = true
        val viewModel = started()
        viewModel.openAdjust()
        advanceUntilIdle()

        momentum.failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.state.value.adjust)
    }

    @Test
    fun `changing the period closes an open purchase so it never reopens on the way back`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEvent(503L)
        advanceUntilIdle()

        viewModel.setRange(InsightsRange.ThreeMonths)
        viewModel.setRange(InsightsRange.All)
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)

        viewModel.openEvent(503L)
        viewModel.setCustomRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"))
        viewModel.setRange(InsightsRange.All)
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a custom amount that is not a number, too large or not above zero has its own error code`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.openAdjust()
            viewModel.setCustom(true)
            val cases =
                listOf(
                    "abc" to ErrorCode.AmountInvalid,
                    TOO_LARGE_TEXT to ErrorCode.AmountTooLarge,
                    "0" to ErrorCode.AmountNotPositive,
                    "" to ErrorCode.AmountNotPositive,
                    "2500" to null,
                )
            for ((text, code) in cases) {
                viewModel.setAmount(text)
                advanceUntilIdle()
                val adjust = assertNotNull(viewModel.state.value.adjust)
                assertEquals(code, adjust.error, text)
                assertEquals(code != null, adjust.invalid, text)
            }
        }

    @Test
    fun `a refused save reports its code and keeps the sheet open`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setMomentumSettings(settings: MomentumSettings): Unit =
                    throw DomainError.Storage(SYNTHETIC_REFUSAL)
            }
        val viewModel = started(prefs = refusing)
        viewModel.openAdjust()
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.saveAdjust()
            advanceUntilIdle()
            assertEquals(MomentumEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(MomentumDialog.Adjust, viewModel.state.value.dialog)
    }
}
