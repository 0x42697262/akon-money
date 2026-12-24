package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

private const val NO_SYMBOL = ""
private const val CELL_SEPARATOR = ":"

class ImpulseViewModel(
    private val savedState: SavedStateHandle,
    adjust: Boolean,
    private val impulse: ImpulseRepository,
    tags: TagRepository,
    private val preferences: PreferencesRepository,
    private val currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val period =
        combine(
            savedState.getStateFlow(ImpulseConstants.RANGE_KEY, InsightsRange.All.name),
            savedState.getStateFlow<String?>(ImpulseConstants.FROM_KEY, null),
            savedState.getStateFlow<String?>(ImpulseConstants.TO_KEY, null),
            ::periodOf,
        ).distinctUntilChanged()
    private val prefs = preferences.preferences()
    private val categories = prefs.map { it.categories }.distinctUntilChanged()
    private val main = currency.mainCurrency().distinctUntilChanged()
    private val allTags = tags.tags().distinctUntilChanged()
    private val liveTagIds = allTags.map { all -> all.mapTo(HashSet()) { it.id } }.distinctUntilChanged()
    private val settings =
        combine(prefs.map { it.impulse }, liveTagIds) { saved, ids -> saved.keepingTags(ids) }.distinctUntilChanged()
    private val customRange = savedState.getStateFlow(ImpulseConstants.DIALOG_KEY, false)
    private val month = savedState.getStateFlow<String?>(ImpulseConstants.MONTH_KEY, null)
    private val cell = savedState.getStateFlow<String?>(ImpulseConstants.CELL_KEY, null)
    private val draft = savedState.getStateFlow<SavedImpulseDraft?>(ImpulseConstants.DRAFT_KEY, null)
    private val picker = savedState.getStateFlow<SavedTagPicker?>(ImpulseConstants.PICKER_KEY, null)
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<ImpulseEvent>(Channel.BUFFERED)
    private val latest = MutableStateFlow<Loaded?>(null)

    val events: Flow<ImpulseEvent> = eventChannel.receiveAsFlow()

    private val loaded =
        combine(period, settings, main, ::Inputs).flatMapLatest { inputs ->
            val range = impulseRange(inputs.period, today)
            val options = inputs.settings.options(inputs.main.code)
            impulse.report(range, options).map { Loaded(inputs, range, it) }
        }.onEach { latest.value = it }

    private val parsed =
        combine(draft, main, ::Pair).mapLatest { (saved, main) -> saved?.let { parse(it, main) } }

    private val preview =
        combine(parsed.debounce(ImpulseConstants.PREVIEW_DEBOUNCE_MILLIS), period, liveTagIds, ::Triple)
            .flatMapLatest { (parsed, period, live) ->
                val options = parsed?.let { previewOptions(it, live) }
                if (parsed == null || options == null) {
                    flowOf(null)
                } else {
                    val range = impulseRange(period, today)
                    val known = latest.value?.takeIf { it.range == range && it.report.matches(options) }
                    if (known != null) {
                        flowOf(Preview(parsed, known.report))
                    } else {
                        impulse
                            .report(range, options)
                            .map<ImpulseReport, Preview?> { Preview(parsed, it) }
                            .catchDomainError { Preview(parsed, null) }
                    }
                }
            }

    private val view = combine(customRange, combine(month, cell, ::Pair), draft, picker, parsed, ::View)

    val state: StateFlow<ImpulseState> =
        combine(loaded, combine(allTags, categories, ::Pair), view, preview) {
                loaded,
                (tags, categories),
                view,
                preview,
            ->
            impulseState(loaded, tags, categories, view, preview)
        }.recoverLoad(loadRetry) { ImpulseState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(ImpulseConstants.STOP_TIMEOUT_MILLIS),
                ImpulseState(),
            )

    init {
        if (adjust && savedState.get<Boolean>(ImpulseConstants.DEEP_LINK_KEY) != true) {
            viewModelScope.launch {
                val loaded = latest.filterNotNull().first()
                savedState[ImpulseConstants.DEEP_LINK_KEY] = true
                setDraft(draftOf(loaded))
            }
        }
    }

    fun retry() = loadRetry.retry()

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            savedState[ImpulseConstants.DIALOG_KEY] = true
            return
        }
        clearSelection()
        savedState[ImpulseConstants.RANGE_KEY] = range.name
        savedState[ImpulseConstants.FROM_KEY] = null
        savedState[ImpulseConstants.TO_KEY] = null
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        savedState[ImpulseConstants.DIALOG_KEY] = false
        clearSelection()
        savedState[ImpulseConstants.RANGE_KEY] = InsightsRange.Custom.name
        savedState[ImpulseConstants.FROM_KEY] = minOf(from, to).toString()
        savedState[ImpulseConstants.TO_KEY] = maxOf(from, to).toString()
    }

    fun dismissDialog() {
        if (picker.value != null) {
            savedState[ImpulseConstants.PICKER_KEY] = null
            return
        }
        savedState[ImpulseConstants.DIALOG_KEY] = false
        savedState[ImpulseConstants.DRAFT_KEY] = null
    }

    fun selectMonth(chosen: YearMonth) {
        val key = chosen.toString()
        savedState[ImpulseConstants.MONTH_KEY] = key.takeIf { it != month.value }
    }

    fun selectCell(day: DayOfWeek, part: ImpulseDayPart) {
        val key = cellKey(day, part)
        savedState[ImpulseConstants.CELL_KEY] = key.takeIf { it != cell.value }
    }

    fun openAdjust() {
        val known = latest.value ?: return
        if (state.value.load != LoadState.Content) return
        setDraft(draftOf(known))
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

    fun removeTag(tagId: Long) = editDraft { it.copy(tags = ArrayList(it.tags - tagId)) }

    fun resetAdjust() = editDraft {
        val known = latest.value
        val auto = known?.let { minorToInput(it.report.autoThresholdMinor, it.inputs.main.exponent) }
        SavedImpulseDraft(false, auto.orEmpty(), ArrayList(known?.report?.defaultTagIds.orEmpty()))
    }

    fun saveAdjust() {
        val current = draft.value ?: return
        viewModelScope.launch {
            val main = main.first()
            val amount = parse(current, main).amount
            val live = liveTagIds.first()
            if (current.custom && amount == null) return@launch
            if (current.tags.none { it in live }) return@launch
            val next =
                ImpulseSettings.DEFAULT
                    .withAmount(amount.takeIf { current.custom }, main.code)
                    .withTags(current.tags)
                    .keepingTags(live)
            try {
                preferences.setImpulseSettings(next)
                savedState[ImpulseConstants.PICKER_KEY] = null
                savedState[ImpulseConstants.DRAFT_KEY] = null
            } catch (error: DomainError) {
                eventChannel.send(ImpulseEvent.SaveFailed(error.code))
            }
        }
    }

    fun openPicker() {
        val current = draft.value ?: return
        setPicker(TagPickerState(current.tags.toList()))
    }

    fun pickerToggle(tagId: Long) = editPicker { it.toggle(tagId) }

    fun pickerRemove(tagId: Long) = editPicker { it.remove(tagId) }

    fun pickerQuery(query: String) = editPicker { it.withQuery(query) }

    fun pickerCategory(category: String?) = editPicker { it.withCategory(category) }

    fun confirmPicker() {
        val chosen = picker.value?.toState()?.selected ?: return
        setPicker(null)
        editDraft { it.copy(tags = ArrayList(chosen)) }
    }

    private fun previewOptions(parsed: Parsed, live: Set<Long>): ImpulseOptions? {
        val tagIds = parsed.draft.tags.filter { it in live }.distinct().sorted()
        val waiting = parsed.draft.custom && parsed.amount == null
        return if (tagIds.isEmpty() ||
            waiting
        ) {
            null
        } else {
            ImpulseOptions(parsed.amount.takeIf { parsed.draft.custom }, tagIds)
        }
    }

    private fun clearSelection() {
        savedState[ImpulseConstants.MONTH_KEY] = null
        savedState[ImpulseConstants.CELL_KEY] = null
    }

    private fun draftOf(loaded: Loaded): SavedImpulseDraft {
        val main = loaded.inputs.main
        val custom = loaded.inputs.settings.customThreshold(main.code)
        val text = minorToInput(custom ?: loaded.report.autoThresholdMinor, main.exponent)
        return SavedImpulseDraft(custom != null, text, ArrayList(loaded.report.tagIds))
    }

    private suspend fun parse(saved: SavedImpulseDraft, main: Currency): Parsed = when {
        !saved.custom -> Parsed(saved, null, null)
        saved.text.isBlank() -> Parsed(saved, null, ErrorCode.AmountNotPositive)
        else -> evaluate(saved, main)
    }

    private suspend fun evaluate(saved: SavedImpulseDraft, main: Currency): Parsed = try {
        val amount = currency.evaluateAmount(saved.text.trim(), main.code)
        if (amount > 0) Parsed(saved, amount, null) else Parsed(saved, null, ErrorCode.AmountNotPositive)
    } catch (error: DomainError) {
        Parsed(saved, null, error.code)
    }

    private fun editDraft(change: (SavedImpulseDraft) -> SavedImpulseDraft) {
        val current = draft.value ?: return
        setDraft(change(current))
    }

    private fun setDraft(next: SavedImpulseDraft?) {
        savedState[ImpulseConstants.DRAFT_KEY] = next
    }

    private fun editPicker(change: (TagPickerState) -> TagPickerState) {
        val current = picker.value?.toState() ?: return
        setPicker(change(current))
    }

    private fun setPicker(next: TagPickerState?) {
        savedState[ImpulseConstants.PICKER_KEY] = next?.let(SavedTagPicker::of)
    }

    private fun impulseState(
        loaded: Loaded,
        tags: List<Tag>,
        categories: List<String>,
        view: View,
        preview: Preview?,
    ): ImpulseState {
        val report = loaded.report
        val format = loaded.inputs.main.format()
        val lookup = ImpulseTags(tags)
        val custom = loaded.inputs.settings.customThreshold(loaded.inputs.main.code) != null
        val months = monthBarsUi(report, format)
        val heat = heatUi(report, format)
        val (monthKey, cellKey) = view.selection
        return ImpulseState(
            load = LoadState.Content,
            period = loaded.inputs.period,
            from = loaded.range.from,
            to = loaded.range.to,
            empty = impulseEmpty(report),
            headline = headlineUi(report, today, format, custom, loaded.range),
            topTags = topTagsUi(report, lookup, format),
            moreTags = (report.topTags.size - ImpulseConstants.TOP_TAGS).coerceAtLeast(0),
            months = months,
            monthsCapped = report.months.size > months.size,
            selectedMonth = monthKey?.let { key -> months.firstOrNull { it.month.toString() == key } },
            weekdays = weekdaysUi(report, format),
            heat = heat,
            dayParts = dayPartsUi(report.rules),
            selectedCell = cellKey?.let { key -> heat.firstOrNull { cellKey(it.day, it.part) == key } },
            untimed = report.untimedCount,
            dialog =
            when {
                view.picker != null && view.draft != null -> ImpulseDialog.Picker
                view.draft != null -> ImpulseDialog.Adjust
                view.custom -> ImpulseDialog.CustomRange
                else -> null
            },
            adjust = view.draft?.let { adjustUi(it, view.parsed, preview, lookup, loaded, format) },
            picker = view.picker?.toState(),
            groups = tagGroups(tags.filterNot { it.isTransfer }, categories),
        )
    }

    private fun adjustUi(
        saved: SavedImpulseDraft,
        parsed: Parsed?,
        preview: Preview?,
        tags: ImpulseTags,
        loaded: Loaded,
        format: CurrencyFormat,
    ): AdjustUi {
        val rules = loaded.report.rules
        val amount = parsed?.takeIf { it.draft == saved }
        val error = amount?.error.takeIf { saved.custom }
        val invalid = error != null
        val chosen = tags.known(saved.tags)
        val current = preview?.takeIf { it.parsed.draft == saved }?.report?.current
        val ready = !invalid && chosen.isNotEmpty()
        return AdjustUi(
            custom = saved.custom,
            text = saved.text,
            shown = if (saved.custom) saved.text else shownAuto(loaded.report.autoThresholdMinor, format),
            invalid = invalid,
            error = error,
            canSave = chosen.isNotEmpty() && (!saved.custom || amount?.amount != null),
            auto = money(loaded.report.autoThresholdMinor, format),
            count = current?.smallCount?.takeIf { ready },
            rate = current?.let { rate(it.ratePct) }?.takeIf { ready },
            month = current?.month?.takeIf { ready },
            tags = chosen,
            noTags = chosen.isEmpty(),
            symbol = loaded.inputs.main.symbol,
            percentile = formatPercentPoints(rules.percentile, ImpulseConstants.PERCENT_DECIMALS),
            step = money(rules.stepMinor, format),
            floor = money(rules.floorMinor, format),
            cap = money(rules.capMinor, format),
            zero = money(0L, format),
        )
    }

    private fun shownAuto(minor: Long, format: CurrencyFormat): String =
        formatMoney(minor, CurrencyFormat(NO_SYMBOL, format.exponent), FractionMode.Auto)

    private data class Inputs(val period: InsightsPeriod, val settings: ImpulseSettings, val main: Currency)

    private class Loaded(val inputs: Inputs, val range: DateRange, val report: ImpulseReport)

    private data class Parsed(val draft: SavedImpulseDraft, val amount: Long?, val error: ErrorCode?)

    private class Preview(val parsed: Parsed, val report: ImpulseReport?)

    private class View(
        val custom: Boolean,
        val selection: Pair<String?, String?>,
        val draft: SavedImpulseDraft?,
        val picker: SavedTagPicker?,
        val parsed: Parsed?,
    )
}

private fun ImpulseReport.matches(options: ImpulseOptions): Boolean =
    thresholdMinor == (options.thresholdMinor ?: autoThresholdMinor) && tagIds == options.tagIds

private fun cellKey(day: DayOfWeek, part: ImpulseDayPart): String = day.name + CELL_SEPARATOR + part.name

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
