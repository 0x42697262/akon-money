package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.UnusualDayRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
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
    fun `the insights period round-trips through its own key`() {
        assertEquals("akon-money:insights-period:v1", PreferenceKeys.INSIGHTS_PERIOD)
        val custom = InsightsPeriod(InsightsRange.Custom, LocalDate.parse("2026-01-10"), LocalDate.parse("2026-02-20"))
        val encoded = PreferenceCodec.encodeInsightsPeriod(custom)
        assertEquals("""{"range":"custom","from":"2026-01-10","to":"2026-02-20"}""", encoded)
        assertEquals(custom, PreferenceCodec.decode(mapOf(PreferenceKeys.INSIGHTS_PERIOD to encoded)).insightsPeriod)
        val twelve = PreferenceCodec.encodeInsightsPeriod(InsightsPeriod(InsightsRange.TwelveMonths))
        assertEquals(
            InsightsPeriod(InsightsRange.TwelveMonths),
            PreferenceCodec.decode(mapOf(PreferenceKeys.INSIGHTS_PERIOD to twelve)).insightsPeriod,
        )
        assertEquals(
            InsightsPeriod(),
            PreferenceCodec.decode(mapOf(PreferenceKeys.INSIGHTS_PERIOD to "nonsense")).insightsPeriod,
        )
    }

    @Test
    fun `the all period is stored as all and every earlier value still reads the same`() {
        val all = PreferenceCodec.encodeInsightsPeriod(InsightsPeriod(InsightsRange.All))
        assertEquals("""{"range":"all","from":"","to":""}""", all)
        fun decoded(raw: String) = PreferenceCodec.decode(mapOf(PreferenceKeys.INSIGHTS_PERIOD to raw)).insightsPeriod
        assertEquals(InsightsPeriod(InsightsRange.All), decoded(all))
        assertEquals(InsightsPeriod(InsightsRange.ThisMonth), decoded("""{"range":"this-month","from":"","to":""}"""))
        assertEquals(InsightsPeriod(InsightsRange.LastMonth), decoded("""{"range":"last-month","from":"","to":""}"""))
        assertEquals(InsightsPeriod(InsightsRange.ThreeMonths), decoded("""{"range":"3-months","from":"","to":""}"""))
        assertEquals(
            InsightsPeriod(InsightsRange.TwelveMonths),
            decoded("""{"range":"12-months","from":"","to":""}"""),
        )
        assertEquals(
            InsightsPeriod(InsightsRange.Custom, LocalDate.parse("2026-01-10"), LocalDate.parse("2026-02-20")),
            decoded("""{"range":"custom","from":"2026-01-10","to":"2026-02-20"}"""),
        )
        assertEquals(InsightsPeriod(), PreferenceCodec.decode(emptyMap()).insightsPeriod)
    }

    @Test
    fun `insights monthly totals default to the last twelve months`() = runTest {
        assertEquals("akon-money:insights-monthly-range:v1", PreferenceKeys.INSIGHTS_MONTHLY_RANGE)
        fun decoded(raw: String?) =
            PreferenceCodec.decode(raw?.let { mapOf(PreferenceKeys.INSIGHTS_MONTHLY_RANGE to it) }.orEmpty())
                .insightsMonthlyRange
        assertEquals(MonthlyTotalsRange.LastTwelveMonths, decoded(null))
        assertEquals(MonthlyTotalsRange.LastTwelveMonths, decoded("last-12"))
        assertEquals(MonthlyTotalsRange.SelectedPeriod, decoded("period"))
        assertEquals(MonthlyTotalsRange.LastTwelveMonths, decoded("nonsense"))

        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setInsightsMonthlyRange(MonthlyTotalsRange.SelectedPeriod)
        assertEquals("period", store.appState[PreferenceKeys.INSIGHTS_MONTHLY_RANGE])
        repository.setInsightsMonthlyRange(MonthlyTotalsRange.LastTwelveMonths)
        assertEquals("last-12", store.appState[PreferenceKeys.INSIGHTS_MONTHLY_RANGE])
        assertEquals(MonthlyTotalsRange.LastTwelveMonths, repository.preferences().first().insightsMonthlyRange)
    }

    @Test
    fun `tag icons are a JSON object of tag id to icon name under their own key`() = runTest {
        assertEquals("akon-money:tag-icons:v1", PreferenceKeys.TAG_ICONS)
        assertEquals(
            """{"3":"coffee","12":"local_cafe"}""",
            PreferenceCodec.encodeTagIcons(mapOf(12L to "local_cafe", 3L to "coffee")),
        )
        assertEquals("{}", PreferenceCodec.encodeTagIcons(emptyMap()))
        fun decoded(raw: String?) =
            PreferenceCodec.decode(raw?.let { mapOf(PreferenceKeys.TAG_ICONS to it) }.orEmpty()).tagIcons
        assertEquals(emptyMap(), decoded(null))
        assertEquals(emptyMap(), decoded("nonsense"))
        assertEquals(emptyMap(), decoded("[1,2]"))
        assertEquals(
            mapOf(3L to "coffee"),
            decoded("""{"3":"coffee","x":"cafe","4":5,"5":"","6":null}"""),
        )

        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setTagIcon(7, null)
        assertEquals(null, store.appState[PreferenceKeys.TAG_ICONS])
        repository.setTagIcon(12, "local_cafe")
        repository.setTagIcon(3, "coffee")
        assertEquals("""{"3":"coffee","12":"local_cafe"}""", store.appState[PreferenceKeys.TAG_ICONS])
        repository.setTagIcon(12, null)
        assertEquals("""{"3":"coffee"}""", store.appState[PreferenceKeys.TAG_ICONS])
        assertEquals(mapOf(3L to "coffee"), repository.preferences().first().tagIcons)
        repository.setTagIcon(3, null)
        assertEquals("{}", store.appState[PreferenceKeys.TAG_ICONS])
    }

    @Test
    fun `swipe to delete defaults to swipe left`() = runTest {
        assertEquals("akon-money:swipe-delete:v1", PreferenceKeys.SWIPE_DELETE)
        fun decoded(raw: String?) =
            PreferenceCodec.decode(raw?.let { mapOf(PreferenceKeys.SWIPE_DELETE to it) }.orEmpty()).swipeDelete
        assertEquals(SwipeDelete.Left, decoded(null))
        assertEquals(SwipeDelete.Left, decoded("left"))
        assertEquals(SwipeDelete.Right, decoded("right"))
        assertEquals(SwipeDelete.Off, decoded("off"))
        assertEquals(SwipeDelete.Left, decoded("both"))

        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setSwipeDelete(SwipeDelete.Right)
        assertEquals("right", store.appState[PreferenceKeys.SWIPE_DELETE])
        repository.setSwipeDelete(SwipeDelete.Off)
        assertEquals("off", store.appState[PreferenceKeys.SWIPE_DELETE])
        repository.setSwipeDelete(SwipeDelete.Left)
        assertEquals("left", store.appState[PreferenceKeys.SWIPE_DELETE])
        assertEquals(SwipeDelete.Left, repository.preferences().first().swipeDelete)
    }

    @Test
    fun `row display and history grouping settings use their own versioned keys and exact strings`() = runTest {
        assertEquals("akon-money:row-style:v1", PreferenceKeys.ROW_STYLE)
        assertEquals("akon-money:tag-icons-mode:v1", PreferenceKeys.TAG_ICONS_MODE)
        assertEquals("akon-money:empty-note-mode:v1", PreferenceKeys.EMPTY_NOTE_MODE)
        assertEquals("akon-money:empty-note-text:v1", PreferenceKeys.EMPTY_NOTE_TEXT)
        assertEquals("akon-money:history-group:v1", PreferenceKeys.HISTORY_GROUP)
        assertEquals("akon-money:header-tap-filter:v1", PreferenceKeys.HEADER_TAP_FILTER)

        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val defaults = repository.preferences().first()
        assertEquals(RowStyle.TagsFirst, defaults.rowStyle)
        assertEquals(TagIconsMode.Circle, defaults.tagIconsMode)
        assertEquals(EmptyNoteMode.Default, defaults.emptyNoteMode)
        assertEquals("", defaults.emptyNoteText)
        assertEquals(HistoryGroup.None, defaults.historyGroup)
        assertEquals(true, defaults.headerTapFilter)

        repository.setRowStyle(RowStyle.NotesFirst)
        repository.setTagIconsMode(TagIconsMode.Pills)
        repository.setEmptyNoteMode(EmptyNoteMode.Custom)
        repository.setEmptyNoteText("—")
        repository.setHistoryGroup(HistoryGroup.Week)
        repository.setHeaderTapFilter(false)
        assertEquals("notes", store.appState[PreferenceKeys.ROW_STYLE])
        assertEquals("pills", store.appState[PreferenceKeys.TAG_ICONS_MODE])
        assertEquals("custom", store.appState[PreferenceKeys.EMPTY_NOTE_MODE])
        assertEquals("—", store.appState[PreferenceKeys.EMPTY_NOTE_TEXT])
        assertEquals("week", store.appState[PreferenceKeys.HISTORY_GROUP])
        assertEquals("0", store.appState[PreferenceKeys.HEADER_TAP_FILTER])
        val saved = repository.preferences().first()
        assertEquals(RowStyle.NotesFirst, saved.rowStyle)
        assertEquals(TagIconsMode.Pills, saved.tagIconsMode)
        assertEquals(EmptyNoteMode.Custom, saved.emptyNoteMode)
        assertEquals("—", saved.emptyNoteText)
        assertEquals(HistoryGroup.Week, saved.historyGroup)
        assertEquals(false, saved.headerTapFilter)

        repository.setRowStyle(RowStyle.TagsFirst)
        repository.setTagIconsMode(TagIconsMode.Both)
        repository.setEmptyNoteMode(EmptyNoteMode.Empty)
        repository.setHistoryGroup(HistoryGroup.Month)
        repository.setHeaderTapFilter(true)
        assertEquals("tags", store.appState[PreferenceKeys.ROW_STYLE])
        assertEquals("both", store.appState[PreferenceKeys.TAG_ICONS_MODE])
        assertEquals("empty", store.appState[PreferenceKeys.EMPTY_NOTE_MODE])
        assertEquals("month", store.appState[PreferenceKeys.HISTORY_GROUP])
        assertEquals("1", store.appState[PreferenceKeys.HEADER_TAP_FILTER])
        repository.setTagIconsMode(TagIconsMode.Off)
        repository.setEmptyNoteMode(EmptyNoteMode.Default)
        repository.setHistoryGroup(HistoryGroup.Day)
        assertEquals("off", store.appState[PreferenceKeys.TAG_ICONS_MODE])
        assertEquals("default", store.appState[PreferenceKeys.EMPTY_NOTE_MODE])
        assertEquals("days", store.appState[PreferenceKeys.HISTORY_GROUP])
        assertEquals(HistoryGroup.Day, repository.preferences().first().historyGroup)
        repository.setHistoryGroup(HistoryGroup.None)
        assertEquals("none", store.appState[PreferenceKeys.HISTORY_GROUP])
        assertEquals(HistoryGroup.None, repository.preferences().first().historyGroup)
    }

    @Test
    fun `the old day grouping value reads as the day-headed timeline`() {
        val decoded = PreferenceCodec.decode(mapOf(PreferenceKeys.HISTORY_GROUP to "day"))
        assertEquals(HistoryGroup.None, decoded.historyGroup)
        assertEquals(
            HistoryGroup.Week,
            PreferenceCodec.decode(mapOf(PreferenceKeys.HISTORY_GROUP to "week")).historyGroup,
        )
        assertEquals(
            HistoryGroup.Month,
            PreferenceCodec.decode(mapOf(PreferenceKeys.HISTORY_GROUP to "month")).historyGroup,
        )
    }

    @Test
    fun `unknown row display values fall back to the defaults and long custom text is cut to a note`() {
        val decoded =
            PreferenceCodec.decode(
                mapOf(
                    PreferenceKeys.ROW_STYLE to "classic",
                    PreferenceKeys.TAG_ICONS_MODE to "inside",
                    PreferenceKeys.EMPTY_NOTE_MODE to "none",
                    PreferenceKeys.EMPTY_NOTE_TEXT to "x".repeat(70),
                    PreferenceKeys.HISTORY_GROUP to "year",
                    PreferenceKeys.HEADER_TAP_FILTER to "yes",
                ),
            )
        assertEquals(RowStyle.TagsFirst, decoded.rowStyle)
        assertEquals(TagIconsMode.Circle, decoded.tagIconsMode)
        assertEquals(EmptyNoteMode.Default, decoded.emptyNoteMode)
        assertEquals("x".repeat(64), decoded.emptyNoteText)
        assertEquals(HistoryGroup.None, decoded.historyGroup)
        assertEquals(false, decoded.headerTapFilter)
    }

    @Test
    fun `the repeat label uses its own key and falls back to the first tag`() = runTest {
        assertEquals("akon-money:repeat-label:v1", PreferenceKeys.REPEAT_LABEL)
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(RepeatLabel.FirstTag, repository.preferences().first().repeatLabel)

        repository.setRepeatLabel(RepeatLabel.Note)
        assertEquals("note", store.appState[PreferenceKeys.REPEAT_LABEL])
        assertEquals(RepeatLabel.Note, repository.preferences().first().repeatLabel)

        repository.setRepeatLabel(RepeatLabel.FirstTag)
        assertEquals("tag", store.appState[PreferenceKeys.REPEAT_LABEL])
        assertEquals(
            RepeatLabel.FirstTag,
            PreferenceCodec.decode(mapOf(PreferenceKeys.REPEAT_LABEL to "first")).repeatLabel,
        )
    }

    @Test
    fun `chart bar taps use their own key and default to multi-select`() = runTest {
        assertEquals("akon-money:chart-select-mode:v1", PreferenceKeys.CHART_SELECT_MODE)
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(ChartSelectMode.Multi, repository.preferences().first().chartSelectMode)

        repository.setChartSelectMode(ChartSelectMode.Tri)
        assertEquals("tri", store.appState[PreferenceKeys.CHART_SELECT_MODE])
        assertEquals(ChartSelectMode.Tri, repository.preferences().first().chartSelectMode)
        repository.setChartSelectMode(ChartSelectMode.Multi)
        assertEquals("multi", store.appState[PreferenceKeys.CHART_SELECT_MODE])
        assertEquals(
            ChartSelectMode.Multi,
            PreferenceCodec.decode(mapOf(PreferenceKeys.CHART_SELECT_MODE to "single")).chartSelectMode,
        )
    }

    @Test
    fun `where it went grouping uses its own key and defaults to tags`() = runTest {
        assertEquals("akon-money:breakdown-group:v1", PreferenceKeys.BREAKDOWN_GROUP)
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(GroupBy.Tag, repository.preferences().first().breakdownGroupBy)

        repository.setBreakdownGroupBy(GroupBy.Category)
        assertEquals("category", store.appState[PreferenceKeys.BREAKDOWN_GROUP])
        assertEquals(GroupBy.Category, repository.preferences().first().breakdownGroupBy)
        assertEquals(null, store.appState[PreferenceKeys.DASHBOARD_FILTER])
        repository.setBreakdownGroupBy(GroupBy.Tag)
        assertEquals("tag", store.appState[PreferenceKeys.BREAKDOWN_GROUP])
        assertEquals(
            GroupBy.Tag,
            PreferenceCodec.decode(mapOf(PreferenceKeys.BREAKDOWN_GROUP to "categories")).breakdownGroupBy,
        )
        assertEquals(
            GroupBy.Category,
            PreferenceCodec.decode(mapOf(PreferenceKeys.BREAKDOWN_GROUP to "category")).breakdownGroupBy,
        )
    }

    @Test
    fun `recent custom colors are a json array of hex strings under their own key`() = runTest {
        assertEquals("akon-money:recent-colors:v1", PreferenceKeys.RECENT_COLORS)
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(emptyList(), repository.preferences().first().recentColors)

        repository.setRecentColors(listOf("#ABCDEF", "#123456"))
        assertEquals("[\"#ABCDEF\",\"#123456\"]", store.appState[PreferenceKeys.RECENT_COLORS])
        assertEquals(listOf("#ABCDEF", "#123456"), repository.preferences().first().recentColors)
        assertEquals(
            listOf("#ABCDEF", "#123456"),
            PreferenceCodec.decode(
                mapOf(PreferenceKeys.RECENT_COLORS to "[\"#abcdef\",\"nope\",7,\"#123456\",\"#ABCDEF\"]"),
            ).recentColors,
        )
        assertEquals(emptyList(), PreferenceCodec.decode(mapOf(PreferenceKeys.RECENT_COLORS to "{")).recentColors)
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
    fun `an old app backup grouping Insights by category still groups where it went by tags`() {
        val restored =
            PreferenceCodec.decode(
                mapOf(PreferenceKeys.DASHBOARD_FILTER to """{"preset":"30d","from":"","to":"","groupBy":"category"}"""),
            )

        assertEquals(GroupBy.Category, restored.insightsGroupBy)
        assertEquals(GroupBy.Tag, restored.breakdownGroupBy)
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
    fun `new keys follow the versioned pattern`() {
        assertEquals("akon-money:unusual-day-factor:v1", PreferenceKeys.UNUSUAL_DAY_FACTOR)
        assertEquals("akon-money:unusual-day-max:v1", PreferenceKeys.UNUSUAL_DAY_MAX)
        assertEquals("akon-money:week-start:v1", PreferenceKeys.WEEK_START)
        assertEquals("akon-money:most-used-tags:v1", PreferenceKeys.MOST_USED_TAGS)
        assertEquals("akon-money:home-last-page:v1", PreferenceKeys.HOME_LAST_PAGE)
        assertEquals("akon-money:history-last-page:v1", PreferenceKeys.HISTORY_LAST_PAGE)
    }

    @Test
    fun `unusual days store a plain decimal factor and an integer limit`() {
        assertEquals("3", PreferenceCodec.encodeFactor(3.0))
        assertEquals("2.5", PreferenceCodec.encodeFactor(2.5))
        assertEquals("0", PreferenceCodec.encodeCount(0))
        assertEquals("5", PreferenceCodec.encodeCount(5))
        val decoded =
            PreferenceCodec.decode(
                mapOf(PreferenceKeys.UNUSUAL_DAY_FACTOR to "4", PreferenceKeys.UNUSUAL_DAY_MAX to "0"),
            )
        assertEquals(UnusualDayRule(4.0, 0), decoded.unusualDays)
        assertEquals(UnusualDayRule(3.0, 2), PreferenceCodec.decode(emptyMap()).unusualDays)
        listOf("x", "-1", "0", "NaN", "").forEach { raw ->
            val bad = PreferenceCodec.decode(mapOf(PreferenceKeys.UNUSUAL_DAY_FACTOR to raw))
            assertEquals(UnusualDayRule.DEFAULT.factor, bad.unusualDays.factor, raw)
        }
        listOf("x", "-1", "1.5").forEach { raw ->
            val bad = PreferenceCodec.decode(mapOf(PreferenceKeys.UNUSUAL_DAY_MAX to raw))
            assertEquals(UnusualDayRule.DEFAULT.maxPerMonth, bad.unusualDays.maxPerMonth, raw)
        }
    }

    @Test
    fun `week start and most-used count decode with fallbacks`() {
        assertEquals("monday", PreferenceCodec.encodeWeekStart(WeekStart.Monday))
        assertEquals("sunday", PreferenceCodec.encodeWeekStart(WeekStart.Sunday))
        val decoded =
            PreferenceCodec.decode(
                mapOf(
                    PreferenceKeys.WEEK_START to "sunday",
                    PreferenceKeys.MOST_USED_TAGS to "12",
                ),
            )
        assertEquals(WeekStart.Sunday, decoded.weekStart)
        assertEquals(12, decoded.mostUsedTagCount)
        val fallback =
            PreferenceCodec.decode(
                mapOf(
                    PreferenceKeys.WEEK_START to "friday",
                    PreferenceKeys.MOST_USED_TAGS to "0",
                ),
            )
        assertEquals(WeekStart.Monday, fallback.weekStart)
        assertEquals(8, fallback.mostUsedTagCount)
    }

    @Test
    fun `start pages accept last viewed and remember the last page separately`() {
        assertEquals("last-viewed", PreferenceCodec.LAST_VIEWED)
        val decoded =
            PreferenceCodec.decode(
                mapOf(
                    PreferenceKeys.HOME_START_PAGE to "last-viewed",
                    PreferenceKeys.HOME_LAST_PAGE to "breakdown",
                    PreferenceKeys.HISTORY_START_PAGE to "last-viewed",
                    PreferenceKeys.HISTORY_LAST_PAGE to "months",
                ),
            )
        assertEquals(true, decoded.homeStartLastViewed)
        assertEquals(HomePage.Pace, decoded.homeStartPage)
        assertEquals(HomePage.Breakdown, decoded.homeOpensOn)
        assertEquals(true, decoded.historyStartLastViewed)
        assertEquals(HistoryPage.Months, decoded.historyOpensOn)
        val fixed = PreferenceCodec.decode(mapOf(PreferenceKeys.HOME_START_PAGE to "calendar"))
        assertEquals(false, fixed.homeStartLastViewed)
        assertEquals(HomePage.Calendar, fixed.homeOpensOn)
    }

    @Test
    fun `new setters write exact strings`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.setUnusualDayFactor(2.0)
        repository.setUnusualDayMax(5)
        repository.setWeekStart(WeekStart.Sunday)
        repository.setMostUsedTagCount(10)
        repository.setHomeStartLastViewed()
        repository.setHomeLastPage(HomePage.Calendar)
        repository.setHistoryStartPage(HistoryPage.Months)
        repository.setHistoryLastPage(HistoryPage.Timeline)

        assertEquals("2", store.appState[PreferenceKeys.UNUSUAL_DAY_FACTOR])
        assertEquals("5", store.appState[PreferenceKeys.UNUSUAL_DAY_MAX])
        assertEquals("sunday", store.appState[PreferenceKeys.WEEK_START])
        assertEquals("10", store.appState[PreferenceKeys.MOST_USED_TAGS])
        assertEquals("last-viewed", store.appState[PreferenceKeys.HOME_START_PAGE])
        assertEquals("calendar", store.appState[PreferenceKeys.HOME_LAST_PAGE])
        assertEquals("months", store.appState[PreferenceKeys.HISTORY_START_PAGE])
        assertEquals("timeline", store.appState[PreferenceKeys.HISTORY_LAST_PAGE])
        val prefs = repository.preferences().first()
        assertEquals(UnusualDayRule(2.0, 5), prefs.unusualDays)
        assertEquals(HomePage.Calendar, prefs.homeOpensOn)
        assertEquals(HistoryPage.Months, prefs.historyOpensOn)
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

    @Test
    fun `add sheet currencies use their own key and a compact JSON array`() = runTest {
        assertEquals("akon-money:add-currencies:v1", PreferenceKeys.ADD_SHEET_CURRENCIES)
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.setAddSheetCurrencies(listOf("PHP", "USD", "JPY"))

        assertEquals("""["PHP","USD","JPY"]""", store.appState[PreferenceKeys.ADD_SHEET_CURRENCIES])
        assertEquals(listOf("PHP", "USD", "JPY"), repository.preferences().first().addSheetCurrencyCodes)
    }

    @Test
    fun `broken add sheet currencies fall back to the default`() {
        listOf("", "nope", "[1,2]", """{"a":"b"}""").forEach { raw ->
            val decoded = PreferenceCodec.decode(mapOf(PreferenceKeys.ADD_SHEET_CURRENCIES to raw))
            assertEquals(emptyList(), decoded.addSheetCurrencyCodes, raw)
        }
    }
}
