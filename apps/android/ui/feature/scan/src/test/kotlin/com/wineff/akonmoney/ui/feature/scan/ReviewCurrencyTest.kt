package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanCurrencySource
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyChoice
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyChoiceKind
import com.wineff.akonmoney.ui.feature.scan.review.ReviewDialog
import com.wineff.akonmoney.ui.feature.scan.review.ReviewEvent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewMessage
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import com.wineff.akonmoney.ui.feature.scan.review.RowConversion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val MANILA = ZoneId.of("Asia/Manila")
private val ENTRY_CLOCK = Clock.fixed(Instant.parse("2026-12-30T01:23:45Z"), MANILA)
private val NETFLIX_EXACT = ExchangeRate("58.0374", RateOrigin.Manual, RECEIPT_DATE)

private class MovingClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = MANILA

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

private fun foreign(
    name: String,
    minor: Long,
    code: String,
    source: ScanCurrencySource = ScanCurrencySource.Line,
    main: Long? = null,
    exactRate: String? = null,
): ScanRow = row(name, minor).copy(
    currencyCode = code,
    currencySource = source,
    mainAmountMinor = main,
    exactRate = exactRate,
)

class ReviewCurrencyTest {
    private val dispatcher = StandardTestDispatcher()
    private val scans = FakeScans()
    private val currency = FakeCurrency()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.loaded(
        rows: List<ScanRow>,
        time: LocalTime? = null,
        clock: Clock = ENTRY_CLOCK,
    ): ReviewViewModel {
        scans.parse = receipt(rows, total = null).copy(time = time)
        val session = ScanSession(FakeImages(), scans, FakeSettings(), { "PHP" }, QuietNotifications, this) { 0L }
        session.start("/cache/scan/capture-1.jpg", ScanCrop.Full)
        advanceUntilIdle()
        val viewModel =
            ReviewViewModel(
                SavedStateHandle(),
                session,
                scans,
                FakeSettings(),
                fakeTags(),
                fakePreferences(),
                currency,
                clock,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private suspend fun TestScope.editedInEditExpense(
        viewModel: ReviewViewModel,
        change: (ExpenseSeed) -> ExpenseSeed,
        amountMinor: Long,
        rate: ExchangeRate? = null,
    ) {
        viewModel.events.test {
            viewModel.editRow(1)
            val route = assertIs<Route.NewExpenseForm>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
            viewModel.onDraftResult(DraftResult(requireNotNull(route.target), change(route.seed), amountMinor, rate))
            assertEquals(ReviewEvent.Message(ReviewMessage.RowUpdated), awaitItem())
        }
        advanceUntilIdle()
    }

    private fun netflixExact() = listOf(foreign("Netflix", 1_549, "USD", main = 89_900, exactRate = "58.0374"))

    @Test
    fun `an amount edited in edit expense drops the screenshot's exact main amount`() = runTest(dispatcher) {
        val viewModel = loaded(netflixExact())
        editedInEditExpense(viewModel, { it.copy(expression = "15.94") }, 1_594)
        assertEquals(RowConversion.AtRate("₱926.91", RECEIPT_DATE), viewModel.state.value.rows.single().conversion)
        viewModel.save()
        advanceUntilIdle()
        val draft = scans.saved.single().single()
        assertEquals(DraftAmount.Minor(1_594), draft.amount)
        assertEquals(ExchangeRate("58.15", RateOrigin.Ecb, RECEIPT_DATE), draft.rate)
    }

    @Test
    fun `a currency changed in edit expense saves at that currency's rate, never the old exact rate`() =
        runTest(dispatcher) {
            val viewModel = loaded(netflixExact())
            val euro = ExchangeRate("63.10", RateOrigin.Ecb, RECEIPT_DATE)
            editedInEditExpense(viewModel, { it.copy(currencyCode = "EUR") }, 1_549, euro)
            assertEquals(RowConversion.AtRate("₱977.42", RECEIPT_DATE), viewModel.state.value.rows.single().conversion)
            viewModel.save()
            advanceUntilIdle()
            val draft = scans.saved.single().single()
            assertEquals("EUR", draft.currencyCode)
            assertEquals(euro, draft.rate)
        }

    @Test
    fun `a rate set in edit expense wins over the exact rate`() = runTest(dispatcher) {
        val viewModel = loaded(netflixExact())
        val manual = ExchangeRate("60", RateOrigin.Manual, RECEIPT_DATE)
        editedInEditExpense(viewModel, { it }, 1_549, manual)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(manual, scans.saved.single().single().rate)
    }

    @Test
    fun `a note-only edit keeps the exact main amount although the editor returns the day's rate`() =
        runTest(dispatcher) {
            val viewModel = loaded(netflixExact())
            val dayRate = ExchangeRate("58.15", RateOrigin.Ecb, RECEIPT_DATE)
            editedInEditExpense(viewModel, { it.copy(note = "Netflix family") }, 1_549, dayRate)
            assertEquals(RowConversion.Exact("₱899.00"), viewModel.state.value.rows.single().conversion)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(NETFLIX_EXACT, scans.saved.single().single().rate)
        }

    @Test
    fun `an unmarked main side is kept as exact when the day's rate agrees`() = runTest(dispatcher) {
        val candidate = netflixExact().single().copy(mainAmountCandidate = true)
        val viewModel = loaded(listOf(candidate))
        assertEquals(RowConversion.Exact("₱899.00"), viewModel.state.value.rows.single().conversion)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(NETFLIX_EXACT, scans.saved.single().single().rate)
    }

    @Test
    fun `an unmarked main side the day's rate contradicts is dropped`() = runTest(dispatcher) {
        val pasta = foreign("Pasta", 1_200, "EUR", main = 1_320, exactRate = "1.1").copy(mainAmountCandidate = true)
        val viewModel = loaded(listOf(pasta))
        assertEquals(RowConversion.AtRate("₱757.20", RECEIPT_DATE), viewModel.state.value.rows.single().conversion)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(ExchangeRate("63.10", RateOrigin.Ecb, RECEIPT_DATE), scans.saved.single().single().rate)
    }

    @Test
    fun `an unmarked main side without any rate to check it is dropped`() = runTest(dispatcher) {
        currency.rates = emptyMap()
        val pasta = foreign("Pasta", 1_200, "EUR", main = 1_320, exactRate = "1.1").copy(mainAmountCandidate = true)
        val viewModel = loaded(listOf(pasta))
        assertEquals(RowConversion.NoRate("EUR"), viewModel.state.value.rows.single().conversion)
        assertNull(viewModel.state.value.mainTotalText)
    }

    @Test
    fun `a row opened in edit expense is still saved at the time the review is saved`() = runTest(dispatcher) {
        val clock = MovingClock(Instant.parse("2026-12-30T01:23:45Z"))
        val viewModel = loaded(listOf(row("Chicken Adobo", 39_000)), clock = clock)
        editedInEditExpense(viewModel, { it }, 39_000)
        clock.now = Instant.parse("2026-12-30T02:05:10Z")
        viewModel.save()
        advanceUntilIdle()
        assertEquals(LocalTime.of(10, 5), scans.saved.single().single().spentAt.toLocalTime())
    }

    @Test
    fun `a time set in edit expense is kept`() = runTest(dispatcher) {
        val clock = MovingClock(Instant.parse("2026-12-30T01:23:45Z"))
        val viewModel = loaded(listOf(row("Chicken Adobo", 39_000)), clock = clock)
        editedInEditExpense(viewModel, { it.copy(time = LocalTime.of(8, 0)) }, 39_000)
        clock.now = Instant.parse("2026-12-30T02:05:10Z")
        viewModel.save()
        advanceUntilIdle()
        assertEquals(LocalTime.of(8, 0), scans.saved.single().single().spentAt.toLocalTime())
    }

    @Test
    fun `confirming the offered dollar settles the amber amount and keeps its rate`() = runTest(dispatcher) {
        val viewModel = loaded(listOf(foreign("Burger", 1_250, "USD", ScanCurrencySource.Dollar)))
        assertTrue(viewModel.state.value.rows.single().unsureDollar)
        viewModel.openCurrencyMenu(1)
        advanceUntilIdle()
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        val burger = viewModel.state.value.rows.single()
        assertEquals(false, burger.unsureDollar)
        assertEquals(RowConversion.AtRate("₱726.88", RECEIPT_DATE), burger.conversion)
    }

    @Test
    fun `a currency taken from the other rows is amber with its own line and the usual menu`() = runTest(dispatcher) {
        val inherited = foreign("Teh tarik", 220, "SGD", ScanCurrencySource.Rows).copy(currencyUnsure = true)
        val viewModel = loaded(listOf(foreign("Laksa", 650, "SGD"), inherited))
        assertEquals(listOf(false, true), viewModel.state.value.rows.map { it.unsureInherited })
        assertEquals(listOf(false, false), viewModel.state.value.rows.map { it.unsureDollar })
        viewModel.openCurrencyMenu(2)
        advanceUntilIdle()
        assertEquals(CurrencyChoiceKind.Found, viewModel.state.value.currencyChoices.first().kind)
        viewModel.setCurrency("PHP")
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.rows[1].unsureInherited)
    }

    private fun mixed() = listOf(
        row("Grab", 24_500),
        foreign("Netflix", 1_549, "USD"),
        foreign("Steam", 1_200, "JPY"),
    )

    @Test
    fun `a row with a date but no printed time is saved at the time of entry in the device zone`() =
        runTest(dispatcher) {
            val viewModel = loaded(listOf(row("Chicken Adobo", 39_000)))
            viewModel.save()
            advanceUntilIdle()
            val draft = scans.saved.single().single()
            assertEquals(RECEIPT_DATE, draft.spentAt.toLocalDate())
            assertEquals(LocalTime.of(9, 23), draft.spentAt.toLocalTime())
            assertEquals(ZoneOffset.ofHours(8), draft.spentAt.offset)
        }

    @Test
    fun `each row keeps its own currency and the header sums each currency with the main total`() =
        runTest(dispatcher) {
            val state = loaded(mixed()).state.value
            assertEquals(listOf("₱245.00", "$15.49", "¥1,200"), state.rows.map { it.amountText })
            assertEquals("₱245.00 + $15.49 + ¥1,200", state.sumText)
            assertTrue(state.severalCurrencies)
            assertEquals("₱1,592.14", state.mainTotalText)
            assertNull(state.rows[0].conversion)
            assertEquals(RowConversion.AtRate("₱900.74", RECEIPT_DATE), state.rows[1].conversion)
            assertEquals(RowConversion.AtRate("₱446.40", RECEIPT_DATE), state.rows[2].conversion)
        }

    @Test
    fun `rows only in the main currency show no main total`() = runTest(dispatcher) {
        val state = loaded(listOf(row("Chicken Adobo", 39_000), row("Iced Tea", 8_500))).state.value
        assertEquals("₱475.00", state.sumText)
        assertNull(state.mainTotalText)
        assertEquals(false, state.severalCurrencies)
    }

    @Test
    fun `a printed main amount is exact and is saved with its exact rate`() = runTest(dispatcher) {
        val viewModel = loaded(listOf(foreign("Netflix", 1_549, "USD", main = 89_900, exactRate = "58.0374")))
        assertEquals(RowConversion.Exact("₱899.00"), viewModel.state.value.rows.single().conversion)
        assertEquals("₱899.00", viewModel.state.value.mainTotalText)
        viewModel.save()
        advanceUntilIdle()
        val draft = scans.saved.single().single()
        assertEquals("USD", draft.currencyCode)
        assertEquals(DraftAmount.Minor(1_549), draft.amount)
        assertEquals(ExchangeRate("58.0374", RateOrigin.Manual, RECEIPT_DATE), draft.rate)
    }

    @Test
    fun `picking the currency a row already has keeps its exact main amount`() = runTest(dispatcher) {
        val viewModel = loaded(listOf(foreign("Netflix", 1_549, "USD", main = 89_900, exactRate = "58.0374")))
        viewModel.openCurrencyMenu(1)
        advanceUntilIdle()
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        assertEquals(RowConversion.Exact("₱899.00"), viewModel.state.value.rows.single().conversion)
    }

    @Test
    fun `a foreign row is saved at the rate of its day`() = runTest(dispatcher) {
        val viewModel = loaded(mixed())
        viewModel.save()
        advanceUntilIdle()
        val drafts = scans.saved.single()
        assertNull(drafts[0].rate)
        assertEquals(ExchangeRate("58.15", RateOrigin.Ecb, RECEIPT_DATE), drafts[1].rate)
        assertEquals("JPY", drafts[2].currencyCode)
    }

    @Test
    fun `a foreign row without any rate is not saved and says which currency needs one`() = runTest(dispatcher) {
        currency.rates = emptyMap()
        val viewModel = loaded(listOf(foreign("Hotel Paris", 11_800, "EUR")))
        assertEquals(RowConversion.NoRate("EUR"), viewModel.state.value.rows.single().conversion)
        assertNull(viewModel.state.value.mainTotalText)
        viewModel.events.test {
            viewModel.save()
            assertEquals(ReviewEvent.Error(ErrorCode.RateRequired("EUR")), awaitItem())
        }
        assertTrue(scans.saved.isEmpty())
    }

    @Test
    fun `the amount's menu offers the found currency, the main one and recent ones`() = runTest(dispatcher) {
        val viewModel = loaded(listOf(foreign("Hotel Paris", 11_800, "EUR")))
        viewModel.openCurrencyMenu(1)
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(ReviewDialog.CurrencyMenu(1), state.dialog)
        assertEquals(
            listOf(
                CurrencyChoice("EUR", "€", CurrencyChoiceKind.Found, selected = true),
                CurrencyChoice("PHP", "₱", CurrencyChoiceKind.Main, selected = false),
                CurrencyChoice("USD", "$", CurrencyChoiceKind.Recent, selected = false),
                CurrencyChoice("JPY", "¥", CurrencyChoiceKind.Recent, selected = false),
            ),
            state.currencyChoices,
        )
        viewModel.setCurrency("PHP")
        advanceUntilIdle()
        val changed = viewModel.state.value
        assertNull(changed.dialog)
        assertEquals("₱118.00", changed.rows.single().amountText)
        assertNull(changed.rows.single().conversion)
    }

    @Test
    fun `a bare dollar is unsure, its menu lists the dollars, and picking one settles it`() = runTest(dispatcher) {
        val viewModel =
            loaded(listOf(foreign("Burger", 1_250, "USD", ScanCurrencySource.Dollar), foreign("Fries", 400, "USD")))
        assertEquals(listOf(true, false), viewModel.state.value.rows.map { it.unsureDollar })
        viewModel.openCurrencyMenu(1)
        advanceUntilIdle()
        assertEquals(
            listOf(
                CurrencyChoice("USD", "$", CurrencyChoiceKind.MostUsedDollar, selected = true),
                CurrencyChoice("SGD", "S$", CurrencyChoiceKind.Dollar, selected = false),
                CurrencyChoice("AUD", "A$", CurrencyChoiceKind.Dollar, selected = false),
                CurrencyChoice("HKD", "HK$", CurrencyChoiceKind.Dollar, selected = false),
            ),
            viewModel.state.value.currencyChoices,
        )
        viewModel.setCurrency("SGD")
        advanceUntilIdle()
        val burger = viewModel.state.value.rows.first()
        assertEquals("S$12.50", burger.amountText)
        assertEquals(false, burger.unsureDollar)
        viewModel.openCurrencyMenu(1)
        advanceUntilIdle()
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.rows.first().unsureDollar, "a dollar the owner picked stays picked")
    }

    @Test
    fun `all currencies opens the full list for the rows of the menu`() = runTest(dispatcher) {
        val viewModel = loaded(mixed())
        viewModel.openCurrencyMenu(3)
        advanceUntilIdle()
        viewModel.openAllCurrencies()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(ReviewDialog.AllCurrencies(listOf(3L)), state.dialog)
        assertEquals(ALL_CURRENCIES.map { it.code }, state.allCurrencies.map { it.code })
        assertEquals(listOf("JPY"), state.allCurrencies.filter { it.selected }.map { it.code })
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        assertEquals("$1,200.00", viewModel.state.value.rows[2].amountText, "the printed number keeps its value")
    }

    @Test
    fun `long press selection sets one currency on every selected row`() = runTest(dispatcher) {
        val viewModel = loaded(mixed())
        viewModel.startSelection(1)
        viewModel.toggleSelection(2)
        viewModel.openCurrencyForSelection()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(ReviewDialog.SelectionCurrency(listOf(1L, 2L)), state.dialog)
        assertEquals(
            listOf("PHP", "USD", "EUR", "JPY"),
            state.currencyChoices.map { it.code },
        )
        assertEquals(CurrencyChoiceKind.Main, state.currencyChoices.first().kind)
        viewModel.events.test {
            viewModel.setCurrency("SGD")
            assertEquals(ReviewEvent.Message(ReviewMessage.CurrencySet, 2), awaitItem())
        }
        advanceUntilIdle()
        val after = viewModel.state.value
        assertEquals(listOf("S$245.00", "S$15.49", "¥1,200"), after.rows.map { it.amountText })
        assertEquals(false, after.selecting)
        assertIs<RowConversion.AtRate>(after.rows.first().conversion)
    }
}
