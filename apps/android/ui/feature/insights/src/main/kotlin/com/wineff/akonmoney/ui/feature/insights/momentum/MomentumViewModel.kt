package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.SavedTagPicker
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatPercentPoints
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.catchDomainError
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeParseException

private const val NO_SYMBOL = ""

class MomentumViewModel(
    private val savedState: SavedStateHandle,
    adjust: Boolean,
    private val momentum: MomentumRepository,
    tags: TagRepository,
    private val preferences: PreferencesRepository,
    private val currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val period =
        combine(
            savedState.getStateFlow(MomentumConstants.RANGE_KEY, InsightsRange.All.name),
            savedState.getStateFlow<String?>(MomentumConstants.FROM_KEY, null),
            savedState.getStateFlow<String?>(MomentumConstants.TO_KEY, null),
            ::periodOf,
        ).distinctUntilChanged()
    private val prefs = preferences.preferences()
    private val categories = prefs.map { it.categories }.distinctUntilChanged()
    private val main = currency.mainCurrency().distinctUntilChanged()
    private val allTags = tags.tags().distinctUntilChanged()
    private val liveTagIds = allTags.map { all -> all.mapTo(HashSet()) { it.id } }.distinctUntilChanged()
    private val settings =
        combine(prefs.map { it.momentum }, liveTagIds) { saved, ids -> saved.keepingTags(ids) }.distinctUntilChanged()
    private val customRange = savedState.getStateFlow(MomentumConstants.DIALOG_KEY, false)
    private val eventId = savedState.getStateFlow<Long?>(MomentumConstants.EVENT_KEY, null)
    private val draft = savedState.getStateFlow<SavedMomentumDraft?>(MomentumConstants.DRAFT_KEY, null)
    private val picker = savedState.getStateFlow<SavedTagPicker?>(MomentumConstants.PICKER_KEY, null)
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<MomentumEvent>(Channel.BUFFERED)
    private val latest = MutableStateFlow<Loaded?>(null)

    val events: Flow<MomentumEvent> = eventChannel.receiveAsFlow()

    private val loaded =
        combine(period, settings, main, ::Inputs).flatMapLatest { inputs ->
            val range = momentumRange(inputs.period, today)
            val options = inputs.settings.options(inputs.main.code)
            momentum.report(range, options).map { Loaded(inputs, range, options, it) }
        }.onEach { latest.value = it }

    private val parsed =
        combine(draft, main, ::Pair).mapLatest { (saved, main) -> saved?.let { parse(it, main) } }

    private val preview =
        combine(parsed.debounce(MomentumConstants.PREVIEW_DEBOUNCE_MILLIS), period, liveTagIds, ::Triple)
            .flatMapLatest { (parsed, period, live) ->
                if (parsed == null) {
                    flowOf(null)
                } else {
                    val threshold = parsed.amount.takeIf { parsed.draft.custom }
                    val options =
                        MomentumOptions(threshold, parsed.draft.excluded.filter { it in live }.distinct().sorted())
                    val range = momentumRange(period, today)
                    val known = latest.value?.takeIf { it.range == range && it.options == options }
                    if (known != null) {
                        flowOf(Preview(parsed, known.report))
                    } else {
                        momentum
                            .report(range, options)
                            .map<MomentumReport, Preview?> { Preview(parsed, it) }
                            .catchDomainError { Preview(parsed, null) }
                    }
                }
            }

    private val view = combine(customRange, eventId, draft, picker, parsed, ::View)

    val state: StateFlow<MomentumState> =
        combine(loaded, combine(allTags, categories, ::Pair), view, preview) {
                loaded,
                (tags, categories),
                view,
                preview,
            ->
            momentumState(loaded, tags, categories, view, preview)
        }.recoverLoad(loadRetry) { MomentumState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(MomentumConstants.STOP_TIMEOUT_MILLIS),
                MomentumState(),
            )

    init {
        if (adjust && savedState.get<Boolean>(MomentumConstants.DEEP_LINK_KEY) != true) {
            savedState[MomentumConstants.DEEP_LINK_KEY] = true
            viewModelScope.launch {
                val loaded = latest.filterNotNull().first()
                setDraft(draftOf(loaded.inputs.settings, loaded.inputs.main, loaded.report.autoThresholdMinor))
            }
        }
    }

    fun retry() = loadRetry.retry()

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            savedState[MomentumConstants.DIALOG_KEY] = true
            return
        }
        savedState[MomentumConstants.EVENT_KEY] = null
        savedState[MomentumConstants.RANGE_KEY] = range.name
        savedState[MomentumConstants.FROM_KEY] = null
        savedState[MomentumConstants.TO_KEY] = null
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        savedState[MomentumConstants.DIALOG_KEY] = false
        savedState[MomentumConstants.EVENT_KEY] = null
        savedState[MomentumConstants.RANGE_KEY] = InsightsRange.Custom.name
        savedState[MomentumConstants.FROM_KEY] = minOf(from, to).toString()
        savedState[MomentumConstants.TO_KEY] = maxOf(from, to).toString()
    }

    fun dismissDialog() {
        if (picker.value != null) {
            savedState[MomentumConstants.PICKER_KEY] = null
            return
        }
        savedState[MomentumConstants.DIALOG_KEY] = false
        savedState[MomentumConstants.EVENT_KEY] = null
        savedState[MomentumConstants.DRAFT_KEY] = null
    }

    fun openEvent(id: Long) {
        savedState[MomentumConstants.EVENT_KEY] = id
    }

    fun openExpense(id: Long) {
        savedState[MomentumConstants.EVENT_KEY] = null
        viewModelScope.launch { eventChannel.send(MomentumEvent.OpenExpense(id)) }
    }

    fun openAdjust() {
        val known = latest.value ?: return
        if (state.value.load != LoadState.Content) return
        setDraft(draftOf(known.inputs.settings, known.inputs.main, known.report.autoThresholdMinor))
    }

    private fun draftOf(saved: MomentumSettings, main: Currency, auto: Long?): SavedMomentumDraft {
        val custom = saved.customThreshold(main.code)
        val text = (custom ?: auto)?.let { minorToInput(it, main.exponent) }.orEmpty()
        return SavedMomentumDraft(custom != null, text, ArrayList(saved.excludedTagIds))
    }

    fun setCustom(custom: Boolean) = editDraft { current ->
        val text =
            if (custom && current.text.isBlank()) {
                latest.value?.let { minorToInput(it.report.autoThresholdMinor, it.inputs.main.exponent) }.orEmpty()
            } else {
                current.text
            }
        current.copy(custom = custom, text = text)
    }

    fun setAmount(text: String) = editDraft { it.copy(text = text) }

    fun removeExcluded(tagId: Long) = editDraft { it.copy(excluded = ArrayList(it.excluded - tagId)) }

    fun resetAdjust() = editDraft {
        val auto = latest.value?.let { minorToInput(it.report.autoThresholdMinor, it.inputs.main.exponent) }
        SavedMomentumDraft(false, auto.orEmpty(), ArrayList())
    }

    fun saveAdjust() {
        val current = draft.value ?: return
        viewModelScope.launch {
            val main = main.first()
            val amount = parse(current, main).amount
            if (current.custom && amount == null) return@launch
            val next =
                MomentumSettings.DEFAULT
                    .withAmount(amount.takeIf { current.custom }, main.code)
                    .copy(excludedTagIds = current.excluded)
                    .keepingTags(liveTagIds.first())
            try {
                preferences.setMomentumSettings(next)
                savedState[MomentumConstants.PICKER_KEY] = null
                savedState[MomentumConstants.DRAFT_KEY] = null
            } catch (error: DomainError) {
                eventChannel.send(MomentumEvent.SaveFailed(error.code))
            }
        }
    }

    fun openPicker() {
        val current = draft.value ?: return
        setPicker(TagPickerState(current.excluded.toList()))
    }

    fun pickerToggle(tagId: Long) = editPicker { it.toggle(tagId) }

    fun pickerRemove(tagId: Long) = editPicker { it.remove(tagId) }

    fun pickerQuery(query: String) = editPicker { it.withQuery(query) }

    fun pickerCategory(category: String?) = editPicker { it.withCategory(category) }

    fun confirmPicker() {
        val chosen = picker.value?.toState()?.selected ?: return
        setPicker(null)
        editDraft { it.copy(excluded = ArrayList(chosen)) }
    }

    private suspend fun parse(saved: SavedMomentumDraft, main: Currency): Parsed = when {
        !saved.custom -> Parsed(saved, null, null)
        saved.text.isBlank() -> Parsed(saved, null, ErrorCode.AmountNotPositive)
        else -> evaluate(saved, main)
    }

    private suspend fun evaluate(saved: SavedMomentumDraft, main: Currency): Parsed = try {
        val amount = currency.evaluateAmount(saved.text.trim(), main.code)
        if (amount > 0) Parsed(saved, amount, null) else Parsed(saved, null, ErrorCode.AmountNotPositive)
    } catch (error: DomainError) {
        Parsed(saved, null, error.code)
    }

    private fun editDraft(change: (SavedMomentumDraft) -> SavedMomentumDraft) {
        val current = draft.value ?: return
        setDraft(change(current))
    }

    private fun setDraft(next: SavedMomentumDraft?) {
        savedState[MomentumConstants.DRAFT_KEY] = next
    }

    private fun editPicker(change: (TagPickerState) -> TagPickerState) {
        val current = picker.value?.toState() ?: return
        setPicker(change(current))
    }

    private fun setPicker(next: TagPickerState?) {
        savedState[MomentumConstants.PICKER_KEY] = next?.let(SavedTagPicker::of)
    }

    private fun momentumState(
        loaded: Loaded,
        tags: List<Tag>,
        categories: List<String>,
        view: View,
        preview: Preview?,
    ): MomentumState {
        val report = loaded.report
        val format = loaded.inputs.main.format()
        val lookup = MomentumTags(tags)
        val custom = loaded.inputs.settings.customThreshold(loaded.inputs.main.code) != null
        val leftOut = lookup.known(loaded.inputs.settings.excludedTagIds.distinct()).map { it.name }
        val purchases = report.events.map { purchaseUi(it, report, lookup, format) }
        val counted = report.countedCount > 0
        val event = view.eventId?.let { id -> purchases.firstOrNull { it.id == id } }
        return MomentumState(
            load = LoadState.Content,
            period = loaded.inputs.period,
            from = loaded.range.from,
            to = loaded.range.to,
            today = today,
            empty = momentumEmpty(report),
            threshold = money(report.thresholdMinor, format),
            custom = custom,
            verdict = verdictUi(report, format, custom, leftOut),
            purchases = purchases,
            bins = if (counted) binsUi(report.bins) else emptyList(),
            categories = if (counted) report.byCategory.map { categoryUi(it, lookup) } else emptyList(),
            dialog =
            when {
                view.picker != null && view.draft != null -> MomentumDialog.Picker
                view.draft != null -> MomentumDialog.Adjust
                event != null -> MomentumDialog.Event(event)
                view.custom -> MomentumDialog.CustomRange
                else -> null
            },
            adjust = view.draft?.let { adjustUi(it, view.parsed, preview, lookup, loaded, format) },
            picker = view.picker?.toState(),
            groups = tagGroups(tags.filterNot { it.isTransfer }, categories),
            windowDays = report.rules.windowDays,
        )
    }

    private fun adjustUi(
        saved: SavedMomentumDraft,
        parsed: Parsed?,
        preview: Preview?,
        tags: MomentumTags,
        loaded: Loaded,
        format: CurrencyFormat,
    ): AdjustUi {
        val rules = (preview?.report ?: loaded.report).rules
        val amount = parsed?.takeIf { it.draft == saved }
        val error = amount?.error.takeIf { saved.custom }
        val invalid = error != null
        val current = preview?.takeIf { it.parsed.draft == saved }
        val report = preview?.report
        return AdjustUi(
            custom = saved.custom,
            text = saved.text,
            invalid = invalid,
            canSave = !saved.custom || amount?.amount != null,
            auto = report?.let { money(it.autoThresholdMinor, format) },
            count = current?.report?.events?.size?.takeIf { !invalid },
            excluded = tags.known(saved.excluded),
            symbol = loaded.inputs.main.symbol,
            floor = money(rules.floorMinor, format),
            zero = money(0L, format),
            topPercent = formatPercentPoints(rules.topPercent, MomentumConstants.PERCENT_DECIMALS),
            error = error,
            shown = if (saved.custom) saved.text else shownAuto((report ?: loaded.report).autoThresholdMinor, format),
        )
    }

    private fun shownAuto(minor: Long, format: CurrencyFormat): String =
        formatMoney(minor, CurrencyFormat(NO_SYMBOL, format.exponent), FractionMode.Auto)

    private data class Inputs(val period: InsightsPeriod, val settings: MomentumSettings, val main: Currency)

    private class Loaded(
        val inputs: Inputs,
        val range: DateRange,
        val options: MomentumOptions,
        val report: MomentumReport,
    )

    private data class Parsed(val draft: SavedMomentumDraft, val amount: Long?, val error: ErrorCode?)

    private class Preview(val parsed: Parsed, val report: MomentumReport?)

    private class View(
        val custom: Boolean,
        val eventId: Long?,
        val draft: SavedMomentumDraft?,
        val picker: SavedTagPicker?,
        val parsed: Parsed?,
    )
}

private fun dateOrNull(text: String?): LocalDate? = text?.let {
    try {
        LocalDate.parse(it)
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun periodOf(range: String, from: String?, to: String?): InsightsPeriod {
    val chosen = InsightsRange.entries.firstOrNull { it.name == range } ?: InsightsRange.All
    return if (chosen == InsightsRange.Custom) {
        InsightsPeriod(chosen, dateOrNull(from), dateOrNull(to))
    } else {
        InsightsPeriod(chosen)
    }
}
