package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.navigation.Route
import java.time.LocalDate

enum class ReviewLoad { Loading, Content, Gone, Closed }

@Stable
class NewTagActions(
    val onName: (String) -> Unit = {},
    val onCategory: (String) -> Unit = {},
    val onCreate: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

@Immutable
data class DuplicateUi(val expense: Expense, val choice: DuplicateChoice)

@Immutable
data class ReviewRowUi(
    val id: Long,
    val title: String,
    val kind: ScanRowKind,
    val amountText: String,
    val date: LocalDate,
    val dateGuess: Boolean,
    val showDate: Boolean,
    val included: Boolean,
    val flag: ScanRowFlag?,
    val tags: List<Tag>,
    val suggested: Boolean,
    val reason: TagReason?,
    val newTag: String?,
    val duplicate: DuplicateUi?,
    val noteShortened: Boolean,
    val selected: Boolean,
)

@Immutable
data class NotUsedLine(val index: Int, val label: String, val amountText: String, val reason: ScanLineReason)

@Immutable
data class Reconciliation(
    val rowsText: String,
    val totalText: String,
    val differenceText: String?,
    val matches: Boolean,
)

sealed interface ReviewDialog {
    data object Discard : ReviewDialog

    data object SetDate : ReviewDialog

    data object PickDate : ReviewDialog

    data object Adjust : ReviewDialog

    data class Tags(val rowIds: List<Long>) : ReviewDialog

    data class NewTag(val rowId: Long, val name: String, val category: String) : ReviewDialog
}

@Immutable
data class ReviewState(
    val load: ReviewLoad = ReviewLoad.Loading,
    val requestKey: String = "",
    val today: LocalDate = LocalDate.MIN,
    val headerDate: LocalDate? = null,
    val savedCount: Int = 0,
    val sumText: String = "",
    val otherCurrencyCount: Int = 0,
    val reconciliation: Reconciliation? = null,
    val sharedNote: String = "",
    val sharedNoteOpen: Boolean = false,
    val sharedNoteMax: Int = 0,
    val sharedExample: String? = null,
    val rows: List<ReviewRowUi> = emptyList(),
    val notUsed: List<NotUsedLine> = emptyList(),
    val discountSeen: Boolean = false,
    val problems: List<ScanProblem> = emptyList(),
    val duplicateCount: Int = 0,
    val untaggedCount: Int = 0,
    val selecting: Boolean = false,
    val selectedCount: Int = 0,
    val highlighted: Long? = null,
    val saving: Boolean = false,
    val suggestTags: Boolean = true,
    val dialog: ReviewDialog? = null,
    val tagGroups: List<TagGroup> = emptyList(),
    val categories: List<String> = emptyList(),
    val picker: TagPickerState? = null,
) {
    val canSave: Boolean get() = savedCount > 0 && !saving
}

enum class ReviewMessage {
    RowDeleted,
    DatesSet,
    DuplicatesSkipped,
    TagSet,
    RowAdded,
    RowUpdated,
    LineAdded,
    TagCreated,
}

sealed interface ReviewEvent {
    data class Saved(val expenses: List<Expense>) : ReviewEvent

    data class Error(val code: ErrorCode) : ReviewEvent

    data class Message(
        val kind: ReviewMessage,
        val count: Int = 0,
        val date: LocalDate? = null,
        val name: String? = null,
    ) : ReviewEvent

    data class Navigate(val route: Route) : ReviewEvent

    data class ScrollTo(val index: Int) : ReviewEvent

    data object Close : ReviewEvent
}
