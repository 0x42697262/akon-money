package com.wineff.akonmoney.data

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.rates.FetchedRate
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.AmountRange
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.report.GroupBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val DB_NAME = "data-layer-test.db"
private const val FIXTURE_ASSET = "fixtures/synthetic-v6.db"
private const val FIXTURE_EXPENSES = 2_169L
private const val FIXTURE_APP_STATE_ROWS = 6
private const val DAILY_FOOD = 0L
private const val RENAMED_CATEGORY = "Meals"
private const val OTHER_TAG = 3L
private const val LUNCH_MINOR = 18_900L
private const val SMALL_MINOR = 5_000L
private const val BIG_MINOR = 250_000L
private const val USD_MINOR = 2_000L
private const val USD_IN_PHP_MINOR = 127_626L
private val MANILA: ZoneId = ZoneId.of("Asia/Manila")
private val FRIDAY: LocalDate = LocalDate.parse("2026-11-13")
private val LUNCH_AT: OffsetDateTime = OffsetDateTime.parse("2026-11-13T12:20:00+08:00")

@RunWith(AndroidJUnit4::class)
class DataLayerTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-15T04:00:00Z"), MANILA)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = mutableListOf<DataLayer>()
    private val scratch = mutableListOf<File>()

    @Before
    fun freshDatabase() {
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun cleanUp() {
        opened.forEach { it.close() }
        scope.cancel()
        context.deleteDatabase(DB_NAME)
        scratch.forEach { it.delete() }
    }

    private fun layer(rateSource: RateSource = RateSource { _, _, _ -> throw DomainError.Network("offline") }) =
        DataLayer(context, scope, rateSource, Dispatchers.IO, clock, DB_NAME).also { opened += it }

    private fun scratchFile(name: String): File = File(context.cacheDir, name).also {
        it.delete()
    }.also { scratch += it }

    private fun lunch(amount: DraftAmount = DraftAmount.Expression("120+69")) =
        ExpenseDraft(amount, "Jollibee", LUNCH_AT, listOf(DAILY_FOOD))

    @Test
    fun createListDeleteAndUndo() = runTest {
        val data = layer()
        val created = data.expenses.create(lunch())
        assertEquals(LUNCH_MINOR, created.amountMinor)
        assertEquals("2026-11-13T12:20:00+08:00", created.spentAt)
        assertEquals(1L, data.expenses.expenses(ExpenseQuery()).first().total)

        val deleted = data.expenses.delete(created.id)
        assertEquals(0L, data.expenses.expenses(ExpenseQuery()).first().total)

        val restored = data.expenses.restore(deleted)
        assertNotEquals(created.id, restored.id)
        assertEquals(
            listOf(created.amountMinor, created.notes, created.spentAt, created.tags),
            listOf(restored.amountMinor, restored.notes, restored.spentAt, restored.tags),
        )
        assertEquals(1L, data.expenses.expenses(ExpenseQuery()).first().total)
    }

    @Test
    fun firstSpentOnIsTheOldestExpenseDateOrNothing() = runTest {
        val data = layer()
        assertEquals(null, data.reports.firstSpentOn().first())
        data.expenses.create(lunch())
        data.expenses.create(ExpenseDraft(DraftAmount.Minor(SMALL_MINOR), "Old", LUNCH_AT.minusDays(40), emptyList()))
        assertEquals(FRIDAY.minusDays(40), data.reports.firstSpentOn().first())
    }

    @Test
    fun tagUsageCountsAndCategoryRenameGoThroughTheStore() = runTest {
        val data = layer()
        data.expenses.create(lunch(DraftAmount.Minor(SMALL_MINOR)))
        data.expenses.create(lunch(DraftAmount.Minor(BIG_MINOR)))
        val usage = data.tags.usage().first()
        assertEquals(2L, usage[DAILY_FOOD])
        assertEquals(0L, usage[OTHER_TAG])

        val food = data.tags.tags().first().first { it.id == DAILY_FOOD }.category
        val moved = data.tags.renameCategory(food, RENAMED_CATEGORY)
        val renamed = data.tags.tags().first().filter { it.category == RENAMED_CATEGORY }
        assertEquals(moved, renamed.size)
        assertTrue(renamed.any { it.id == DAILY_FOOD })
    }

    @Test
    fun bulkDeleteAndUndoRunInOneCallEach() = runTest {
        val data = layer()
        val first = data.expenses.create(lunch(DraftAmount.Minor(SMALL_MINOR)))
        val second = data.expenses.create(lunch(DraftAmount.Minor(BIG_MINOR)))

        val deleted = data.expenses.deleteMany(listOf(first.id, second.id))
        assertEquals(listOf(first.id, second.id), deleted.map { it.id })
        assertEquals(0L, data.expenses.expenses(ExpenseQuery()).first().total)

        val restored = data.expenses.restoreMany(deleted)
        assertEquals(listOf(SMALL_MINOR, BIG_MINOR), restored.map { it.amountMinor })
        assertEquals(listOf(first.tags, second.tags), restored.map { it.tags })
        assertEquals(2L, data.expenses.expenses(ExpenseQuery()).first().total)
    }

    @Test
    fun amountRangeAndDaySummariesFollowTheQuery() = runTest {
        val data = layer()
        data.expenses.create(lunch(DraftAmount.Minor(SMALL_MINOR)))
        data.expenses.create(lunch(DraftAmount.Minor(LUNCH_MINOR)))
        data.expenses.create(lunch(DraftAmount.Minor(BIG_MINOR)))

        val ranged = ExpenseQuery(amount = AmountRange(minMinor = LUNCH_MINOR, maxMinor = BIG_MINOR))
        assertEquals(2L, data.expenses.expenses(ranged).first().total)
        assertEquals(
            listOf(DaySummary(FRIDAY, LUNCH_MINOR + BIG_MINOR, 2, 0)),
            data.expenses.daySummaries(ranged).first(),
        )
    }

    @Test
    fun daySummariesCoverEveryRowOfTheFixture() = runTest {
        val fixture = scratchFile("summaries.db")
        InstrumentationRegistry.getInstrumentation().context.assets.open(FIXTURE_ASSET).use { input ->
            fixture.outputStream().use { input.copyTo(it) }
        }
        val data = layer()
        data.backup.restore(FileLocation.Document(Uri.fromFile(fixture).toString()))

        val summaries = data.expenses.daySummaries(ExpenseQuery()).first()

        assertEquals(FIXTURE_EXPENSES, summaries.sumOf { it.count + it.transferCount }.toLong())
    }

    @Test
    fun validationErrorsArriveAsDomainErrors() = runTest {
        val error = assertFailsWith<DomainError.Validation> { layer().expenses.create(lunch(DraftAmount.Minor(0))) }
        assertEquals("amount must be positive", error.message)
    }

    @Test
    fun retagAddsAndRemovesTags() = runTest {
        val data = layer()
        val first = data.expenses.create(lunch())
        val second = data.expenses.create(lunch(DraftAmount.Minor(LUNCH_MINOR)))

        data.expenses.retag(listOf(first.id, second.id), listOf(OTHER_TAG), listOf(DAILY_FOOD))

        listOf(first.id, second.id).forEach { id ->
            assertEquals(listOf(OTHER_TAG), data.expenses.get(id).tags.map { it.id })
        }
    }

    @Test
    fun foreignExpenseUsesTheFetchedRate() = runTest {
        val data = layer { base, symbol, _ ->
            assertEquals("USD" to "PHP", base to symbol)
            FetchedRate("63.813", FRIDAY)
        }
        val resolution = assertIs<RateResolution.Resolved>(data.currency.rateFor("USD", FRIDAY))
        assertEquals(ExchangeRate("63.813", RateOrigin.Ecb, FRIDAY), resolution.rate)

        val created =
            data.expenses.create(
                ExpenseDraft(
                    DraftAmount.Minor(USD_MINOR),
                    "Coffee",
                    LUNCH_AT,
                    listOf(DAILY_FOOD),
                    "USD",
                    resolution.rate,
                ),
            )

        assertEquals("$20.00", created.amountDisplay)
        assertEquals(USD_IN_PHP_MINOR, created.mainAmountMinor)
        assertEquals("PHP", created.mainCurrency.code)
        assertTrue(created.isForeign)

        val restored = data.expenses.restore(data.expenses.delete(created.id))
        assertEquals(USD_IN_PHP_MINOR, restored.mainAmountMinor)
        assertEquals(RateOrigin.Ecb, restored.rateSource)
    }

    @Test
    fun offlineForeignRateNeedsAManualRate() = runTest {
        val data = layer()
        assertEquals(RateResolution.NeedsManualRate(null), data.currency.rateFor("USD", FRIDAY))

        data.currency.setManualRate("USD", FRIDAY, "60")

        val cached = assertIs<RateResolution.Resolved>(data.currency.rateFor("USD", FRIDAY))
        assertEquals(RateOrigin.Manual, cached.rate.source)
    }

    @Test
    fun restoresTheSyntheticV6Fixture() = runTest {
        val fixture = scratchFile("fixture-v6.db")
        InstrumentationRegistry.getInstrumentation().context.assets.open(FIXTURE_ASSET).use { input ->
            fixture.outputStream().use { input.copyTo(it) }
        }
        val data = layer()

        data.backup.restore(FileLocation.Document(Uri.fromFile(fixture).toString()))

        assertEquals(FIXTURE_EXPENSES, data.backup.stats().first().expenseCount)
        val entries = data.preferences.entries().first()
        assertEquals(FIXTURE_APP_STATE_ROWS, entries.size)
        val preferences = data.preferences.preferences().first()
        assertEquals(true, preferences.showTransactionIds)
        assertEquals(Income("45000", "52000"), preferences.income)
        assertEquals("Travel", preferences.categories.last())
        assertTrue(cacheHasNoTempFiles())
    }

    @Test
    fun snapshotRoundTripsThroughADocument() = runTest {
        val data = layer()
        data.expenses.create(lunch())
        val snapshot = scratchFile("snapshot.db")

        val size = data.backup.snapshot(FileLocation.Document(Uri.fromFile(snapshot).toString()))

        assertEquals(snapshot.length(), size)
        data.backup.validate(FileLocation.Path(snapshot.path))
        assertTrue(cacheHasNoTempFiles())
    }

    @Test
    fun csvExportImportRoundTrip() = runTest {
        val data = layer()
        data.expenses.create(lunch())
        data.expenses.create(lunch(DraftAmount.Minor(LUNCH_MINOR)))
        val columns = data.backup.defaultCsvColumns()

        val bytes = data.backup.exportCsv(columns)
        assertEquals(2, data.backup.importCsv(bytes).imported)

        val file = scratchFile("export.csv")
        data.backup.exportCsv(columns, FileLocation.Path(file.path))
        assertEquals(4, data.backup.importCsv(FileLocation.Document(Uri.fromFile(file).toString())).imported)
        assertEquals(8L, data.expenses.expenses(ExpenseQuery()).first().total)
    }

    @Test
    fun preferencesRoundTripAsExactStrings() = runTest {
        val data = layer()
        with(data.preferences) {
            setThemeMode(ThemeMode.Dark)
            setThemePreset(ThemePreset.Nord)
            setPureBlack(true)
            setDynamicColor(true)
            setHomeStartPage(HomePage.Breakdown)
            setHistoryStartPage(HistoryPage.Months)
            setInsightsGroupBy(GroupBy.Tag)
            setShowTransactionIds(true)
            setModifiableTagIds(false)
            setCategories(listOf("Food", "Bills"))
            setIncome(Income("1000", "1200"))
            setOnlineRates(false)
        }

        val preferences = data.preferences.preferences().first()
        assertEquals(ThemeMode.Dark, preferences.themeMode)
        assertEquals(ThemePreset.Nord, preferences.themePreset)
        assertEquals(HomePage.Breakdown, preferences.homeStartPage)
        assertEquals(HistoryPage.Months, preferences.historyStartPage)
        assertEquals(GroupBy.Tag, preferences.insightsGroupBy)
        assertEquals(
            listOf(true, true, true, false, false),
            listOf(
                preferences.pureBlack,
                preferences.dynamicColor,
                preferences.showTransactionIds,
                preferences.modifiableTagIds,
                preferences.onlineRates,
            ),
        )

        val raw = data.preferences.entries().first().associate { it.key to it.value }
        assertEquals("1", raw[PreferenceKeys.SHOW_TRANSACTION_IDS])
        assertEquals("0", raw[PreferenceKeys.MODIFIABLE_TAG_IDS])
        assertEquals("""["Food","Bills"]""", raw[PreferenceKeys.CATEGORIES])
        assertEquals("""{"before":"1000","now":"1200"}""", raw[PreferenceKeys.INCOME])
        assertEquals("""{"preset":"all","from":"","to":"","groupBy":"tag"}""", raw[PreferenceKeys.DASHBOARD_FILTER])
    }

    private fun cacheHasNoTempFiles(): Boolean =
        context.cacheDir.listFiles().orEmpty().none { it.name.startsWith(DataConstants.TEMP_FILE_PREFIX) }
}
