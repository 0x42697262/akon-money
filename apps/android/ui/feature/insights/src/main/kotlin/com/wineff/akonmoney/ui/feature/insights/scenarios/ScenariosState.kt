package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioPresetBlock
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import java.io.Serializable

enum class ScenariosPage { Home, Editor, Details }

enum class ScenariosEmpty { NoSpending, NoCompleteMonth }

enum class NewStep { Menu, Suggest, Solve }

sealed interface ChangeWords {
    data class Less(val percent: Int) : ChangeWords

    data class More(val percent: Int) : ChangeWords

    data object Half : ChangeWords

    data object NoneAtAll : ChangeWords

    data object NoChange : ChangeWords

    data class AtMost(val amount: String) : ChangeWords

    data class Paused(val months: Int) : ChangeWords

    data class Combined(val count: Int) : ChangeWords
}

data class RowKey(val tag: String) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class CardKey(val name: String, val occurrence: Int) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

@Immutable
data class CardUi(val name: String, val savings: String, val tags: List<Tag>, val more: Int, val key: CardKey)

@Immutable
data class HomeUi(val yearly: String, val cards: List<CardUi>, val unreadable: ErrorCode?)

@Immutable
data class TagRowUi(
    val name: String,
    val tag: Tag,
    val now: String,
    val next: String?,
    val nowFraction: Float,
    val nextFraction: Float,
    val words: ChangeWords?,
    val savings: String?,
    val noSpending: Boolean,
)

@Immutable
data class EditorUi(
    val name: String,
    val dirty: Boolean,
    val hasChanges: Boolean,
    val savingsYearMinor: Long,
    val savingsMonthMinor: Long,
    val scenarioYearMinor: Long,
    val baselineYear: String,
    val whatIfFraction: Float,
    val format: CurrencyFormat,
    val changed: List<TagRowUi>,
    val others: List<TagRowUi>,
)

@Immutable
data class SavingRowUi(val name: String, val tag: Tag, val savings: String, val fraction: Float)

@Immutable
data class GoalUi(val baselineMonths: Long, val scenarioMonths: Long) {
    val sooner: Long get() = baselineMonths - scenarioMonths

    val fraction: Float get() = if (baselineMonths > 0) scenarioMonths.toFloat() / baselineMonths else 1f
}

@Immutable
data class DetailsUi(
    val name: String,
    val savingsYear: String,
    val savingsMonth: String,
    val spentYear: String,
    val share: String,
    val byTag: List<SavingRowUi>,
    val growth: List<Float>,
    val growthFinal: String,
    val years: Int,
    val rate: String,
    val goalText: String,
    val setAsideText: String,
    val goalError: ErrorCode?,
    val setAsideError: ErrorCode?,
    val goal: GoalUi?,
    val symbol: String,
    val growsNothing: Boolean,
)

@Immutable
data class PresetUi(
    val code: ScenarioPresetCode,
    val savings: String,
    val tagCount: Int,
    val pausedTag: String?,
    val block: ScenarioPresetBlock?,
    val trimCount: Int,
    val trimCutPct: Int,
    val pauseMonths: Int,
    val largeFloor: String,
)

@Immutable
data class SolverRowUi(val name: String, val tag: Tag, val words: ChangeWords, val savings: String)

@Immutable
data class SolverUi(
    val text: String,
    val leaveBills: Boolean,
    val rows: List<SolverRowUi>,
    val target: String?,
    val achieved: String?,
    val short: Boolean,
    val error: ErrorCode?,
    val maxCutPct: Int,
    val symbol: String,
) {
    val canApply: Boolean get() = rows.isNotEmpty() && error == null
}

@Immutable
data class TagSheetUi(
    val name: String,
    val tag: Tag,
    val mode: ScenarioRuleKind?,
    val combined: Int,
    val cutPct: Int,
    val quickCuts: List<Int>,
    val cutStep: Int,
    val capText: String,
    val capError: ErrorCode?,
    val capMinor: Long,
    val capMaxMinor: Long,
    val capStepMinor: Long,
    val capChosen: String,
    val pauseMonths: Int,
    val pauseMin: Int,
    val pauseMax: Int,
    val now: String,
    val next: String?,
    val savings: String?,
    val symbol: String,
    val noSpending: Boolean,
) {
    val canFinish: Boolean get() = capError == null
}

@Immutable
data class NameSheetUi(val text: String, val replaces: Boolean, val thenSave: Boolean, val forCard: Boolean) {
    val canSubmit: Boolean get() = text.isNotBlank()
}

@Immutable
data class AdjustUi(
    val rateBp: Int,
    val maxBp: Int,
    val stepBp: Int,
    val rate: String,
    val years: Int,
    val choices: List<Int>,
    val windowMonths: Int,
)

sealed interface ScenarioSheet {
    data class New(val step: NewStep, val presets: List<PresetUi>, val solver: SolverUi?, val symbol: String) :
        ScenarioSheet

    data class Suggest(val presets: List<PresetUi>) : ScenarioSheet

    data class Solve(val solver: SolverUi?) : ScenarioSheet

    data class TagChange(val ui: TagSheetUi) : ScenarioSheet

    data class Name(val ui: NameSheetUi) : ScenarioSheet

    data class Adjust(val ui: AdjustUi) : ScenarioSheet
}

@Immutable
data class ScenariosState(
    val load: LoadState = LoadState.Loading,
    val page: ScenariosPage = ScenariosPage.Home,
    val empty: ScenariosEmpty? = null,
    val home: HomeUi? = null,
    val editor: EditorUi? = null,
    val details: DetailsUi? = null,
    val sheet: ScenarioSheet? = null,
    val unsavedDialog: Boolean = false,
)

sealed interface ScenariosSummary {
    data object Loading : ScenariosSummary

    data object NoSpending : ScenariosSummary

    data object NoCompleteMonth : ScenariosSummary

    data class Ready(val yearly: String) : ScenariosSummary

    data class Failed(val code: ErrorCode) : ScenariosSummary
}

sealed interface ScenarioUndo {
    data class Restore(val entry: SavedScenario, val at: Int) : ScenarioUndo

    data class Rules(val before: List<ScenarioRule>, val after: List<ScenarioRule>) : ScenarioUndo
}

sealed interface ScenariosEvent {
    data class Saved(val name: String) : ScenariosEvent

    data class Deleted(val name: String, val undo: ScenarioUndo) : ScenariosEvent

    data class Merged(val added: Int, val kept: Int, val undo: ScenarioUndo) : ScenariosEvent

    data class Failed(val code: ErrorCode) : ScenariosEvent

    data object StaleTags : ScenariosEvent
}

@Stable
class ScenariosActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onNew: () -> Unit = {},
    val onNewStep: (NewStep) -> Unit = {},
    val onStartScratch: (String) -> Unit = {},
    val onStartPreset: (ScenarioPresetCode, String) -> Unit = { _, _ -> },
    val onStartSolve: (String) -> Unit = {},
    val onSolveText: (String) -> Unit = {},
    val onLeaveBills: (Boolean) -> Unit = {},
    val onOpenSaved: (Int) -> Unit = {},
    val onRenameSaved: (Int) -> Unit = {},
    val onDeleteSaved: (Int) -> Unit = {},
    val onOpenTag: (String) -> Unit = {},
    val onMode: (ScenarioRuleKind) -> Unit = {},
    val onCut: (Int) -> Unit = {},
    val onCapText: (String) -> Unit = {},
    val onCap: (Long) -> Unit = {},
    val onPause: (Int) -> Unit = {},
    val onRemoveChange: () -> Unit = {},
    val onCloseSheet: () -> Unit = {},
    val onRename: () -> Unit = {},
    val onNameText: (String) -> Unit = {},
    val onConfirmName: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onAddSuggestions: () -> Unit = {},
    val onAddSolver: () -> Unit = {},
    val onMergePreset: (ScenarioPresetCode) -> Unit = {},
    val onMergeSolve: () -> Unit = {},
    val onDetails: () -> Unit = {},
    val onKeepEditing: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onSaveAndLeave: () -> Unit = {},
    val onGoalText: (String) -> Unit = {},
    val onSetAsideText: (String) -> Unit = {},
    val onAdjust: () -> Unit = {},
    val onRate: (Int) -> Unit = {},
    val onYears: (Int) -> Unit = {},
    val onResetAdjust: () -> Unit = {},
    val onSaveAdjust: () -> Unit = {},
)

data class DraftRule(val tag: String, val kind: String, val value: Double) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedScenarioDraft(
    val name: String,
    val rules: ArrayList<DraftRule>,
    val baselineName: String,
    val baselineRules: ArrayList<DraftRule>,
    val savedName: String?,
) : Serializable {
    val dirty: Boolean get() = name != baselineName || rules != baselineRules

    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedSheet(
    val kind: String,
    val step: String? = null,
    val tag: String? = null,
    val forSaved: String? = null,
    val thenSave: Boolean = false,
    val thenLeave: Boolean = false,
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedAdjust(val rateBp: Int, val years: Int, val reset: Boolean) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}
