package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.chart.SavedBarSelection
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

private data class LegacyIncome(val beforeMinor: Long, val nowMinor: Long, val before: String, val now: String)

private data class Loaded(
    val steps: IncomeSteps,
    val result: LifestyleInflation,
    val main: Currency,
    val legacy: LegacyIncome?,
)

private data class Draft(
    val sheet: String?,
    val editing: YearMonth?,
    val month: YearMonth?,
    val beforeMonth: YearMonth?,
    val amount: String,
)

class InflationViewModel(
    private val savedState: SavedStateHandle,
    private val income: IncomeRepository,
    preferences: PreferencesRepository,
    private val currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val thisMonth: YearMonth = YearMonth.from(LocalDate.now(clock))
    private val error = MutableStateFlow<StepError?>(null)
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<InflationEvent>(Channel.BUFFERED)

    val events: Flow<InflationEvent> = eventChannel.receiveAsFlow()
    private var loaded: Loaded? = null

    private val main = currency.mainCurrency().distinctUntilChanged()
    private val legacy: Flow<LegacyIncome?> =
        combine(preferences.preferences().map { it.income }.distinctUntilChanged(), main, ::Pair)
            .mapLatest { (old, main) -> legacyOf(old, main) }
    private val data =
        combine(
            income.incomeSteps().distinctUntilChanged(),
            income.lifestyleInflation(LocalDate.now(clock)),
            main,
            legacy,
            ::Loaded,
        ).onEach { loaded = it }
    private val draft =
        combine(
            savedState.getStateFlow<String?>(InflationConstants.SHEET_KEY, null),
            savedState.getStateFlow<String?>(InflationConstants.EDITING_KEY, null),
            savedState.getStateFlow<String?>(InflationConstants.MONTH_KEY, null),
            savedState.getStateFlow<String?>(InflationConstants.BEFORE_MONTH_KEY, null),
            savedState.getStateFlow(InflationConstants.AMOUNT_KEY, ""),
        ) { sheet, editing, month, before, amount ->
            Draft(sheet, editing?.let(::monthOrNull), month?.let(::monthOrNull), before?.let(::monthOrNull), amount)
        }
    private val monthSelection =
        savedState
            .getStateFlow<SavedBarSelection?>(InflationConstants.SELECTION_KEY, null)
            .map(BarSelection::restore)

    val state: StateFlow<InflationState> =
        combine(data, draft, error, monthSelection) { loaded, draft, error, selection ->
            val format = loaded.main.format()
            val legacy = loaded.legacy?.takeUnless { loaded.steps.saved }
            InflationState(
                load = LoadState.Content,
                currencySymbol = loaded.main.symbol,
                body = inflationBody(loaded.result, format),
                steps = stepRows(loaded.steps.steps, format),
                migration = legacy?.let { MigrationUi(it.before, it.now) },
                sheet = sheetOf(draft, error, legacy),
                monthSelection = selection,
            )
        }.recoverLoad(loadRetry) { InflationState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(InflationConstants.STOP_TIMEOUT_MILLIS),
                InflationState(),
            )

    private fun sheetOf(draft: Draft, error: StepError?, legacy: LegacyIncome?): InflationSheet? = when (draft.sheet) {
        InflationConstants.SHEET_STEP ->
            InflationSheet.Step(draft.editing, draft.month ?: thisMonth, draft.amount, error)

        InflationConstants.SHEET_MIGRATE ->
            legacy?.let {
                InflationSheet.Migrate(
                    before = it.before,
                    now = it.now,
                    beforeMonth = draft.beforeMonth ?: defaultBeforeMonth(),
                    nowMonth = draft.month ?: thisMonth,
                    error = error,
                )
            }

        else -> null
    }

    private suspend fun legacyOf(old: Income, main: Currency): LegacyIncome? {
        val before = old.before.takeIf { it.isNotBlank() }?.let { evaluated(it, main) }
        val now = old.now.takeIf { it.isNotBlank() }?.let { evaluated(it, main) }
        if (before == null || now == null) return null
        val format = main.format()
        return LegacyIncome(before, now, inflationMoney(before, format), inflationMoney(now, format))
    }

    private suspend fun evaluated(text: String, main: Currency): Long? = try {
        currency.evaluateAmount(text, main.code).takeIf { it > 0 }
    } catch (_: DomainError) {
        null
    }

    fun retry() = loadRetry.retry()

    private suspend fun saving(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: DomainError) {
            eventChannel.send(InflationEvent.SaveFailed(error.code))
        }
    }

    fun selectMonths(selection: BarSelection) {
        savedState[InflationConstants.SELECTION_KEY] = selection.takeUnless { it.isEmpty }?.save()
    }

    fun openAddStep() = openSheet(InflationConstants.SHEET_STEP, editing = null, month = thisMonth, amount = "")

    fun openEditStep(month: YearMonth) {
        val current = loaded ?: return
        val step = current.steps.steps.firstOrNull { it.from == month } ?: return
        openSheet(
            InflationConstants.SHEET_STEP,
            editing = month,
            month = month,
            amount = minorToInput(step.amountMinor, current.main.exponent),
        )
    }

    fun setStepMonth(month: YearMonth) {
        savedState[InflationConstants.MONTH_KEY] = month.toString()
    }

    fun setStepAmount(text: String) {
        savedState[InflationConstants.AMOUNT_KEY] = text
        error.value = null
    }

    fun saveStep() {
        val current = loaded ?: return
        val editing = savedMonth(InflationConstants.EDITING_KEY)
        val month = savedMonth(InflationConstants.MONTH_KEY) ?: thisMonth
        val text = savedState.get<String>(InflationConstants.AMOUNT_KEY).orEmpty()
        viewModelScope.launch {
            val amount = evaluated(text, current.main)
            if (amount == null) {
                error.value = StepError.InvalidAmount
                return@launch
            }
            saving {
                income.setIncomeSteps(current.steps.with(IncomeStep(month, amount), replacing = editing))
                closeSheet()
            }
        }
    }

    fun deleteStep() {
        val current = loaded ?: return
        val editing = savedMonth(InflationConstants.EDITING_KEY) ?: return
        viewModelScope.launch {
            saving {
                income.setIncomeSteps(current.steps.without(editing))
                closeSheet()
            }
        }
    }

    fun dismissSheet() = closeSheet()

    fun openMigration() {
        savedState[InflationConstants.BEFORE_MONTH_KEY] = defaultBeforeMonth().toString()
        openSheet(InflationConstants.SHEET_MIGRATE, editing = null, month = thisMonth, amount = "")
    }

    fun setMigrationBefore(month: YearMonth) {
        savedState[InflationConstants.BEFORE_MONTH_KEY] = month.toString()
        error.value = null
    }

    fun setMigrationNow(month: YearMonth) {
        setStepMonth(month)
        error.value = null
    }

    fun acceptMigration() {
        val legacy = loaded?.legacy ?: return
        val before = savedMonth(InflationConstants.BEFORE_MONTH_KEY) ?: defaultBeforeMonth()
        val now = savedMonth(InflationConstants.MONTH_KEY) ?: thisMonth
        if (before >= now) {
            error.value = StepError.MonthOrder
            return
        }
        viewModelScope.launch {
            saving {
                income.setIncomeSteps(listOf(IncomeStep(before, legacy.beforeMinor), IncomeStep(now, legacy.nowMinor)))
                closeSheet()
            }
        }
    }

    fun dismissMigration() {
        closeSheet()
        viewModelScope.launch { saving { income.setIncomeSteps(emptyList()) } }
    }

    private fun defaultBeforeMonth(): YearMonth = thisMonth.minusMonths(InflationConstants.MIGRATION_LOOKBACK_MONTHS)

    private fun savedMonth(key: String): YearMonth? = savedState.get<String>(key)?.let(::monthOrNull)

    private fun openSheet(kind: String, editing: YearMonth?, month: YearMonth, amount: String) {
        error.value = null
        savedState[InflationConstants.EDITING_KEY] = editing?.toString()
        savedState[InflationConstants.MONTH_KEY] = month.toString()
        savedState[InflationConstants.AMOUNT_KEY] = amount
        savedState[InflationConstants.SHEET_KEY] = kind
    }

    private fun closeSheet() {
        error.value = null
        savedState[InflationConstants.SHEET_KEY] = null
        savedState[InflationConstants.EDITING_KEY] = null
        savedState[InflationConstants.MONTH_KEY] = null
        savedState[InflationConstants.BEFORE_MONTH_KEY] = null
        savedState[InflationConstants.AMOUNT_KEY] = ""
    }
}

internal fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}
