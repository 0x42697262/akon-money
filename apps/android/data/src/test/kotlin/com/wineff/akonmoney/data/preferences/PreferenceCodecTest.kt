package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.report.GroupBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PreferenceCodecTest {
    @Test
    fun `legacy key names are kept exactly`() {
        assertEquals("akon-money.showTransactionIds", PreferenceKeys.SHOW_TRANSACTION_IDS)
        assertEquals("akon-money.modifiableTagIds", PreferenceKeys.MODIFIABLE_TAG_IDS)
        assertEquals("akon-money.categories", PreferenceKeys.CATEGORIES)
        assertEquals("akon-money:income:v1", PreferenceKeys.INCOME)
        assertEquals("akon-money:dashboard:filter:v1", PreferenceKeys.DASHBOARD_FILTER)
    }

    @Test
    fun `missing rows decode to defaults`() {
        assertEquals(Preferences(), PreferenceCodec.decode(emptyMap()))
    }

    @Test
    fun `booleans use the historical one and zero strings`() {
        assertEquals("1", PreferenceCodec.encodeBoolean(true))
        assertEquals("0", PreferenceCodec.encodeBoolean(false))
        val decoded =
            PreferenceCodec.decode(
                mapOf(
                    PreferenceKeys.SHOW_TRANSACTION_IDS to "1",
                    PreferenceKeys.MODIFIABLE_TAG_IDS to "0",
                    PreferenceKeys.ONLINE_RATES to "0",
                ),
            )
        assertEquals(true, decoded.showTransactionIds)
        assertEquals(false, decoded.modifiableTagIds)
        assertEquals(false, decoded.onlineRates)
    }

    @Test
    fun `categories encode as a compact JSON array`() {
        assertEquals(
            """["Food","Bills","Kape ☕"]""",
            PreferenceCodec.encodeCategories(listOf("Food", "Bills", "Kape ☕")),
        )
        val decoded = PreferenceCodec.decode(mapOf(PreferenceKeys.CATEGORIES to """["Bills","Food"]"""))
        assertEquals(listOf("Bills", "Food"), decoded.categories)
    }

    @Test
    fun `tag order is a compact JSON array of ids under its own versioned key`() {
        assertEquals("akon-money:tag-order:v1", PreferenceKeys.TAG_ORDER)
        assertEquals("[3,0,72]", PreferenceCodec.encodeTagOrder(listOf(3, 0, 72)))
        assertEquals(
            listOf(3L, 0, 72),
            PreferenceCodec.decode(mapOf(PreferenceKeys.TAG_ORDER to "[3,0,72,3]")).tagOrder,
        )
        listOf("nope", "{}", """["3"]""").forEach { raw ->
            assertEquals(emptyList(), PreferenceCodec.decode(mapOf(PreferenceKeys.TAG_ORDER to raw)).tagOrder, raw)
        }
    }

    @Test
    fun `malformed or empty categories fall back to the defaults`() {
        listOf("[]", "nope", """[1,2]""", """{"a":1}""").forEach { raw ->
            val decoded = PreferenceCodec.decode(mapOf(PreferenceKeys.CATEGORIES to raw))
            assertEquals(PreferenceDefaults.categories, decoded.categories, raw)
        }
    }

    @Test
    fun `income encodes like the Vue dashboard and reads numbers too`() {
        assertEquals("""{"before":"1000","now":"1500.5"}""", PreferenceCodec.encodeIncome(Income("1000", "1500.5")))
        val decoded = PreferenceCodec.decode(mapOf(PreferenceKeys.INCOME to """{"before":25000,"now":"30000"}"""))
        assertEquals(Income("25000", "30000"), decoded.income)
        assertEquals(PreferenceDefaults.income, PreferenceCodec.decode(mapOf(PreferenceKeys.INCOME to "{}")).income)
    }

    @Test
    fun `group by lives in the legacy dashboard filter and keeps its other fields`() {
        val saved = """{"preset":"30d","from":"","to":"","groupBy":"category"}"""

        assertEquals(
            GroupBy.Category,
            PreferenceCodec.decode(mapOf(PreferenceKeys.DASHBOARD_FILTER to saved)).insightsGroupBy,
        )
        assertEquals(
            """{"preset":"30d","from":"","to":"","groupBy":"tag"}""",
            PreferenceCodec.withGroupBy(saved, GroupBy.Tag),
        )
        assertEquals(
            """{"preset":"all","from":"","to":"","groupBy":"tag"}""",
            PreferenceCodec.withGroupBy(null, GroupBy.Tag),
        )
    }

    @Test
    fun `new preferences round trip through their storage values`() {
        val raw =
            mapOf(
                PreferenceKeys.THEME_MODE to PreferenceCodec.encodeThemeMode(ThemeMode.Dark),
                PreferenceKeys.THEME_PRESET to PreferenceCodec.encodeThemePreset(ThemePreset.TokyoNight),
                PreferenceKeys.PURE_BLACK to "1",
                PreferenceKeys.DYNAMIC_COLOR to "1",
                PreferenceKeys.HOME_START_PAGE to PreferenceCodec.encodeHomePage(HomePage.Calendar),
                PreferenceKeys.HISTORY_START_PAGE to PreferenceCodec.encodeHistoryPage(HistoryPage.Months),
            )
        val decoded = PreferenceCodec.decode(raw)

        assertEquals("dark", raw[PreferenceKeys.THEME_MODE])
        assertEquals("tokyo-night", raw[PreferenceKeys.THEME_PRESET])
        assertEquals(ThemeMode.Dark, decoded.themeMode)
        assertEquals(ThemePreset.TokyoNight, decoded.themePreset)
        assertEquals(true, decoded.pureBlack)
        assertEquals(true, decoded.dynamicColor)
        assertEquals(HomePage.Calendar, decoded.homeStartPage)
        assertEquals(HistoryPage.Months, decoded.historyStartPage)
    }

    @Test
    fun `setters write exact strings into app_state`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.setShowTransactionIds(true)
        repository.setModifiableTagIds(false)
        repository.setCategories(listOf("Food"))
        repository.setIncome(Income("1", "2"))
        repository.setInsightsGroupBy(GroupBy.Tag)
        repository.setTagOrder(listOf(10, 0))

        assertEquals("1", store.appState[PreferenceKeys.SHOW_TRANSACTION_IDS])
        assertEquals("0", store.appState[PreferenceKeys.MODIFIABLE_TAG_IDS])
        assertEquals("""["Food"]""", store.appState[PreferenceKeys.CATEGORIES])
        assertEquals("""{"before":"1","now":"2"}""", store.appState[PreferenceKeys.INCOME])
        assertEquals("[10,0]", store.appState[PreferenceKeys.TAG_ORDER])
        assertEquals(GroupBy.Tag, repository.preferences().first().insightsGroupBy)
        assertEquals(listOf(10L, 0), repository.preferences().first().tagOrder)
    }
}
