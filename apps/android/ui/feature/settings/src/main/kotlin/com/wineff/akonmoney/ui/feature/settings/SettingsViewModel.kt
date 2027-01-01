package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatPercentPoints
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.catchDomainError
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SettingsItem { Appearance, General, Tags, Currency, Scanning, Backup, Advanced }

sealed interface StartChoice<out P> {
    data object LastViewed : StartChoice<Nothing>

    data class Page<P>(val page: P) : StartChoice<P>
}

sealed interface ThemeSelection {
    data object Dynamic : ThemeSelection

    data class Preset(val preset: ThemePreset) : ThemeSelection
}

@Immutable
sealed interface SyncSettings {
    data object Hidden : SyncSettings

    data object SignedOut : SyncSettings

    data class Active(val schedule: SyncSchedule) : SyncSettings
}

data class MomentumRow(val amount: String?, val leftOut: Int)

data class ImpulseRow(val amount: String?, val tags: Int?)

data class ScenariosRow(val rate: String?, val years: Int?, val goal: String?)

@Immutable
data class SettingsState(
    val load: LoadState = LoadState.Loading,
    val preferences: Preferences = Preferences(),
    val mainCurrency: Currency? = null,
    val tagIds: Set<Long> = emptySet(),
    val scenarioRules: ScenarioRules? = null,
    val sync: SyncSettings = SyncSettings.Hidden,
    val payeeUsualWindow: Int = 0,
) {
    val momentum: MomentumRow
        get() {
            val settings = preferences.momentum.keepingTags(tagIds)
            val amount =
                mainCurrency?.let { main ->
                    settings.customThreshold(main.code)?.let { formatMoney(it, main.format(), FractionMode.Auto) }
                }
            return MomentumRow(amount = amount, leftOut = settings.excludedTagIds.size)
        }

    val impulse: ImpulseRow
        get() {
            val settings = preferences.impulse.keepingTags(tagIds)
            val amount =
                mainCurrency?.let { main ->
                    settings.customThreshold(main.code)?.let { formatMoney(it, main.format(), FractionMode.Auto) }
                }
            return ImpulseRow(amount = amount, tags = settings.tagIds?.size)
        }

    val scenarios: ScenariosRow
        get() {
            val settings = preferences.scenarios
            val goal =
                mainCurrency?.let { main ->
                    settings.goal(main.code)?.let { formatMoney(it, main.format(), FractionMode.Never) }
                }
            val rules = scenarioRules
            val rate =
                settings.growthBasisPoints?.takeIf { rules != null && settings.growth(rules) == it }?.let {
                    formatPercentPoints(
                        it / SettingsConstants.BASIS_POINTS_PER_PERCENT,
                        SettingsConstants.RATE_DECIMALS,
                    )
                }
            val years = settings.chartYears?.takeIf { rules != null && settings.years(rules) == it }
            return ScenariosRow(rate = rate, years = years, goal = goal)
        }

    val homeStart: StartChoice<HomePage>
        get() = if (preferences.homeStartLastViewed) {
            StartChoice.LastViewed
        } else {
            StartChoice.Page(
                preferences.homeStartPage,
            )
        }

    val historyStart: StartChoice<HistoryPage>
        get() =
            if (preferences.historyStartLastViewed) {
                StartChoice.LastViewed
            } else {
                StartChoice.Page(preferences.historyStartPage)
            }

    val theme: ThemeSelection
        get() = if (preferences.dynamicColor) ThemeSelection.Dynamic else ThemeSelection.Preset(preferences.themePreset)
}

sealed interface SettingsEvent {
    data class SaveFailed(val code: ErrorCode) : SettingsEvent
}

class SettingsViewModel(
    private val preferences: PreferencesRepository,
    currency: CurrencyRepository,
    tags: TagRepository,
    scenarios: ScenariosRepository? = null,
    private val sync: SyncRepository? = null,
) : ViewModel() {
    private val eventChannel = Channel<SettingsEvent>(Channel.BUFFERED)

    val events: Flow<SettingsEvent> = eventChannel.receiveAsFlow()
    private val loadRetry = LoadRetry()
    private val payeeUsualWindow = tags.payeeUsualWindow()

    private val syncSettings: Flow<SyncSettings> =
        sync?.takeIf { it.configured }?.let { repository ->
            val states = repository.status().map { it.state }.distinctUntilChanged()
            combine(states, repository.schedule(), ::syncSettingsOf)
                .catchDomainError { SyncSettings.Hidden }
        } ?: flowOf(SyncSettings.Hidden)

    val state: StateFlow<SettingsState> =
        combine(
            preferences.preferences(),
            currency.mainCurrency(),
            tags.tags().map { all -> all.mapTo(HashSet()) { it.id } }.distinctUntilChanged(),
            flow { emit(scenarios?.rules()) }.catchDomainError { null },
            syncSettings,
        ) { prefs, main, tagIds, scenarioRules, syncShown ->
            SettingsState(
                load = LoadState.Content,
                preferences = prefs,
                mainCurrency = main,
                tagIds = tagIds,
                scenarioRules = scenarioRules,
                sync = syncShown,
                payeeUsualWindow = payeeUsualWindow,
            )
        }.recoverLoad(loadRetry) { SettingsState(load = LoadState.Error, payeeUsualWindow = payeeUsualWindow) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(SettingsConstants.STOP_TIMEOUT_MILLIS),
                SettingsState(payeeUsualWindow = payeeUsualWindow),
            )

    fun retry() = loadRetry.retry()

    fun setThemeMode(mode: ThemeMode) = launch { preferences.setThemeMode(mode) }

    fun setTheme(selection: ThemeSelection) = launch {
        when (selection) {
            ThemeSelection.Dynamic -> preferences.setDynamicColor(true)

            is ThemeSelection.Preset -> {
                preferences.setThemePreset(selection.preset)
                preferences.setDynamicColor(false)
            }
        }
    }

    fun setPureBlack(enabled: Boolean) = launch { preferences.setPureBlack(enabled) }

    fun setHomeStart(choice: StartChoice<HomePage>) = launch {
        when (choice) {
            StartChoice.LastViewed -> preferences.setHomeStartLastViewed()
            is StartChoice.Page -> preferences.setHomeStartPage(choice.page)
        }
    }

    fun setHistoryStart(choice: StartChoice<HistoryPage>) = launch {
        when (choice) {
            StartChoice.LastViewed -> preferences.setHistoryStartLastViewed()
            is StartChoice.Page -> preferences.setHistoryStartPage(choice.page)
        }
    }

    fun setWeekStart(weekStart: WeekStart) = launch { preferences.setWeekStart(weekStart) }

    fun setShowTransactionIds(enabled: Boolean) = launch { preferences.setShowTransactionIds(enabled) }

    fun setUnusualDayFactor(factor: Double) = launch { preferences.setUnusualDayFactor(factor) }

    fun setUnusualDayMax(maxPerMonth: Int) = launch { preferences.setUnusualDayMax(maxPerMonth) }

    fun setModifiableTagIds(enabled: Boolean) = launch { preferences.setModifiableTagIds(enabled) }

    fun setMostUsedTagCount(count: Int) = launch { preferences.setMostUsedTagCount(count) }

    fun setSwipeDelete(swipe: SwipeDelete) = launch { preferences.setSwipeDelete(swipe) }

    fun setInsightsMonthlyRange(range: MonthlyTotalsRange) = launch { preferences.setInsightsMonthlyRange(range) }

    fun setRowStyle(style: RowStyle) = launch { preferences.setRowStyle(style) }

    fun setTagIconsMode(mode: TagIconsMode) = launch { preferences.setTagIconsMode(mode) }

    fun setRepeatLabel(value: RepeatLabel) = launch { preferences.setRepeatLabel(value) }

    fun setChartSelectMode(value: ChartSelectMode) = launch { preferences.setChartSelectMode(value) }

    fun setAddButtonStyle(value: AddButtonStyle) = launch { preferences.setAddButtonStyle(value) }

    fun setPayeeTagMode(value: PayeeTagMode) = launch { preferences.setPayeeTagMode(value) }

    fun setBreakdownGroupBy(groupBy: GroupBy) = launch { preferences.setBreakdownGroupBy(groupBy) }

    fun setEmptyNoteMode(mode: EmptyNoteMode) = launch { preferences.setEmptyNoteMode(mode) }

    fun setEmptyNoteText(text: String) = launch {
        preferences.setEmptyNoteText(text.take(DomainConstants.MAX_NOTE_LENGTH))
    }

    fun setHeaderTapFilter(enabled: Boolean) = launch { preferences.setHeaderTapFilter(enabled) }

    fun setSyncSchedule(schedule: SyncSchedule) = launch { sync?.setSchedule(schedule) }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(SettingsEvent.SaveFailed(error.code))
            }
        }
    }
}

internal fun syncSettingsOf(state: SyncState, schedule: SyncSchedule): SyncSettings = when (state) {
    SyncState.NotConfigured -> SyncSettings.Hidden
    SyncState.SignedIn, SyncState.Resuming -> SyncSettings.Active(schedule)
    SyncState.SignedOut, SyncState.IdentityUnknown, SyncState.SignOutUnfinished -> SyncSettings.SignedOut
}

object SettingsConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val ADD_SHEET_STATE_KEY = "currency_add_sheet"
    val UNUSUAL_FACTORS: List<Double> = listOf(2.0, 3.0, 4.0)
    val UNUSUAL_MAX_PER_MONTH: List<Int> = listOf(0, 1, 2, 3, 5)
    val MOST_USED_COUNTS: List<Int> = listOf(4, 6, 8, 10, 12)
    const val EXPORT_MIME_TYPE = "text/plain"
    const val LOG_HEADER_ITEMS = 2
    const val BASIS_POINTS_PER_PERCENT = 100.0
    const val RATE_DECIMALS = 1
}
