package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.income.IncomeRepositoryImpl
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.IncomeSteps
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val MALFORMED_EVENT = "stored_value_malformed"
private const val BROKEN_JSON = "{not json"
private const val RESET_EVENT = "stored_value_reset"

private val BROKEN_VALUES =
    mapOf(
        PreferenceKeys.THEME_MODE to "neon",
        PreferenceKeys.THEME_PRESET to "plaid",
        PreferenceKeys.PURE_BLACK to "yes",
        PreferenceKeys.DYNAMIC_COLOR to "true",
        PreferenceKeys.SHOW_TRANSACTION_IDS to "2",
        PreferenceKeys.MODIFIABLE_TAG_IDS to "",
        PreferenceKeys.HOME_START_PAGE to "attic",
        PreferenceKeys.HOME_LAST_PAGE to "attic",
        PreferenceKeys.HISTORY_START_PAGE to "cellar",
        PreferenceKeys.HISTORY_LAST_PAGE to "cellar",
        PreferenceKeys.DASHBOARD_FILTER to BROKEN_JSON,
        PreferenceKeys.BREAKDOWN_GROUP to "merchant",
        PreferenceKeys.INSIGHTS_PERIOD to BROKEN_JSON,
        PreferenceKeys.CATEGORIES to BROKEN_JSON,
        PreferenceKeys.TAG_ORDER to BROKEN_JSON,
        PreferenceKeys.INCOME to BROKEN_JSON,
        PreferenceKeys.ONLINE_RATES to "on",
        PreferenceKeys.ADD_SHEET_CURRENCIES to BROKEN_JSON,
        PreferenceKeys.UNUSUAL_DAY_FACTOR to "-2",
        PreferenceKeys.UNUSUAL_DAY_MAX to "many",
        PreferenceKeys.WEEK_START to "friday",
        PreferenceKeys.MOST_USED_TAGS to "0",
        PreferenceKeys.SWIPE_DELETE to "up",
        PreferenceKeys.INSIGHTS_MONTHLY_RANGE to "forever",
        PreferenceKeys.TAG_ICONS to BROKEN_JSON,
        PreferenceKeys.ROW_STYLE to "stacked",
        PreferenceKeys.TAG_ICONS_MODE to "squares",
        PreferenceKeys.EMPTY_NOTE_MODE to "loud",
        PreferenceKeys.HISTORY_GROUP to "year",
        PreferenceKeys.HEADER_TAP_FILTER to "maybe",
        PreferenceKeys.REPEAT_LABEL to "merchant",
        PreferenceKeys.CHART_SELECT_MODE to "single",
        PreferenceKeys.RECENT_COLORS to BROKEN_JSON,
    )

class MalformedValuesTest {
    private fun TestScope.preferences(store: FakeStore, log: RecordingLog) =
        PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), log = log))

    @Test
    fun `malformed stored values read as before and log their key once without the value`() = runTest {
        val store = FakeStore().apply { appState.putAll(BROKEN_VALUES) }
        val log = RecordingLog()
        val repository = preferences(store, log)

        assertEquals(Preferences(onlineRates = false, headerTapFilter = false), repository.preferences().first())
        repository.preferences().first()

        val logged = log.named(MALFORMED_EVENT)
        assertEquals(BROKEN_VALUES.keys.sorted(), logged.map { it.fields["key"] }.sortedBy { it.toString() })
        assertTrue(logged.all { it.fields.keys == setOf("key") })
        assertEquals(BROKEN_VALUES, store.appState)
    }

    @Test
    fun `a value that is fixed and then breaks again is logged again`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.THEME_MODE] = "neon" }
        val log = RecordingLog()
        val repository = preferences(store, log)

        repository.preferences().first()
        repository.setThemeMode(ThemeMode.Dark)
        repository.preferences().first()
        store.appState[PreferenceKeys.THEME_MODE] = "plaid"
        repository.preferences().first()

        assertEquals(
            listOf<Any?>(PreferenceKeys.THEME_MODE, PreferenceKeys.THEME_MODE),
            log.named(MALFORMED_EVENT).map { it.fields["key"] },
        )
    }

    @Test
    fun `a value that breaks again right after a reset is logged again`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.TAG_ICONS] = BROKEN_JSON }
        val log = RecordingLog()
        val repository = preferences(store, log)
        repository.preferences().first()

        repository.resetTagIcons()
        store.appState[PreferenceKeys.TAG_ICONS] = "[1,2]"
        repository.preferences().first()

        assertEquals(
            listOf<Any?>(PreferenceKeys.TAG_ICONS, PreferenceKeys.TAG_ICONS),
            log.named(MALFORMED_EVENT).map { it.fields["key"] },
        )
    }

    @Test
    fun `broken shapes inside valid JSON are malformed too`() {
        val raw =
            mapOf(
                PreferenceKeys.CATEGORIES to "[1,2]",
                PreferenceKeys.TAG_ORDER to """["3"]""",
                PreferenceKeys.INCOME to """{"before":{"a":1}}""",
                PreferenceKeys.INSIGHTS_PERIOD to """{"range":"custom","from":"2026-13-01","to":""}""",
                PreferenceKeys.DASHBOARD_FILTER to """{"groupBy":"merchant"}""",
                PreferenceKeys.TAG_ICONS to """{"3":"coffee","x":"cafe"}""",
                PreferenceKeys.ADD_SHEET_CURRENCIES to "[1]",
                PreferenceKeys.RECENT_COLORS to """["#GGGGGG"]""",
            )

        assertEquals(raw.keys, PreferenceCodec.malformedKeys(raw))
    }

    @Test
    fun `well formed and legacy values are not malformed`() {
        val raw =
            mapOf(
                PreferenceKeys.HOME_START_PAGE to PreferenceCodec.LAST_VIEWED,
                PreferenceKeys.HISTORY_START_PAGE to PreferenceCodec.LAST_VIEWED,
                PreferenceKeys.HISTORY_GROUP to "day",
                PreferenceKeys.INCOME to """{"before":25000,"now":"30000"}""",
                PreferenceKeys.CATEGORIES to "[]",
                PreferenceKeys.DASHBOARD_FILTER to """{"preset":"30d","from":"","to":""}""",
                PreferenceKeys.INSIGHTS_PERIOD to """{"range":"all","from":"","to":""}""",
                PreferenceKeys.TAG_ICONS to """{"3":"coffee","12":"local_cafe"}""",
                PreferenceKeys.RECENT_COLORS to """["#FF9500"]""",
                PreferenceKeys.TAG_ORDER to "[3,1]",
                PreferenceKeys.PURE_BLACK to "0",
                PreferenceKeys.UNUSUAL_DAY_FACTOR to "1.5",
                PreferenceKeys.EMPTY_NOTE_TEXT to "",
                PreferenceKeys.MAIN_CURRENCY to "anything",
                "unrelated" to BROKEN_JSON,
            )

        assertEquals(emptySet(), PreferenceCodec.malformedKeys(raw))
    }

    @Test
    fun `a tag icon merge refuses a value it cannot parse and leaves the bytes alone`() = runTest {
        listOf(BROKEN_JSON, "[1,2]", "\"coffee\"").forEach { broken ->
            val store = FakeStore().apply { appState[PreferenceKeys.TAG_ICONS] = broken }
            val repository = preferences(store, RecordingLog())

            assertFailsWith<DomainError.Storage> { repository.setTagIcon(3, "coffee") }
            assertFailsWith<DomainError.Storage> { repository.setTagIcon(3, null) }
            assertEquals(broken, store.appState[PreferenceKeys.TAG_ICONS])
        }
    }

    @Test
    fun `a refused merge is a malformed stored value, so the screens can offer a reset`() = runTest {
        val store =
            FakeStore().apply {
                appState[PreferenceKeys.TAG_ICONS] = BROKEN_JSON
                appState[PreferenceKeys.DASHBOARD_FILTER] = BROKEN_JSON
            }
        val repository = preferences(store, RecordingLog())

        assertFailsWith<DomainError.StoredValueMalformed> { repository.setTagIcon(3, "coffee") }
        assertFailsWith<DomainError.StoredValueMalformed> { repository.setInsightsGroupBy(GroupBy.Tag) }
    }

    @Test
    fun `a tag icon merge keeps entries it does not understand`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.TAG_ICONS] = """{"3":"coffee","x":"cafe"}""" }
        val repository = preferences(store, RecordingLog())

        repository.setTagIcon(12, "tea")

        assertEquals("""{"3":"coffee","12":"tea","x":"cafe"}""", store.appState[PreferenceKeys.TAG_ICONS])
    }

    @Test
    fun `a group by merge refuses a filter it cannot parse and leaves the bytes alone`() = runTest {
        listOf(BROKEN_JSON, "[]").forEach { broken ->
            val store = FakeStore().apply { appState[PreferenceKeys.DASHBOARD_FILTER] = broken }
            val repository = preferences(store, RecordingLog())

            assertFailsWith<DomainError.Storage> { repository.setInsightsGroupBy(GroupBy.Tag) }
            assertEquals(broken, store.appState[PreferenceKeys.DASHBOARD_FILTER])
            assertFailsWith<DomainError.Storage> { PreferenceCodec.withGroupBy(broken, GroupBy.Tag) }
        }
    }

    @Test
    fun `an explicit tag icon reset clears a refused value so the next merge lands`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.TAG_ICONS] = BROKEN_JSON }
        val log = RecordingLog()
        val repository = preferences(store, log)
        assertFailsWith<DomainError.Storage> { repository.setTagIcon(3, "coffee") }

        repository.resetTagIcons()

        assertEquals("{}", store.appState[PreferenceKeys.TAG_ICONS])
        repository.setTagIcon(3, "coffee")
        assertEquals("""{"3":"coffee"}""", store.appState[PreferenceKeys.TAG_ICONS])
        assertEquals(
            listOf(mapOf<String, Any?>("key" to PreferenceKeys.TAG_ICONS)),
            log.named(RESET_EVENT).map { it.fields },
        )
    }

    @Test
    fun `an explicit insights filter reset clears a refused value so the next merge lands`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.DASHBOARD_FILTER] = "[]" }
        val log = RecordingLog()
        val repository = preferences(store, log)
        assertFailsWith<DomainError.Storage> { repository.setInsightsGroupBy(GroupBy.Category) }

        repository.resetInsightsFilter()

        assertEquals("""{"preset":"all","from":"","to":""}""", store.appState[PreferenceKeys.DASHBOARD_FILTER])
        repository.setInsightsGroupBy(GroupBy.Category)
        assertEquals(
            """{"preset":"all","from":"","to":"","groupBy":"category"}""",
            store.appState[PreferenceKeys.DASHBOARD_FILTER],
        )
        assertEquals(
            listOf(mapOf<String, Any?>("key" to PreferenceKeys.DASHBOARD_FILTER)),
            log.named(RESET_EVENT).map { it.fields },
        )
    }

    @Test
    fun `malformed income steps read as no steps and log their key once`() = runTest {
        listOf(BROKEN_JSON, """[{"from":"2024-13","amountMinor":1}]""").forEach { broken ->
            val store = FakeStore().apply { appState[PreferenceKeys.INCOME_STEPS] = broken }
            val log = RecordingLog()
            val repository = IncomeRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), log = log))

            assertEquals(IncomeSteps(saved = true), repository.incomeSteps().first())
            repository.incomeSteps().first()

            assertEquals(
                listOf<Any?>(PreferenceKeys.INCOME_STEPS),
                log.named(MALFORMED_EVENT).map { it.fields["key"] },
                broken,
            )
        }
    }
}
