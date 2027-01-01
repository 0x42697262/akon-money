package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportFilter
import com.wineff.akonmoney.domain.model.CsvExportRequest
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvPresets
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.repository.CsvExportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-15T04:00:00Z"), ZoneOffset.UTC)
private val FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
private val SAVINGS = Tag(3, "Savings", "#7E57C2", "Banking", true)
private val NOVEMBER = CsvExportFilter(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
private const val SHARE_URI = "content://com.wineff.akonmoney.csv-share/csv/akon-money-2026-11-15.csv"

private class FakeCsvExportRepository : CsvExportRepository {
    val summaries = mutableListOf<CsvExportRequest>()
    val exported = mutableListOf<Pair<CsvExportRequest, FileLocation>>()
    val shared = mutableListOf<Pair<CsvExportRequest, String>>()
    val saved = MutableStateFlow<List<CsvPreset>>(emptyList())
    var failure: DomainError? = null

    override suspend fun defaultHeaders(columns: List<CsvColumn>): List<String> =
        columns.map { if (it.mainAmountDivided) "main_amount" else it.key.name.lowercase() }

    override suspend fun summary(request: CsvExportRequest): CsvExportSummary {
        summaries += request
        failure?.let { throw it }
        return CsvExportSummary("spent_at\n2026/11/14", 12, 480, listOf("PHP", "USD"))
    }

    override suspend fun export(request: CsvExportRequest, target: FileLocation): Int {
        exported += request to target
        return 480
    }

    override suspend fun share(request: CsvExportRequest, fileName: String): String {
        shared += request to fileName
        return SHARE_URI
    }

    var loaded = true

    override fun presets(): Flow<List<CsvPreset>> = if (loaded) saved else MutableSharedFlow()

    override suspend fun savePreset(preset: CsvPreset) {
        saved.value = saved.value.filterNot { it.name == preset.name } + preset
    }

    override suspend fun deletePreset(name: String) {
        saved.value = saved.value.filterNot { it.name == name }
    }
}

private class FakeTags : TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    override fun tags(): Flow<List<Tag>> = flowOf(listOf(FOOD, SAVINGS))

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(emptyList())

    override fun payeeUsualWindow(): Int = 0

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = error("not used")

    override suspend fun update(id: Long, draft: TagDraft): Tag = error("not used")

    override suspend fun delete(id: Long) = Unit
}

class CsvExportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = FakeCsvExportRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): CsvExportViewModel {
        val viewModel = CsvExportViewModel(handle, repository, FakeTags(), flowOf(listOf("Food", "Banking")), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the screen opens on the spreadsheet preset for this month and asks the core for the summary`() =
        runTest(dispatcher) {
            val viewModel = started()

            val state = viewModel.state.value
            assertEquals(CsvPresetChoice.BuiltIn(CsvBuiltInPreset.Spreadsheet), state.preset)
            assertEquals(CsvRange.ThisMonth, state.range)
            assertEquals(12, state.rowCount)
            assertEquals(listOf("PHP", "USD"), state.currencies)
            assertTrue(state.canExport)
            assertEquals(
                CsvExportRequest(CsvPresets.layout(CsvBuiltInPreset.Spreadsheet).exportColumns(), NOVEMBER),
                repository.summaries.last(),
            )
        }

    @Test
    fun `a preset replaces the columns and format and any column change makes it custom`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.choosePreset(CsvBuiltInPreset.MainCurrencyOnly)
        advanceUntilIdle()
        assertEquals(
            listOf(CsvColumnKey.SpentAt, CsvColumnKey.Notes, CsvColumnKey.Tags, CsvColumnKey.MainAmountMinor),
            repository.summaries.last().columns.map { it.key },
        )

        viewModel.toggleColumn(CsvColumnKey.Tags)
        viewModel.renameColumn(CsvColumnKey.Notes, "Memo")
        viewModel.moveColumn(CsvColumnKey.MainAmountMinor, CsvColumnKey.SpentAt)
        viewModel.setSeparator(CsvSeparator.Semicolon)
        advanceUntilIdle()

        assertEquals(CsvPresetChoice.Custom, viewModel.state.value.preset)
        val request = repository.summaries.last()
        assertEquals(
            listOf(
                CsvColumn(CsvColumnKey.MainAmountMinor, "", mainAmountDivided = true),
                CsvColumn(CsvColumnKey.SpentAt, "", spentAtDateOnly = true),
                CsvColumn(CsvColumnKey.Notes, "Memo"),
            ),
            request.columns,
        )
        assertEquals(CsvSeparator.Semicolon, request.separator)
    }

    @Test
    fun `filters send only and hidden tags, the currency and each date range to the core`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.cycleTag(FOOD.id)
        viewModel.cycleTag(SAVINGS.id)
        viewModel.cycleTag(SAVINGS.id)
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        assertEquals(
            NOVEMBER.copy(includeTagIds = listOf(FOOD.id), excludeTagIds = listOf(SAVINGS.id), currencyCode = "USD"),
            repository.summaries.last().filter,
        )
        assertEquals(listOf(FOOD), viewModel.state.value.includeTags)
        assertEquals(listOf(SAVINGS), viewModel.state.value.excludeTags)

        viewModel.removeTag(SAVINGS.id)
        viewModel.setCurrency(null)
        val ranges =
            listOf(
                CsvRange.LastMonth to (LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 31)),
                CsvRange.ThisYear to (LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 31)),
                CsvRange.AllTime to (null to null),
            )
        ranges.forEach { (range, bounds) ->
            viewModel.setRange(range)
            advanceUntilIdle()
            val filter = repository.summaries.last().filter
            assertEquals(CsvExportFilter(bounds.first, bounds.second, listOf(FOOD.id)), filter, range.name)
        }
        viewModel.setCustomRange(LocalDate.of(2026, 9, 30), LocalDate.of(2026, 9, 1))
        advanceUntilIdle()
        assertEquals(LocalDate.of(2026, 9, 1), repository.summaries.last().filter.from)
        assertEquals(LocalDate.of(2026, 9, 30), repository.summaries.last().filter.to)
    }

    @Test
    fun `save writes the same request to the picked document and share returns the cached file uri`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.cycleTag(FOOD.id)
            advanceUntilIdle()

            viewModel.events.test {
                viewModel.save("content://docs/out.csv")
                assertEquals(CsvExportEvent.Saved(480), awaitItem())
                viewModel.share()
                assertEquals(CsvExportEvent.Share(SHARE_URI), awaitItem())
            }
            val request = repository.summaries.last()
            assertEquals(
                listOf<Pair<CsvExportRequest, FileLocation>>(
                    request to FileLocation.Document("content://docs/out.csv"),
                ),
                repository.exported,
            )
            assertEquals(listOf(request to "akon-money-2026-11-15.csv"), repository.shared)
        }

    @Test
    fun `a saved preset keeps the columns and format, reloads them and can be deleted`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.toggleColumn(CsvColumnKey.Tags)
        viewModel.setAmountsDivided(false)

        viewModel.events.test {
            viewModel.savePreset("  Taxes  ")
            assertEquals(CsvExportEvent.PresetSaved("Taxes"), awaitItem())
        }
        advanceUntilIdle()
        val saved = repository.saved.value.single()
        assertEquals("Taxes", saved.name)
        assertFalse(saved.layout.format.amountsDivided)
        assertFalse(CsvColumnKey.Tags in saved.layout.enabledKeys)
        assertEquals(CsvPresetChoice.Saved("Taxes"), viewModel.state.value.preset)
        assertEquals(listOf("Taxes"), viewModel.state.value.savedPresets)

        viewModel.choosePreset(CsvBuiltInPreset.Reimportable)
        viewModel.chooseSaved("Taxes")
        advanceUntilIdle()
        assertEquals(saved.layout.exportColumns(), repository.summaries.last().columns)

        viewModel.deletePreset("Taxes")
        advanceUntilIdle()
        assertEquals(emptyList(), repository.saved.value)
        assertEquals(CsvPresetChoice.Custom, viewModel.state.value.preset)
        viewModel.savePreset("   ")
        advanceUntilIdle()
        assertEquals(emptyList(), repository.saved.value)
    }

    @Test
    fun `a preset saved before the saved ones have loaded keeps them`() = runTest(dispatcher) {
        val old = CsvPreset("Old", CsvPresets.layout(CsvBuiltInPreset.Reimportable))
        repository.saved.value = listOf(old)
        repository.loaded = false
        val viewModel = started()

        viewModel.savePreset("New")
        viewModel.deletePreset("Missing")
        advanceUntilIdle()

        assertEquals(listOf("Old", "New"), repository.saved.value.map { it.name })
        assertEquals(old, repository.saved.value.first())
    }

    @Test
    fun `the default headers follow the format, so a divided main amount reads main_amount`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.choosePreset(CsvBuiltInPreset.MainCurrencyOnly)
        advanceUntilIdle()
        assertEquals("main_amount", viewModel.state.value.defaultHeaders[CsvColumnKey.MainAmountMinor])
        assertEquals(CsvColumnKey.entries.size, viewModel.state.value.defaultHeaders.size)

        viewModel.setAmountsDivided(false)
        advanceUntilIdle()
        assertEquals("mainamountminor", viewModel.state.value.defaultHeaders[CsvColumnKey.MainAmountMinor])
    }

    @Test
    fun `no chosen column asks nothing of the core and cannot export`() = runTest(dispatcher) {
        val viewModel = started()
        val asked = repository.summaries.size

        CsvPresets.layout(CsvBuiltInPreset.Spreadsheet).enabledKeys.forEach(viewModel::toggleColumn)
        advanceUntilIdle()

        assertEquals(CsvSummaryState.NoColumns, viewModel.state.value.summary)
        assertFalse(viewModel.state.value.canExport)
        assertEquals(asked, repository.summaries.size)
    }

    @Test
    fun `a failed summary shows the code once and leaves the counts unavailable`() = runTest(dispatcher) {
        repository.failure = DomainError.Validation(ErrorCode.CsvColumnsRequired, "synthetic")
        val viewModel = CsvExportViewModel(SavedStateHandle(), repository, FakeTags(), flowOf(emptyList()), CLOCK)

        viewModel.events.test {
            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()
            assertEquals(CsvExportEvent.Failed(ErrorCode.CsvColumnsRequired), awaitItem())
        }
        assertIs<CsvSummaryState.Unavailable>(viewModel.state.value.summary)
        assertFalse(viewModel.state.value.canExport)
    }

    @Test
    fun `the draft survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.choosePreset(CsvBuiltInPreset.Reimportable)
        viewModel.cycleTag(FOOD.id)
        viewModel.setRange(CsvRange.LastMonth)
        viewModel.setCurrency("USD")
        advanceUntilIdle()
        val before = viewModel.state.value

        val restored = started(handle.afterProcessDeath()).state.value

        assertEquals(before.preset, restored.preset)
        assertEquals(before.layout, restored.layout)
        assertEquals(before.range, restored.range)
        assertEquals(before.includeTags, restored.includeTags)
        assertEquals(before.currencyCode, restored.currencyCode)
    }
}
