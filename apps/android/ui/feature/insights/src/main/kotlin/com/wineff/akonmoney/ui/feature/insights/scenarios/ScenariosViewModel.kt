package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.catchDomainError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal sealed interface SavedLoad {
    data class Ready(val scenarios: List<SavedScenario>) : SavedLoad

    data class Unreadable(val code: ErrorCode) : SavedLoad
}

private class Base(
    val report: ScenariosReport,
    val saved: SavedLoad,
    val settings: ScenariosSettings,
    val main: Currency,
) {
    val growth: Int get() = settings.growth(report.rules)
    val years: Int get() = settings.years(report.rules)
    val scenarios: List<SavedScenario> get() = (saved as? SavedLoad.Ready)?.scenarios.orEmpty()
}

private sealed interface BaseLoad {
    data class Ready(val base: Base) : BaseLoad

    data class Failed(val code: ErrorCode) : BaseLoad
}

private class Parsed(val text: String, val minor: Long?, val error: ErrorCode?)

private class Goal(val goal: Parsed, val setAside: Parsed, val timeline: GoalTimeline?)

class ScenariosViewModel(
    private val savedState: SavedStateHandle,
    adjust: Boolean,
    private val scenarios: ScenariosRepository,
    tags: TagRepository,
    private val preferences: PreferencesRepository,
    private val currency: CurrencyRepository,
) : ViewModel() {
    private val page = savedState.getStateFlow(ScenariosConstants.PAGE_KEY, ScenariosPage.Home.name)
    private val draft = savedState.getStateFlow<SavedScenarioDraft?>(ScenariosConstants.DRAFT_KEY, null)
    private val sheet = savedState.getStateFlow<SavedSheet?>(ScenariosConstants.SHEET_KEY, null)
    private val unsaved = savedState.getStateFlow(ScenariosConstants.DIALOG_KEY, false)
    private val solveText = savedState.getStateFlow(ScenariosConstants.SOLVE_TEXT_KEY, "")
    private val leaveBills = savedState.getStateFlow(ScenariosConstants.LEAVE_BILLS_KEY, true)
    private val nameText = savedState.getStateFlow(ScenariosConstants.NAME_TEXT_KEY, "")
    private val capText = savedState.getStateFlow(ScenariosConstants.CAP_TEXT_KEY, "")
    private val adjustDraft = savedState.getStateFlow<SavedAdjust?>(ScenariosConstants.ADJUST_KEY, null)
    private val goalText = savedState.getStateFlow<String?>(ScenariosConstants.GOAL_TEXT_KEY, null)
    private val setAsideText = savedState.getStateFlow<String?>(ScenariosConstants.SET_ASIDE_TEXT_KEY, null)
    private val retries = MutableStateFlow(0)
    private val eventChannel = Channel<ScenariosEvent>(Channel.BUFFERED)
    private val edits = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val latest = MutableStateFlow<Base?>(null)
    private val latestImpact = MutableStateFlow<ScenarioImpact?>(null)
    private val latestTags = MutableStateFlow<List<Tag>?>(null)
    private val allTags = tags.tags().distinctUntilChanged().onEach { latestTags.value = it }

    val events: Flow<ScenariosEvent> = eventChannel.receiveAsFlow()

    private val saved: Flow<SavedLoad> =
        scenarios.saved().map<List<SavedScenario>, SavedLoad> { SavedLoad.Ready(it) }.catch { cause ->
            if (cause !is DomainError) throw cause
            emit(SavedLoad.Unreadable(cause.code))
        }

    private val baseLoad: Flow<BaseLoad> =
        retries.flatMapLatest {
            combine(
                scenarios.report(),
                saved,
                preferences.preferences().map { it.scenarios }.distinctUntilChanged(),
                currency.mainCurrency().distinctUntilChanged(),
                ::Base,
            ).onEach {
                latest.value = it
                followStoredRenames(it)
            }
                .map<Base, BaseLoad> { BaseLoad.Ready(it) }
                .catchDomainError { BaseLoad.Failed(it.code) }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(ScenariosConstants.STOP_TIMEOUT_MILLIS), replay = 1)

    private val base: Flow<Base> = baseLoad.filterIsInstance<BaseLoad.Ready>().map { it.base }

    private val impact: Flow<ScenarioImpact?> =
        combine(base, draft) { base, draft -> base to draft }.mapLatest { (base, draft) ->
            draft?.let { applyOrNull(base, it) }
        }.onEach { latestImpact.value = it }
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(ScenariosConstants.STOP_TIMEOUT_MILLIS), replay = 1)

    private val cardSavings: Flow<List<Long>> =
        base.mapLatest { base ->
            base.scenarios.map { scenarios.apply(base.report.baseline, it.rules, base.growth, 0).savingsAnnualMinor }
        }

    private val solver: Flow<SolverResult?> =
        combine(base, sheet, solveText, leaveBills) { base, sheet, text, leave -> SolveInput(base, sheet, text, leave) }
            .mapLatest { input -> if (input.open) solve(input) else null }

    private val goal: Flow<Goal?> =
        combine(base, goalText, setAsideText, impact) { base, goal, setAside, impact ->
            GoalInput(base, goal, setAside, impact)
        }
            .mapLatest { input -> input.impact?.let { goalOf(input) } }

    private val view =
        combine(page, draft, sheet, unsaved) { page, draft, sheet, unsaved -> View(page, draft, sheet, unsaved) }

    private val capCheck: Flow<Pair<String, ErrorCode?>> =
        combine(capText, base.map { it.main }.distinctUntilChanged(), ::Pair).mapLatest { (text, main) ->
            text to limitOf(text, main).second
        }

    private val texts =
        combine(
            combine(nameText, capText, adjustDraft, solveText, leaveBills) { name, cap, adjust, solve, leave ->
                Texts(name, cap, adjust, solve, leave, null)
            },
            capCheck,
        ) { texts, check -> texts.withCap(check.second.takeIf { check.first == texts.cap }) }

    private val content: Flow<ScenariosState> =
        combine(
            combine(base, allTags, ::Pair),
            view,
            texts,
            combine(impact, cardSavings, ::Pair),
            combine(solver, goal, ::Pair),
        ) {
                (base, tags),
                view,
                texts,
                (impact, savings),
                (solver, goal),
            ->
            ScenariosStateBuilder(
                base.report,
                base.saved,
                base.main.format(),
                ScenarioTags(tags),
                base.growth,
                base.years,
            )
                .build(view, texts, impact, savings, solver, goal)
        }.catchDomainError { ScenariosState(load = LoadState.Error) }

    val state: StateFlow<ScenariosState> =
        retries
            .flatMapLatest {
                baseLoad
                    .map { it is BaseLoad.Failed }
                    .distinctUntilChanged()
                    .flatMapLatest { failed -> if (failed) flowOf(ScenariosState(load = LoadState.Error)) else content }
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(ScenariosConstants.STOP_TIMEOUT_MILLIS),
                ScenariosState(),
            )

    init {
        viewModelScope.launch { for (edit in edits) edit() }
        if (adjust && savedState.get<Boolean>(ScenariosConstants.DEEP_LINK_KEY) != true) {
            viewModelScope.launch {
                latest.filterNotNull().first()
                savedState[ScenariosConstants.DEEP_LINK_KEY] = true
                openAdjust()
            }
        }
        viewModelScope.launch {
            latest.filterNotNull().first()
            combine(goalText, setAsideText, ::Pair)
                .filter { (goal, setAside) -> goal != null || setAside != null }
                .debounce(ScenariosConstants.GOAL_SAVE_DEBOUNCE_MILLIS)
                .collect { saveGoal() }
        }
    }

    fun retry() {
        retries.value += 1
    }

    fun back(): Boolean {
        when {
            sheet.value != null -> closeSheet()

            unsaved.value -> savedState[ScenariosConstants.DIALOG_KEY] = false

            page.value == ScenariosPage.Details.name -> setPage(ScenariosPage.Editor)

            page.value == ScenariosPage.Editor.name && draft.value?.dirty == true ->
                savedState[ScenariosConstants.DIALOG_KEY] = true

            page.value == ScenariosPage.Editor.name -> leaveEditor()

            else -> return false
        }
        return true
    }

    fun openNew() {
        if (latest.value?.saved is SavedLoad.Ready) setSheet(SavedSheet(SheetKinds.NEW, NewStep.Menu.name))
    }

    fun newStep(step: NewStep) {
        val current = sheet.value?.takeIf { it.kind == SheetKinds.NEW } ?: return
        if (step == NewStep.Solve &&
            current.step != NewStep.Solve.name
        ) {
            savedState[ScenariosConstants.LEAVE_BILLS_KEY] = true
        }
        setSheet(current.copy(step = step.name))
    }

    fun startScratch(name: String) = openEditor(draftOf(name, emptyList(), saved = false, fresh = false))

    fun startPreset(code: ScenarioPresetCode, name: String) {
        val preset = latest.value?.report?.presets?.firstOrNull { it.code == code && it.block == null } ?: return
        openEditor(draftOf(name, preset.rules, saved = false, fresh = true))
    }

    fun startSolve(name: String) {
        viewModelScope.launch {
            val rules = solvedRules() ?: return@launch
            openEditor(draftOf(name, rules, saved = false, fresh = true))
        }
    }

    fun setSolveText(text: String) {
        savedState[ScenariosConstants.SOLVE_TEXT_KEY] = text
    }

    fun setLeaveBills(leave: Boolean) {
        savedState[ScenariosConstants.LEAVE_BILLS_KEY] = leave
    }

    fun openSaved(index: Int) {
        val entry = latest.value?.scenarios?.getOrNull(index) ?: return
        openEditor(draftOf(entry.name, entry.rules, saved = true, fresh = false))
    }

    fun renameSaved(index: Int) {
        val entry = latest.value?.scenarios?.getOrNull(index) ?: return
        savedState[ScenariosConstants.NAME_TEXT_KEY] = entry.name
        setSheet(SavedSheet(SheetKinds.NAME, forSaved = entry.name))
    }

    fun deleteSaved(index: Int) {
        val all = latest.value?.scenarios ?: return
        val entry = all.getOrNull(index) ?: return
        viewModelScope.launch {
            if (!write(all.filterIndexed { position, _ -> position != index })) return@launch
            eventChannel.send(ScenariosEvent.Deleted(entry.name, ScenarioUndo.Restore(entry, index)))
        }
    }

    fun undo(token: ScenarioUndo) {
        when (token) {
            is ScenarioUndo.Restore -> restoreDeleted(token.entry, token.at)
            is ScenarioUndo.Rules -> queue { if (currentRules() == token.after) setRules(token.before) }
        }
    }

    private fun restoreDeleted(entry: SavedScenario, at: Int) {
        viewModelScope.launch {
            val all = latest.value?.scenarios ?: return@launch
            val position = at.coerceIn(0, all.size)
            if (all.none { it.name == entry.name }) write(all.take(position) + entry + all.drop(position))
        }
    }

    fun openTag(tag: String) {
        val change = currentRules().filter { it.tag == tag }
        val cap = change.singleOrNull()?.takeIf { it.kind == ScenarioRuleKind.CapMonthly }
        savedState[ScenariosConstants.CAP_TEXT_KEY] = cap?.let { capInput(tag) }.orEmpty()
        setSheet(SavedSheet(SheetKinds.TAG, tag = tag))
    }

    fun chooseMode(kind: ScenarioRuleKind) {
        val tag = openTagName() ?: return
        val own = currentRules().filter { it.tag == tag }
        val base = latest.value
        if (base != null && (own.size != 1 || own.single().kind != kind)) startMode(tag, kind, base)
    }

    private fun startMode(tag: String, kind: ScenarioRuleKind, base: Base) {
        val row = base.report.baseline.tags.firstOrNull { it.name == tag }
        val rules = base.report.rules
        val edit =
            when (kind) {
                ScenarioRuleKind.Multiplier -> ScenarioEdit.Cut(rules.defaultCutPct)
                ScenarioRuleKind.CapMonthly -> ScenarioEdit.Cap(row?.defaultCapMinor ?: 0L)
                ScenarioRuleKind.ZeroMonths -> ScenarioEdit.Pause(rules.defaultPauseMonths)
            }
        if (edit is ScenarioEdit.Cap) {
            savedState[ScenariosConstants.CAP_TEXT_KEY] = minorToInput(edit.monthlyMinor, base.main.exponent)
        }
        applyEdit(tag, edit)
    }

    fun setCut(percent: Int) {
        val tag = openTagName() ?: return
        applyEdit(tag, ScenarioEdit.Cut(percent.coerceIn(0, ScenariosConstants.WHOLE_PERCENT)))
    }

    fun setCapText(text: String) {
        val tag = openTagName() ?: return
        savedState[ScenariosConstants.CAP_TEXT_KEY] = text
        queue {
            val minor = latest.value?.main?.let { limitOf(text, it).first }
            if (minor != null) applyEditNow(tag, ScenarioEdit.Cap(minor))
        }
    }

    fun setCap(minor: Long) {
        val tag = openTagName() ?: return
        val main = latest.value?.main ?: return
        savedState[ScenariosConstants.CAP_TEXT_KEY] = minorToInput(minor.coerceAtLeast(0L), main.exponent)
        applyEdit(tag, ScenarioEdit.Cap(minor.coerceAtLeast(0L)))
    }

    fun setPause(months: Int) {
        val tag = openTagName() ?: return
        val rules = latest.value?.report?.rules ?: return
        applyEdit(tag, ScenarioEdit.Pause(months.coerceIn(rules.pauseMinMonths, rules.pauseMaxMonths)))
    }

    fun removeChange() {
        val tag = openTagName() ?: return
        queue { setRules(withoutTag(currentRules(), tag)) }
        closeSheet()
    }

    fun closeSheet() {
        setSheet(null)
        savedState[ScenariosConstants.ADJUST_KEY] = null
    }

    fun rename() {
        val current = draft.value ?: return
        savedState[ScenariosConstants.NAME_TEXT_KEY] = current.name
        setSheet(SavedSheet(SheetKinds.NAME))
    }

    fun setNameText(text: String) {
        savedState[ScenariosConstants.NAME_TEXT_KEY] = text
    }

    fun confirmName() {
        val open = sheet.value?.takeIf { it.kind == SheetKinds.NAME }
        val name = nameText.value.trim()
        if (open == null || name.isEmpty()) return
        val forSaved = open.forSaved
        if (forSaved != null) {
            renameEntry(forSaved, name)
        } else {
            editDraft { it.copy(name = name) }
            setSheet(null)
            if (open.thenSave) save(confirmed = true, leave = open.thenLeave)
        }
    }

    fun save(confirmed: Boolean = false, leave: Boolean = false) {
        val current = draft.value
        val base = latest.value
        if (current == null || base == null) return
        val collides = base.scenarios.any { it.name == current.name && it.name != current.savedName }
        if (collides && !confirmed) {
            savedState[ScenariosConstants.NAME_TEXT_KEY] = current.name
            setSheet(SavedSheet(SheetKinds.NAME, thenSave = true, thenLeave = leave))
        } else {
            writeDraft(current, base, leave)
        }
    }

    private fun writeDraft(snapshot: SavedScenarioDraft, base: Base, leave: Boolean) {
        queue {
            val current = draft.value ?: snapshot
            val stored = latest.value ?: base
            if (staleTags(current, stored)) {
                eventChannel.send(ScenariosEvent.StaleTags)
                return@queue
            }
            val written = write(savedWith(stored.scenarios, current.toSaved(), current.savedName))
            if (written) {
                editDraft {
                    it.copy(
                        baselineName = current.name,
                        baselineRules = ArrayList(current.rules),
                        savedName = current.name,
                    )
                }
                eventChannel.send(ScenariosEvent.Saved(current.name))
                if (leave) leaveEditor()
            }
        }
    }

    fun addSuggestions() = setSheet(SavedSheet(SheetKinds.SUGGEST))

    fun addSolver() {
        savedState[ScenariosConstants.LEAVE_BILLS_KEY] = true
        setSheet(SavedSheet(SheetKinds.SOLVE))
    }

    fun mergePreset(code: ScenarioPresetCode) {
        val preset = latest.value?.report?.presets?.firstOrNull { it.code == code && it.block == null } ?: return
        merge(preset.rules)
    }

    fun mergeSolve() {
        viewModelScope.launch { solvedRules()?.let(::merge) }
    }

    fun openDetails() {
        if (draft.value == null) return
        closeSheet()
        setPage(ScenariosPage.Details)
    }

    fun keepEditing() {
        savedState[ScenariosConstants.DIALOG_KEY] = false
    }

    fun discard() {
        savedState[ScenariosConstants.DIALOG_KEY] = false
        leaveEditor()
    }

    fun saveAndLeave() {
        savedState[ScenariosConstants.DIALOG_KEY] = false
        save(leave = true)
    }

    fun setGoalText(text: String) {
        savedState[ScenariosConstants.GOAL_TEXT_KEY] = text
    }

    fun setSetAsideText(text: String) {
        savedState[ScenariosConstants.SET_ASIDE_TEXT_KEY] = text
    }

    fun openAdjust() {
        val base = latest.value ?: return
        savedState[ScenariosConstants.ADJUST_KEY] = SavedAdjust(base.growth, base.years, reset = false)
        setSheet(SavedSheet(SheetKinds.ADJUST))
    }

    fun setRate(basisPoints: Int) {
        val rules = latest.value?.report?.rules ?: return
        val current = adjustDraft.value ?: return
        val clamped = basisPoints.coerceIn(0, rules.growthMaxBp)
        savedState[ScenariosConstants.ADJUST_KEY] = current.copy(rateBp = clamped, reset = false)
    }

    fun setYears(years: Int) {
        val known = latest.value?.report?.rules?.chartYears.orEmpty()
        val current = adjustDraft.value
        if (current != null && years in known) {
            savedState[ScenariosConstants.ADJUST_KEY] = current.copy(years = years, reset = false)
        }
    }

    fun resetAdjust() {
        val rules = latest.value?.report?.rules ?: return
        savedState[ScenariosConstants.ADJUST_KEY] =
            SavedAdjust(rules.growthDefaultBp, rules.chartYearsDefault, reset = true)
    }

    fun saveAdjust() {
        val current = adjustDraft.value ?: return
        val base = latest.value ?: return
        val next =
            if (current.reset) {
                base.settings.withGrowth(null, null)
            } else {
                base.settings.withGrowth(current.rateBp, current.years)
            }
        viewModelScope.launch {
            try {
                preferences.setScenariosSettings(next)
                closeSheet()
            } catch (error: DomainError) {
                eventChannel.send(ScenariosEvent.Failed(error.code))
            }
        }
    }

    private suspend fun applyOrNull(base: Base, draft: SavedScenarioDraft): ScenarioImpact? = try {
        scenarios.apply(base.report.baseline, draft.rules.toRules(), base.growth, base.years)
    } catch (error: DomainError) {
        eventChannel.send(ScenariosEvent.Failed(error.code))
        null
    }

    private fun followStoredRenames(base: Base) {
        val current = draft.value ?: return
        val stored = base.scenarios.firstOrNull { it.name == current.savedName } ?: return
        val renamed = storedRenames(current.baselineRules, stored.rules)
        if (renamed.isNotEmpty()) queue { editDraft { it.renamingTags(renamed) } }
    }

    private fun staleTags(current: SavedScenarioDraft, base: Base): Boolean {
        val live = latestTags.value?.mapTo(HashSet()) { it.name } ?: return false
        val stored = base.scenarios.firstOrNull {
            it.name == current.savedName
        }?.rules.orEmpty().mapTo(HashSet()) { it.tag }
        return current.rules.any { it.tag !in live && it.tag !in stored }
    }

    private fun currentRules(): List<ScenarioRule> = draft.value?.rules?.toRules().orEmpty()

    private fun openTagName(): String? = sheet.value?.takeIf { it.kind == SheetKinds.TAG }?.tag

    private fun capInput(tag: String): String? {
        val base = latest.value
        val rule = currentRules().firstOrNull { it.tag == tag && it.kind == ScenarioRuleKind.CapMonthly }
        if (base == null || rule == null) return null
        return capMinorOf(rule, base)?.let { minorToInput(it, base.main.exponent) }
    }

    private fun capMinorOf(rule: ScenarioRule, base: Base): Long? =
        latestImpact.value?.tags?.firstOrNull { it.name == rule.tag }
            ?.change
            ?.takeIf { it.kind == ScenarioRuleKind.CapMonthly }
            ?.capMonthlyMinor
            ?: base.report.baseline.tags.firstOrNull { it.name == rule.tag }?.defaultCapMinor

    private fun applyEdit(tag: String, edit: ScenarioEdit) {
        queue { applyEditNow(tag, edit) }
    }

    private fun queue(edit: suspend () -> Unit) {
        edits.trySend(edit)
    }

    private suspend fun applyEditNow(tag: String, edit: ScenarioEdit) {
        val base = latest.value ?: return
        val rule = scenarios.rule(tag, edit, base.report.baseline.exponent)
        setRules(withRule(currentRules(), rule))
    }

    private fun setRules(rules: List<ScenarioRule>) = editDraft { it.copy(rules = rules.toDraftRules()) }

    private fun editDraft(change: (SavedScenarioDraft) -> SavedScenarioDraft) {
        val current = draft.value ?: return
        savedState[ScenariosConstants.DRAFT_KEY] = change(current)
    }

    private fun merge(add: List<ScenarioRule>) {
        setSheet(null)
        queue {
            val current = draft.value ?: return@queue
            val result = merged(current.rules.toRules(), add)
            setRules(result.rules)
            eventChannel.send(
                ScenariosEvent.Merged(
                    result.added,
                    result.kept,
                    ScenarioUndo.Rules(current.rules.toRules(), result.rules),
                ),
            )
        }
    }

    private fun renameEntry(from: String, to: String) {
        val all = latest.value?.scenarios ?: return
        val entry = all.firstOrNull { it.name == from } ?: return
        viewModelScope.launch {
            if (write(savedWith(all, entry.copy(name = to), from))) setSheet(null)
        }
    }

    private suspend fun write(next: List<SavedScenario>): Boolean = try {
        scenarios.replaceSaved(next)
        true
    } catch (error: DomainError) {
        eventChannel.send(ScenariosEvent.Failed(error.code))
        false
    }

    private fun openEditor(next: SavedScenarioDraft) {
        savedState[ScenariosConstants.DRAFT_KEY] = next
        savedState[ScenariosConstants.DIALOG_KEY] = false
        setSheet(null)
        setPage(ScenariosPage.Editor)
    }

    private fun leaveEditor() {
        setPage(ScenariosPage.Home)
        savedState[ScenariosConstants.DRAFT_KEY] = null
    }

    private fun setPage(next: ScenariosPage) {
        savedState[ScenariosConstants.PAGE_KEY] = next.name
    }

    private fun setSheet(next: SavedSheet?) {
        savedState[ScenariosConstants.SHEET_KEY] = next
    }

    private suspend fun solvedRules(): List<ScenarioRule>? {
        val base = latest.value ?: return null
        val target = parseAmount(solveText.value, base.main).minor
        return target?.let {
            scenarios.solve(base.report.baseline, it, leaveBills.value).rules
        }?.takeIf { it.isNotEmpty() }
    }

    private suspend fun solve(input: SolveInput): SolverResult {
        val parsed = parseAmount(input.text, input.base.main)
        val target =
            parsed.minor ?: return SolverResult(input.text, null, null, parsed.error.takeIf { input.text.isNotBlank() })
        val proposal = scenarios.solve(input.base.report.baseline, target, input.leaveBills)
        val impact = scenarios.apply(input.base.report.baseline, proposal.rules, input.base.growth, 0)
        return SolverResult(input.text, proposal, impact, null)
    }

    private suspend fun goalOf(input: GoalInput): Goal {
        val main = input.base.main
        val goal =
            parseAmount(input.goal ?: storedText(input.base.settings.goal(main.code), main), main)
        val setAside =
            parseAmount(
                input.setAside ?: storedText(input.base.settings.setAside(main.code), main),
                main,
            )
        val savings = input.impact?.savingsAnnualMinor ?: 0L
        val timeline =
            if (goal.minor != null &&
                setAside.minor != null
            ) {
                scenarios.goal(goal.minor, setAside.minor, savings)
            } else {
                null
            }
        return Goal(goal, setAside, timeline)
    }

    private fun storedText(minor: Long?, main: Currency): String = minor?.let {
        minorToInput(it, main.exponent)
    }.orEmpty()

    private suspend fun saveGoal() {
        val base = latest.value ?: return
        val main = base.main
        val goal = goalText.value?.let { parseAmount(it, main) }
        val setAside = setAsideText.value?.let { parseAmount(it, main) }
        val invalid = listOfNotNull(goal, setAside).any { it.error != null && it.text.isNotBlank() }
        val goalMinor = if (goal == null) base.settings.goal(main.code) else goal.minor
        val setAsideMinor = if (setAside == null) base.settings.setAside(main.code) else setAside.minor
        val next = base.settings.withAmounts(goalMinor, setAsideMinor, main.code)
        if (!invalid && next != base.settings) storeSettings(next)
    }

    private suspend fun storeSettings(next: ScenariosSettings) {
        try {
            preferences.setScenariosSettings(next)
        } catch (error: DomainError) {
            eventChannel.send(ScenariosEvent.Failed(error.code))
        }
    }

    private suspend fun limitOf(text: String, main: Currency): Pair<Long?, ErrorCode?> = try {
        scenarios.limit(text.trim(), main.code) to null
    } catch (error: DomainError) {
        null to error.code
    }

    private suspend fun parseAmount(text: String, main: Currency): Parsed {
        val trimmed = text.trim()
        return when {
            trimmed.isEmpty() -> Parsed(text, null, ErrorCode.AmountNotPositive)

            else ->
                try {
                    val minor = currency.evaluateAmount(trimmed, main.code)
                    if (minor > 0) Parsed(text, minor, null) else Parsed(text, null, ErrorCode.AmountNotPositive)
                } catch (error: DomainError) {
                    Parsed(text, null, error.code)
                }
        }
    }

    private inner class ScenariosStateBuilder(
        val report: ScenariosReport,
        val saved: SavedLoad,
        val format: CurrencyFormat,
        val tags: ScenarioTags,
        val growth: Int,
        val years: Int,
    ) {
        fun build(
            view: View,
            texts: Texts,
            impact: ScenarioImpact?,
            savings: List<Long>,
            solver: SolverResult?,
            goal: Goal?,
        ): ScenariosState {
            val draft = view.draft
            val page = ScenariosPage.entries.firstOrNull { it.name == view.page } ?: ScenariosPage.Home
            if (draft != null && impact == null) return ScenariosState(load = LoadState.Loading, page = page)
            val shown = if (draft == null) ScenariosPage.Home else page
            val rules = draft?.rules?.toRules().orEmpty()
            return ScenariosState(
                load = LoadState.Content,
                page = shown,
                empty = scenariosEmpty(report),
                home = homeUi(report, saved, savings, tags, format),
                editor = if (draft != null && impact != null) editorUi(draft, rules, impact, tags, format) else null,
                details = if (draft != null && impact != null) details(draft, impact, goal) else null,
                sheet = view.sheet?.let { sheetUi(it, texts, draft, rules, impact, solver) },
                unsavedDialog = view.unsaved && draft != null,
            )
        }

        private fun details(draft: SavedScenarioDraft, impact: ScenarioImpact, goal: Goal?): DetailsUi = detailsUi(
            draft.name,
            impact,
            tags,
            format,
            DetailsInput(
                goalText = goal?.goal?.text.orEmpty(),
                setAsideText = goal?.setAside?.text.orEmpty(),
                goalError = goal?.goal?.error.takeIf { goal?.goal?.text?.isNotBlank() == true },
                setAsideError = goal?.setAside?.error.takeIf { goal?.setAside?.text?.isNotBlank() == true },
                goal = goal?.timeline,
                growthBp = growth,
                years = years,
            ),
        )

        private fun sheetUi(
            open: SavedSheet,
            texts: Texts,
            draft: SavedScenarioDraft?,
            rules: List<ScenarioRule>,
            impact: ScenarioImpact?,
            solver: SolverResult?,
        ): ScenarioSheet? {
            val solverUi = { solverUi(solver, texts.solve, texts.leaveBills, report.rules, tags, format) }
            return when (open.kind) {
                SheetKinds.NEW -> {
                    val step = NewStep.entries.firstOrNull { it.name == open.step } ?: NewStep.Menu
                    ScenarioSheet.New(
                        step,
                        presetsUi(report, format),
                        solverUi().takeIf {
                            step == NewStep.Solve
                        },
                        format.symbol,
                    )
                }

                SheetKinds.SUGGEST -> ScenarioSheet.Suggest(presetsUi(report, format))

                SheetKinds.SOLVE -> ScenarioSheet.Solve(solverUi())

                SheetKinds.TAG -> tagSheet(open, texts, rules, impact)

                SheetKinds.NAME -> nameSheet(open, texts, draft)

                SheetKinds.ADJUST -> texts.adjust?.let { adjust -> ScenarioSheet.Adjust(adjustUi(adjust)) }

                else -> null
            }
        }

        private fun nameSheet(open: SavedSheet, texts: Texts, draft: SavedScenarioDraft?): ScenarioSheet {
            val name = texts.name.trim()
            val own = open.forSaved ?: draft?.savedName
            val replaces = (saved as? SavedLoad.Ready)?.scenarios.orEmpty().any { it.name == name && it.name != own }
            return ScenarioSheet.Name(NameSheetUi(texts.name, replaces, open.thenSave, open.forSaved != null))
        }

        private fun adjustUi(adjust: SavedAdjust): AdjustUi = AdjustUi(
            rateBp = adjust.rateBp,
            maxBp = report.rules.growthMaxBp,
            stepBp = report.rules.growthStepBp,
            rate = ratePercent(adjust.rateBp),
            years = adjust.years,
            choices = report.rules.chartYears,
            windowMonths = report.rules.windowMonths,
        )

        private fun tagSheet(
            open: SavedSheet,
            texts: Texts,
            rules: List<ScenarioRule>,
            impact: ScenarioImpact?,
        ): ScenarioSheet? {
            val name = open.tag ?: return null
            val row = impact?.tags?.firstOrNull { it.name == name }
            val baseRow = report.baseline.tags.firstOrNull { it.name == name }
            val own = rules.filter { it.tag == name }
            val change = row?.change
            val capMinor = change?.capMonthlyMinor?.takeIf { change.kind == ScenarioRuleKind.CapMonthly } ?: 0L
            val capMax = (baseRow?.capMaxMinor ?: report.rules.capStepMinor).coerceAtLeast(report.rules.capStepMinor)
            val capError = texts.capError.takeIf { own.singleOrNull()?.kind == ScenarioRuleKind.CapMonthly }
            return ScenarioSheet.TagChange(
                TagSheetUi(
                    name = name,
                    tag = tags.of(name, row?.tagId ?: baseRow?.tagId),
                    mode = own.singleOrNull()?.kind,
                    combined = own.size,
                    cutPct = change?.cutPct?.takeIf { change.kind == ScenarioRuleKind.Multiplier } ?: 0,
                    quickCuts = report.rules.quickCutsPct,
                    cutStep = report.rules.cutStepPct,
                    capText = texts.cap,
                    capError = capError,
                    capMinor = capMinor,
                    capMaxMinor = capMax,
                    capStepMinor = report.rules.capStepMinor,
                    capChosen = money(capMinor, format),
                    pauseMonths = change?.pauseMonths?.takeIf { change.kind == ScenarioRuleKind.ZeroMonths } ?: 0,
                    pauseMin = report.rules.pauseMinMonths,
                    pauseMax = report.rules.pauseMaxMonths,
                    now = money(row?.monthlyMinor ?: baseRow?.monthlyMinor ?: 0L, format),
                    next = row?.takeIf { it.change != null }?.let { money(it.scenarioMonthlyMinor, format) },
                    savings = row?.takeIf { it.change != null }?.let { money(it.savingsAnnualMinor, format) },
                    symbol = format.symbol,
                    noSpending = row?.hasSpending == false,
                ),
            )
        }
    }

    private class SolveInput(val base: Base, sheet: SavedSheet?, val text: String, val leaveBills: Boolean) {
        val open: Boolean =
            sheet?.kind == SheetKinds.SOLVE || (sheet?.kind == SheetKinds.NEW && sheet.step == NewStep.Solve.name)
    }

    private class GoalInput(val base: Base, val goal: String?, val setAside: String?, val impact: ScenarioImpact?)

    private class View(val page: String, val draft: SavedScenarioDraft?, val sheet: SavedSheet?, val unsaved: Boolean)

    private class Texts(
        val name: String,
        val cap: String,
        val adjust: SavedAdjust?,
        val solve: String,
        val leaveBills: Boolean,
        val capError: ErrorCode?,
    ) {
        fun withCap(error: ErrorCode?): Texts = Texts(name, cap, adjust, solve, leaveBills, error)
    }
}
