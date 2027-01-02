package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.data.backup.CsvPresetCodec
import com.wineff.akonmoney.data.scan.ScanSettingsCodec
import com.wineff.akonmoney.data.sync.SyncScheduleCodec
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.color.ColorMath
import com.wineff.akonmoney.domain.color.RecentColors
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.UnusualDayRule
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException

object PreferenceKeys {
    const val SHOW_TRANSACTION_IDS = "akon-money.showTransactionIds"
    const val MODIFIABLE_TAG_IDS = "akon-money.modifiableTagIds"
    const val CATEGORIES = "akon-money.categories"
    const val INCOME = "akon-money:income:v1"
    const val INCOME_STEPS = "akon-money:income-steps:v1"
    const val PROJECTION_METHOD = "akon-money:metrics:projection-method:v1"
    const val PROJECTION_STORE = "akon-money:metrics:projection-store:v1"
    const val COMPARE_TAGS = "akon-money:metrics:compare-tags:v1"
    const val COMPARE_PERIOD = "akon-money:compare-period:v1"
    const val DASHBOARD_FILTER = "akon-money:dashboard:filter:v1"
    const val MAIN_CURRENCY = "akon-money:main-currency:v1"
    const val THEME_MODE = "akon-money:theme-mode:v1"
    const val THEME_PRESET = "akon-money:theme-preset:v1"
    const val PURE_BLACK = "akon-money:pure-black:v1"
    const val SCAN_SUGGEST_TAGS = "akon-money:scan-suggest-tags:v1"
    const val SCAN_READER = "akon-money:scan-reader:v1"
    const val SCAN_PROGRESS_DETAIL = "akon-money:scan-progress-detail:v1"
    const val SCAN_REVIEW_LAYOUT = "akon-money:scan-review-layout:v1"
    const val DYNAMIC_COLOR = "akon-money:dynamic-color:v1"
    const val HOME_START_PAGE = "akon-money:home-start-page:v1"
    const val HISTORY_START_PAGE = "akon-money:history-start-page:v1"
    const val ONLINE_RATES = "akon-money:online-rates:v1"
    const val ADD_SHEET_CURRENCIES = "akon-money:add-currencies:v1"
    const val TAG_ORDER = "akon-money:tag-order:v1"
    const val UNUSUAL_DAY_FACTOR = "akon-money:unusual-day-factor:v1"
    const val UNUSUAL_DAY_MAX = "akon-money:unusual-day-max:v1"
    const val WEEK_START = "akon-money:week-start:v1"
    const val MOST_USED_TAGS = "akon-money:most-used-tags:v1"
    const val HOME_LAST_PAGE = "akon-money:home-last-page:v1"
    const val HISTORY_LAST_PAGE = "akon-money:history-last-page:v1"
    const val SYNC_SCHEDULE = "akon-money:sync-schedule:v1"
    const val INSIGHTS_PERIOD = "akon-money:insights-period:v1"
    const val SWIPE_DELETE = "akon-money:swipe-delete:v1"
    const val INSIGHTS_MONTHLY_RANGE = "akon-money:insights-monthly-range:v1"
    const val TAG_ICONS = "akon-money:tag-icons:v1"
    const val ROW_STYLE = "akon-money:row-style:v1"
    const val TAG_ICONS_MODE = "akon-money:tag-icons-mode:v1"
    const val EMPTY_NOTE_MODE = "akon-money:empty-note-mode:v1"
    const val EMPTY_NOTE_TEXT = "akon-money:empty-note-text:v1"
    const val HISTORY_GROUP = "akon-money:history-group:v1"
    const val HEADER_TAP_FILTER = "akon-money:header-tap-filter:v1"
    const val REPEAT_LABEL = "akon-money:repeat-label:v1"
    const val CHART_SELECT_MODE = "akon-money:chart-select-mode:v1"
    const val BREAKDOWN_GROUP = "akon-money:breakdown-group:v1"
    const val RECENT_COLORS = "akon-money:recent-colors:v1"
    const val MOMENTUM_SETTINGS = "akon-money:momentum:settings:v1"
    const val IMPULSE_SETTINGS = "akon-money:impulse:settings:v1"
    const val SCENARIOS_SETTINGS = "akon-money:scenarios:settings:v1"
    const val ADD_BUTTON_STYLE = "akon-money:add-button-style:v1"
    const val PAYEE_TAG_MODE = "akon-money:payee-tag-mode:v1"
    const val CSV_PRESETS = "akon-money:csv-presets:v1"
}

internal object PreferenceFields {
    const val TRUE = "1"
    const val FALSE = "0"
    const val INCOME_BEFORE = "before"
    const val INCOME_NOW = "now"
    const val FILTER_PRESET = "preset"
    const val FILTER_FROM = "from"
    const val FILTER_TO = "to"
    const val FILTER_GROUP_BY = "groupBy"
    const val FILTER_DEFAULT_PRESET = "all"
    const val GROUP_BY_CATEGORY = "category"
    const val GROUP_BY_TAG = "tag"
    const val PERIOD_RANGE = "range"
    const val PERIOD_FROM = "from"
    const val PERIOD_TO = "to"
    const val MOMENTUM_THRESHOLD = "threshold_minor"
    const val MOMENTUM_CURRENCY = "currency"
    const val MOMENTUM_EXCLUDED = "excluded_tag_ids"
    const val IMPULSE_TAGS = "tag_ids"
    const val SCENARIOS_GROWTH = "growth_basis_points"
    const val SCENARIOS_YEARS = "chart_years"
    const val SCENARIOS_GOAL = "goal_minor"
    const val SCENARIOS_SET_ASIDE = "set_aside_minor"
    const val SCENARIOS_CURRENCY = "currency"
}

object PreferenceCodec {
    const val LAST_VIEWED = "last-viewed"

    private val themeModes =
        mapOf(ThemeMode.Light to "light", ThemeMode.System to "system", ThemeMode.Dark to "dark")
    private val themePresets =
        mapOf(
            ThemePreset.Default to "default",
            ThemePreset.Catppuccin to "catppuccin",
            ThemePreset.GreenApple to "green-apple",
            ThemePreset.Lavender to "lavender",
            ThemePreset.MidnightDusk to "midnight-dusk",
            ThemePreset.Nord to "nord",
            ThemePreset.Strawberry to "strawberry",
            ThemePreset.Tako to "tako",
            ThemePreset.TealTurquoise to "teal-turquoise",
            ThemePreset.TidalWave to "tidal-wave",
            ThemePreset.TokyoNight to "tokyo-night",
            ThemePreset.YinYang to "yin-yang",
            ThemePreset.Yotsuba to "yotsuba",
            ThemePreset.Monochrome to "monochrome",
        )
    private val homePages =
        mapOf(HomePage.Pace to "pace", HomePage.Breakdown to "breakdown", HomePage.Calendar to "calendar")
    private val historyPages = mapOf(HistoryPage.Timeline to "timeline", HistoryPage.Months to "months")
    private val weekStarts = mapOf(WeekStart.Monday to "monday", WeekStart.Sunday to "sunday")
    private val insightsRanges =
        mapOf(
            InsightsRange.All to "all",
            InsightsRange.ThisMonth to "this-month",
            InsightsRange.LastMonth to "last-month",
            InsightsRange.ThreeMonths to "3-months",
            InsightsRange.TwelveMonths to "12-months",
            InsightsRange.Custom to "custom",
        )
    private val monthlyRanges =
        mapOf(MonthlyTotalsRange.LastTwelveMonths to "last-12", MonthlyTotalsRange.SelectedPeriod to "period")
    private val swipeDeletes =
        mapOf(SwipeDelete.Left to "left", SwipeDelete.Right to "right", SwipeDelete.Off to "off")
    private val chartSelectModes = mapOf(ChartSelectMode.Multi to "multi", ChartSelectMode.Tri to "tri")
    private val addButtonStyles = mapOf(AddButtonStyle.Sheet to "sheet", AddButtonStyle.SpeedDial to "speed-dial")
    private val payeeTagModes =
        mapOf(
            PayeeTagMode.UsualTags to "usual",
            PayeeTagMode.MostUsedTag to "most-used",
            PayeeTagMode.MostCommonSet to "most-common-set",
        )
    private val defaultPayeeTagMode = Preferences().payeeTagMode
    private val repeatLabels = mapOf(RepeatLabel.FirstTag to "tag", RepeatLabel.Note to "note")
    private val rowStyles = mapOf(RowStyle.TagsFirst to "tags", RowStyle.NotesFirst to "notes")
    private val tagIconsModes =
        mapOf(
            TagIconsMode.Circle to "circle",
            TagIconsMode.Pills to "pills",
            TagIconsMode.Both to "both",
            TagIconsMode.Off to "off",
        )
    private val emptyNoteModes =
        mapOf(EmptyNoteMode.Default to "default", EmptyNoteMode.Empty to "empty", EmptyNoteMode.Custom to "custom")
    private val historyGroups =
        mapOf(
            HistoryGroup.None to "none",
            HistoryGroup.Day to "days",
            HistoryGroup.Week to "week",
            HistoryGroup.Month to "month",
        )
    private const val LEGACY_DAY_HEADERS = "day"
    private const val UNUSUAL_DAY_MAX_MINIMUM = 0
    private const val MOST_USED_TAGS_MINIMUM = 1
    private val groupings =
        mapOf(GroupBy.Category to PreferenceFields.GROUP_BY_CATEGORY, GroupBy.Tag to PreferenceFields.GROUP_BY_TAG)
    private val emptyFilter =
        JsonObject(
            mapOf(
                PreferenceFields.FILTER_PRESET to JsonPrimitive(PreferenceFields.FILTER_DEFAULT_PRESET),
                PreferenceFields.FILTER_FROM to JsonPrimitive(""),
                PreferenceFields.FILTER_TO to JsonPrimitive(""),
            ),
        )
    private val iconOrder = compareBy<Map.Entry<String, JsonElement>, Long?>(nullsLast()) { it.key.toLongOrNull() }
    private val checks: Map<String, (String) -> Boolean> =
        mapOf(
            PreferenceKeys.THEME_MODE to themeModes.accepts(),
            PreferenceKeys.THEME_PRESET to themePresets.accepts(),
            PreferenceKeys.PURE_BLACK to ::isBoolean,
            PreferenceKeys.SCAN_SUGGEST_TAGS to ::isBoolean,
            PreferenceKeys.SCAN_READER to ScanSettingsCodec::isReader,
            PreferenceKeys.SCAN_PROGRESS_DETAIL to ScanSettingsCodec::isDetail,
            PreferenceKeys.SCAN_REVIEW_LAYOUT to ScanSettingsCodec::isLayout,
            PreferenceKeys.DYNAMIC_COLOR to ::isBoolean,
            PreferenceKeys.HOME_START_PAGE to homePages.accepts(LAST_VIEWED),
            PreferenceKeys.HOME_LAST_PAGE to homePages.accepts(),
            PreferenceKeys.HISTORY_START_PAGE to historyPages.accepts(LAST_VIEWED),
            PreferenceKeys.HISTORY_LAST_PAGE to historyPages.accepts(),
            PreferenceKeys.DASHBOARD_FILTER to ::isFilter,
            PreferenceKeys.BREAKDOWN_GROUP to groupings.accepts(),
            PreferenceKeys.INSIGHTS_PERIOD to ::isPeriod,
            PreferenceKeys.SHOW_TRANSACTION_IDS to ::isBoolean,
            PreferenceKeys.MODIFIABLE_TAG_IDS to ::isBoolean,
            PreferenceKeys.CATEGORIES to { stringsOrNull(it) != null },
            PreferenceKeys.TAG_ORDER to ::isIdArray,
            PreferenceKeys.INCOME to ::isIncome,
            PreferenceKeys.ONLINE_RATES to ::isBoolean,
            PreferenceKeys.ADD_SHEET_CURRENCIES to { stringsOrNull(it) != null },
            PreferenceKeys.UNUSUAL_DAY_FACTOR to { factorOrNull(it) != null },
            PreferenceKeys.UNUSUAL_DAY_MAX to { countOrNull(it, UNUSUAL_DAY_MAX_MINIMUM) != null },
            PreferenceKeys.WEEK_START to weekStarts.accepts(),
            PreferenceKeys.MOST_USED_TAGS to { countOrNull(it, MOST_USED_TAGS_MINIMUM) != null },
            PreferenceKeys.SWIPE_DELETE to swipeDeletes.accepts(),
            PreferenceKeys.INSIGHTS_MONTHLY_RANGE to monthlyRanges.accepts(),
            PreferenceKeys.TAG_ICONS to ::isTagIcons,
            PreferenceKeys.ROW_STYLE to rowStyles.accepts(),
            PreferenceKeys.TAG_ICONS_MODE to tagIconsModes.accepts(),
            PreferenceKeys.EMPTY_NOTE_MODE to emptyNoteModes.accepts(),
            PreferenceKeys.HISTORY_GROUP to historyGroups.accepts(LEGACY_DAY_HEADERS),
            PreferenceKeys.HEADER_TAP_FILTER to ::isBoolean,
            PreferenceKeys.REPEAT_LABEL to repeatLabels.accepts(),
            PreferenceKeys.CHART_SELECT_MODE to chartSelectModes.accepts(),
            PreferenceKeys.ADD_BUTTON_STYLE to addButtonStyles.accepts(),
            PreferenceKeys.PAYEE_TAG_MODE to payeeTagModes.accepts(),
            PreferenceKeys.RECENT_COLORS to ::isColorArray,
            PreferenceKeys.MOMENTUM_SETTINGS to ::isMomentumSettings,
            PreferenceKeys.IMPULSE_SETTINGS to ::isImpulseSettings,
            PreferenceKeys.SCENARIOS_SETTINGS to ::isScenariosSettings,
            PreferenceKeys.SYNC_SCHEDULE to SyncScheduleCodec::isValid,
            PreferenceKeys.CSV_PRESETS to CsvPresetCodec::isValid,
        )

    fun malformedKeys(raw: Map<String, String>): Set<String> =
        raw.filter { (key, value) -> checks[key]?.invoke(value) == false }.keys

    fun decode(raw: Map<String, String>): Preferences {
        val defaults = Preferences()
        return Preferences(
            themeMode = themeModes.decode(raw[PreferenceKeys.THEME_MODE], defaults.themeMode),
            themePreset = themePresets.decode(raw[PreferenceKeys.THEME_PRESET], defaults.themePreset),
            pureBlack = decodeBoolean(raw[PreferenceKeys.PURE_BLACK], defaults.pureBlack),
            dynamicColor = decodeBoolean(raw[PreferenceKeys.DYNAMIC_COLOR], defaults.dynamicColor),
            homeStartPage = homePages.decode(raw[PreferenceKeys.HOME_START_PAGE], defaults.homeStartPage),
            homeStartLastViewed = raw[PreferenceKeys.HOME_START_PAGE] == LAST_VIEWED,
            homeLastPage = homePages.decode(raw[PreferenceKeys.HOME_LAST_PAGE], defaults.homeLastPage),
            historyStartPage = historyPages.decode(raw[PreferenceKeys.HISTORY_START_PAGE], defaults.historyStartPage),
            historyStartLastViewed = raw[PreferenceKeys.HISTORY_START_PAGE] == LAST_VIEWED,
            historyLastPage = historyPages.decode(raw[PreferenceKeys.HISTORY_LAST_PAGE], defaults.historyLastPage),
            insightsGroupBy = decodeGroupBy(raw[PreferenceKeys.DASHBOARD_FILTER], defaults.insightsGroupBy),
            breakdownGroupBy = groupings.decode(raw[PreferenceKeys.BREAKDOWN_GROUP], defaults.breakdownGroupBy),
            insightsPeriod = decodeInsightsPeriod(raw[PreferenceKeys.INSIGHTS_PERIOD], defaults.insightsPeriod),
            showTransactionIds = decodeBoolean(raw[PreferenceKeys.SHOW_TRANSACTION_IDS], defaults.showTransactionIds),
            modifiableTagIds = decodeBoolean(raw[PreferenceKeys.MODIFIABLE_TAG_IDS], defaults.modifiableTagIds),
            categories = decodeCategories(raw[PreferenceKeys.CATEGORIES]),
            tagOrder = decodeTagOrder(raw[PreferenceKeys.TAG_ORDER]),
            income = decodeIncome(raw[PreferenceKeys.INCOME]),
            onlineRates = decodeBoolean(raw[PreferenceKeys.ONLINE_RATES], defaults.onlineRates),
            addSheetCurrencyCodes = decodeCodes(raw[PreferenceKeys.ADD_SHEET_CURRENCIES]),
            unusualDays =
            UnusualDayRule(
                factor = decodeFactor(raw[PreferenceKeys.UNUSUAL_DAY_FACTOR], defaults.unusualDays.factor),
                maxPerMonth =
                decodeCount(
                    raw[PreferenceKeys.UNUSUAL_DAY_MAX],
                    UNUSUAL_DAY_MAX_MINIMUM,
                    defaults.unusualDays.maxPerMonth,
                ),
            ),
            weekStart = weekStarts.decode(raw[PreferenceKeys.WEEK_START], defaults.weekStart),
            mostUsedTagCount =
            decodeCount(raw[PreferenceKeys.MOST_USED_TAGS], MOST_USED_TAGS_MINIMUM, defaults.mostUsedTagCount),
            swipeDelete = swipeDeletes.decode(raw[PreferenceKeys.SWIPE_DELETE], defaults.swipeDelete),
            insightsMonthlyRange = monthlyRanges.decode(
                raw[PreferenceKeys.INSIGHTS_MONTHLY_RANGE],
                defaults.insightsMonthlyRange,
            ),
            tagIcons = decodeTagIcons(raw[PreferenceKeys.TAG_ICONS]),
            rowStyle = rowStyles.decode(raw[PreferenceKeys.ROW_STYLE], defaults.rowStyle),
            tagIconsMode = tagIconsModes.decode(raw[PreferenceKeys.TAG_ICONS_MODE], defaults.tagIconsMode),
            emptyNoteMode = emptyNoteModes.decode(raw[PreferenceKeys.EMPTY_NOTE_MODE], defaults.emptyNoteMode),
            emptyNoteText =
            raw[PreferenceKeys.EMPTY_NOTE_TEXT]?.take(DomainConstants.MAX_NOTE_LENGTH) ?: defaults.emptyNoteText,
            historyGroup = decodeHistoryGroup(raw[PreferenceKeys.HISTORY_GROUP], defaults.historyGroup),
            headerTapFilter = decodeBoolean(raw[PreferenceKeys.HEADER_TAP_FILTER], defaults.headerTapFilter),
            repeatLabel = repeatLabels.decode(raw[PreferenceKeys.REPEAT_LABEL], defaults.repeatLabel),
            chartSelectMode = chartSelectModes.decode(raw[PreferenceKeys.CHART_SELECT_MODE], defaults.chartSelectMode),
            addButtonStyle = addButtonStyles.decode(raw[PreferenceKeys.ADD_BUTTON_STYLE], defaults.addButtonStyle),
            payeeTagMode = decodePayeeTagMode(raw[PreferenceKeys.PAYEE_TAG_MODE]),
            recentColors = decodeColors(raw[PreferenceKeys.RECENT_COLORS]),
            momentum = decodeMomentumSettings(raw[PreferenceKeys.MOMENTUM_SETTINGS]),
            impulse = decodeImpulseSettings(raw[PreferenceKeys.IMPULSE_SETTINGS]),
            scenarios = decodeScenariosSettings(raw[PreferenceKeys.SCENARIOS_SETTINGS]),
        )
    }

    fun encodeMomentumSettings(settings: MomentumSettings): String = JsonObject(
        mapOf(
            PreferenceFields.MOMENTUM_THRESHOLD to (settings.thresholdMinor?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.MOMENTUM_CURRENCY to (settings.thresholdCurrency?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.MOMENTUM_EXCLUDED to
                JsonArray(settings.excludedTagIds.distinct().sorted().map(::JsonPrimitive)),
        ),
    ).toString()

    fun encodeScenariosSettings(settings: ScenariosSettings): String = JsonObject(
        mapOf(
            PreferenceFields.SCENARIOS_GROWTH to (settings.growthBasisPoints?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.SCENARIOS_YEARS to (settings.chartYears?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.SCENARIOS_GOAL to (settings.goalMinor?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.SCENARIOS_SET_ASIDE to (settings.setAsideMinor?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.SCENARIOS_CURRENCY to (settings.currency?.let(::JsonPrimitive) ?: JsonNull),
        ),
    ).toString()

    fun encodeImpulseSettings(settings: ImpulseSettings): String = JsonObject(
        mapOf(
            PreferenceFields.MOMENTUM_THRESHOLD to (settings.thresholdMinor?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.MOMENTUM_CURRENCY to (settings.thresholdCurrency?.let(::JsonPrimitive) ?: JsonNull),
            PreferenceFields.IMPULSE_TAGS to
                (
                    settings.tagIds
                        ?.distinct()
                        ?.sorted()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) } ?: JsonNull
                    ),
        ),
    ).toString()

    fun encodeFactor(factor: Double): String = BigDecimal.valueOf(factor).stripTrailingZeros().toPlainString()

    fun encodeCount(count: Int): String = count.toString()

    fun encodeWeekStart(weekStart: WeekStart): String = weekStarts.getValue(weekStart)

    fun encodeMonthlyTotalsRange(value: MonthlyTotalsRange): String = monthlyRanges.getValue(value)

    fun encodeSwipeDelete(value: SwipeDelete): String = swipeDeletes.getValue(value)

    fun encodeChartSelectMode(value: ChartSelectMode): String = chartSelectModes.getValue(value)

    fun encodeAddButtonStyle(value: AddButtonStyle): String = addButtonStyles.getValue(value)

    fun encodePayeeTagMode(value: PayeeTagMode): String = payeeTagModes.getValue(value)

    fun decodePayeeTagMode(raw: String?): PayeeTagMode = payeeTagModes.decode(raw, defaultPayeeTagMode)

    fun encodeBreakdownGroup(groupBy: GroupBy): String = groupings.getValue(groupBy)

    fun encodeRepeatLabel(value: RepeatLabel): String = repeatLabels.getValue(value)

    fun encodeRowStyle(value: RowStyle): String = rowStyles.getValue(value)

    fun encodeTagIconsMode(value: TagIconsMode): String = tagIconsModes.getValue(value)

    fun encodeEmptyNoteMode(value: EmptyNoteMode): String = emptyNoteModes.getValue(value)

    fun encodeHistoryGroup(value: HistoryGroup): String = historyGroups.getValue(value)

    fun encodeBoolean(value: Boolean): String = if (value) PreferenceFields.TRUE else PreferenceFields.FALSE

    fun encodeThemeMode(mode: ThemeMode): String = themeModes.getValue(mode)

    fun encodeThemePreset(preset: ThemePreset): String = themePresets.getValue(preset)

    fun encodeHomePage(page: HomePage): String = homePages.getValue(page)

    fun encodeHistoryPage(page: HistoryPage): String = historyPages.getValue(page)

    fun encodeCategories(categories: List<String>): String = JsonArray(categories.map(::JsonPrimitive)).toString()

    fun encodeCodes(codes: List<String>): String = JsonArray(codes.map(::JsonPrimitive)).toString()

    fun encodeTagOrder(tagIds: List<Long>): String = JsonArray(tagIds.map(::JsonPrimitive)).toString()

    fun encodeTagIcons(icons: Map<Long, String>): String = JsonObject(
        icons.toSortedMap().entries.associate { (id, name) -> id.toString() to JsonPrimitive(name) },
    ).toString()

    fun withTagIcon(saved: String?, tagId: Long, icon: String?): String? {
        val icons = savedObject(saved, PreferenceKeys.TAG_ICONS, JsonObject(emptyMap()))
        val kept = icons.filterKeys { it.toLongOrNull() != tagId }
        val added = icon?.let { kept + (tagId.toString() to JsonPrimitive(it)) } ?: kept
        val updated = JsonObject(added.entries.sortedWith(iconOrder).associate { it.key to it.value })
        return updated.takeIf { it != icons }?.toString()
    }

    fun encodeIncome(income: Income): String = JsonObject(
        mapOf(
            PreferenceFields.INCOME_BEFORE to JsonPrimitive(income.before),
            PreferenceFields.INCOME_NOW to JsonPrimitive(income.now),
        ),
    ).toString()

    fun encodeInsightsPeriod(period: InsightsPeriod): String = JsonObject(
        mapOf(
            PreferenceFields.PERIOD_RANGE to JsonPrimitive(insightsRanges.getValue(period.range)),
            PreferenceFields.PERIOD_FROM to JsonPrimitive(period.from?.toString().orEmpty()),
            PreferenceFields.PERIOD_TO to JsonPrimitive(period.to?.toString().orEmpty()),
        ),
    ).toString()

    fun defaultInsightsFilter(): String = emptyFilter.toString()

    fun withGroupBy(savedFilter: String?, groupBy: GroupBy): String {
        val base = savedObject(savedFilter, PreferenceKeys.DASHBOARD_FILTER, emptyFilter)
        return JsonObject(base + (PreferenceFields.FILTER_GROUP_BY to JsonPrimitive(groupings.getValue(groupBy))))
            .toString()
    }

    fun decodeBoolean(raw: String?, default: Boolean): Boolean = raw?.let { it == PreferenceFields.TRUE } ?: default

    private fun decodeHistoryGroup(raw: String?, default: HistoryGroup): HistoryGroup =
        if (raw == LEGACY_DAY_HEADERS) HistoryGroup.None else historyGroups.decode(raw, default)

    private fun <T> Map<T, String>.decode(raw: String?, default: T): T =
        entries.firstOrNull { it.value == raw }?.key ?: default

    private fun parse(raw: String?): JsonElement? = raw?.let(::parseOrNull)

    private fun parseOrNull(raw: String): JsonElement? = try {
        Json.parseToJsonElement(raw)
    } catch (_: SerializationException) {
        null
    }

    private fun savedObject(saved: String?, key: String, empty: JsonObject): JsonObject {
        if (saved == null) return empty
        return parseObject(saved) ?: throw DomainError.StoredValueMalformed(DataMessages.STORED_VALUE_MALFORMED + key)
    }

    private fun Map<*, String>.accepts(vararg extra: String): (String) -> Boolean = { it in values || it in extra }

    private fun isBoolean(raw: String): Boolean = raw == PreferenceFields.TRUE || raw == PreferenceFields.FALSE

    private fun JsonObject.acceptsText(field: String, accept: (String) -> Boolean): Boolean =
        when (val value = get(field)) {
            null, JsonNull -> true
            is JsonPrimitive -> accept(value.content)
            else -> false
        }

    private fun isFilter(raw: String): Boolean =
        parseObject(raw)?.acceptsText(PreferenceFields.FILTER_GROUP_BY) { it in groupings.values } == true

    private fun isPeriod(raw: String): Boolean = parseObject(raw)?.let { saved ->
        saved.acceptsText(PreferenceFields.PERIOD_RANGE) { it in insightsRanges.values } &&
            saved.acceptsText(PreferenceFields.PERIOD_FROM, ::isDateOrBlank) &&
            saved.acceptsText(PreferenceFields.PERIOD_TO, ::isDateOrBlank)
    } == true

    private fun isDateOrBlank(text: String): Boolean = text.isEmpty() || dateOrNull(text) != null

    private fun isIncome(raw: String): Boolean = parseObject(raw)?.let { saved ->
        listOf(PreferenceFields.INCOME_BEFORE, PreferenceFields.INCOME_NOW)
            .all { field -> saved[field] == null || saved[field] is JsonPrimitive }
    } == true

    private fun stringsOrNull(raw: String): List<String>? = (parse(raw) as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content ?: return null }

    private fun isColorArray(raw: String): Boolean = stringsOrNull(raw)?.all { ColorMath.parseHex(it) != null } == true

    private fun isIdArray(raw: String): Boolean = (parse(raw) as? JsonArray)
        ?.all { (it as? JsonPrimitive)?.takeIf { primitive -> !primitive.isString }?.longOrNull != null } == true

    private fun isTagIcons(raw: String): Boolean = parseObject(raw)?.all { (key, value) ->
        key.toLongOrNull() != null && (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.isNotBlank() == true
    } == true

    private fun isMomentumSettings(raw: String): Boolean = parseObject(raw)?.let { saved ->
        val threshold = saved[PreferenceFields.MOMENTUM_THRESHOLD]
        val currency = saved[PreferenceFields.MOMENTUM_CURRENCY]
        val excluded = saved[PreferenceFields.MOMENTUM_EXCLUDED]
        (threshold == null || threshold == JsonNull || threshold.positiveLong() != null) &&
            (currency == null || currency == JsonNull || (currency as? JsonPrimitive)?.isString == true) &&
            (excluded == null || excluded.toString().let(::isIdArray))
    } == true

    private fun isImpulseSettings(raw: String): Boolean = parseObject(raw)?.let { saved ->
        val threshold = saved[PreferenceFields.MOMENTUM_THRESHOLD]
        val currency = saved[PreferenceFields.MOMENTUM_CURRENCY]
        val tags = saved[PreferenceFields.IMPULSE_TAGS]
        (threshold == null || threshold == JsonNull || threshold.positiveLong() != null) &&
            (currency == null || currency == JsonNull || (currency as? JsonPrimitive)?.isString == true) &&
            (tags == null || tags == JsonNull || tags.toString().let(::isIdArray))
    } == true

    private fun isScenariosSettings(raw: String): Boolean = parseObject(raw)?.let { saved ->
        val numbers =
            listOf(
                PreferenceFields.SCENARIOS_GROWTH,
                PreferenceFields.SCENARIOS_YEARS,
                PreferenceFields.SCENARIOS_GOAL,
                PreferenceFields.SCENARIOS_SET_ASIDE,
            ).map { saved[it] }
        val currency = saved[PreferenceFields.SCENARIOS_CURRENCY]
        numbers.all { it == null || it == JsonNull || it.wholeNumber() != null } &&
            (currency == null || currency == JsonNull || (currency as? JsonPrimitive)?.isString == true)
    } == true

    private fun decodeScenariosSettings(raw: String?): ScenariosSettings {
        val saved = parseObject(raw) ?: return ScenariosSettings.DEFAULT
        val goal = saved[PreferenceFields.SCENARIOS_GOAL].positiveLong()
        val setAside = saved[PreferenceFields.SCENARIOS_SET_ASIDE].positiveLong()
        val currency = (saved[PreferenceFields.SCENARIOS_CURRENCY] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return ScenariosSettings(
            growthBasisPoints = saved[PreferenceFields.SCENARIOS_GROWTH].wholeNumber()?.toInt(),
            chartYears = saved[PreferenceFields.SCENARIOS_YEARS].wholeNumber()?.takeIf { it > 0 }?.toInt(),
            goalMinor = goal,
            setAsideMinor = setAside,
            currency = currency.takeIf { goal != null || setAside != null },
        )
    }

    private fun JsonElement?.wholeNumber(): Long? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it in 0..Int.MAX_VALUE }

    private fun decodeImpulseSettings(raw: String?): ImpulseSettings {
        val saved = parseObject(raw) ?: return ImpulseSettings.DEFAULT
        val threshold = saved[PreferenceFields.MOMENTUM_THRESHOLD].positiveLong()
        val currency = (saved[PreferenceFields.MOMENTUM_CURRENCY] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val tags = saved[PreferenceFields.IMPULSE_TAGS]?.takeIf { it is JsonArray }?.toString()
        return ImpulseSettings(
            thresholdMinor = threshold,
            thresholdCurrency = currency.takeIf { threshold != null },
            tagIds = tags?.let(::decodeTagOrder)?.sorted()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun JsonElement?.positiveLong(): Long? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it > 0 }

    private fun decodeMomentumSettings(raw: String?): MomentumSettings {
        val saved = parseObject(raw) ?: return MomentumSettings.DEFAULT
        val threshold = saved[PreferenceFields.MOMENTUM_THRESHOLD].positiveLong()
        val currency = (saved[PreferenceFields.MOMENTUM_CURRENCY] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return MomentumSettings(
            thresholdMinor = threshold,
            thresholdCurrency = currency.takeIf { threshold != null },
            excludedTagIds = decodeTagOrder(saved[PreferenceFields.MOMENTUM_EXCLUDED]?.toString()).sorted(),
        )
    }

    private fun parseObject(raw: String?): JsonObject? = parse(raw) as? JsonObject

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun decodeGroupBy(rawFilter: String?, default: GroupBy): GroupBy =
        groupings.decode(parseObject(rawFilter)?.get(PreferenceFields.FILTER_GROUP_BY).text(), default)

    fun decodeInsightsPeriod(raw: String?, default: InsightsPeriod): InsightsPeriod {
        val saved = parseObject(raw) ?: return default
        val range = insightsRanges.decode(saved[PreferenceFields.PERIOD_RANGE].text(), default.range)
        return InsightsPeriod(
            range = range,
            from = saved[PreferenceFields.PERIOD_FROM].text()?.let(::dateOrNull),
            to = saved[PreferenceFields.PERIOD_TO].text()?.let(::dateOrNull),
        )
    }

    private fun dateOrNull(text: String): LocalDate? = try {
        LocalDate.parse(text)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun decodeCategories(raw: String?): List<String> {
        val array = parse(raw) as? JsonArray
        val names = array?.map { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
        return if (names.isNullOrEmpty() || names.any { it == null }) {
            PreferenceDefaults.categories
        } else {
            names.filterNotNull()
        }
    }

    private fun decodeCodes(raw: String?): List<String> = (parse(raw) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
        ?.distinct()
        .orEmpty()

    private fun decodeColors(raw: String?): List<String> = decodeCodes(raw)
        .mapNotNull { ColorMath.parseHex(it)?.let(ColorMath::hex) }
        .distinct()
        .take(RecentColors.MAX_COUNT)

    private fun decodeFactor(raw: String?, default: Double): Double = raw?.let(::factorOrNull) ?: default

    private fun factorOrNull(raw: String): Double? = raw.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    private fun decodeCount(raw: String?, minimum: Int, default: Int): Int =
        raw?.let { countOrNull(it, minimum) } ?: default

    private fun countOrNull(raw: String, minimum: Int): Int? = raw.toIntOrNull()?.takeIf { it >= minimum }

    private fun decodeTagOrder(raw: String?): List<Long> = (parse(raw) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> !primitive.isString }?.longOrNull }
        ?.distinct()
        .orEmpty()

    private fun decodeTagIcons(raw: String?): Map<Long, String> = parseObject(raw)
        ?.mapNotNull { (key, value) ->
            val id = key.toLongOrNull() ?: return@mapNotNull null
            val name = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            name?.let { id to it }
        }?.toMap()
        .orEmpty()

    private fun decodeIncome(raw: String?): Income {
        val saved = parseObject(raw) ?: return PreferenceDefaults.income
        return Income(
            before = saved[PreferenceFields.INCOME_BEFORE].text() ?: PreferenceDefaults.income.before,
            now = saved[PreferenceFields.INCOME_NOW].text() ?: PreferenceDefaults.income.now,
        )
    }
}
