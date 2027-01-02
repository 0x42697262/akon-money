package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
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
data class DuplicateUi(val expense: Expense?, val choice: DuplicateChoice, val photoNumber: Int? = null)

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
    val conversion: RowConversion? = null,
    val unsureDollar: Boolean = false,
    val unsureInherited: Boolean = false,
    val unsureMain: Boolean = false,
    val unsureUnrated: Boolean = false,
)

@Immutable
sealed interface RowConversion {
    data class Exact(val mainText: String) : RowConversion

    data class AtRate(val mainText: String, val rateDate: LocalDate?) : RowConversion

    data class NoRate(val currencyCode: String) : RowConversion
}

enum class CurrencyChoiceKind { Found, Main, Recent, MostUsedDollar, Dollar, None }

@Immutable
data class CurrencyChoice(val code: String, val symbol: String, val kind: CurrencyChoiceKind, val selected: Boolean)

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

    data class CurrencyMenu(val rowId: Long) : ReviewDialog

    data class SelectionCurrency(val rowIds: List<Long>) : ReviewDialog

    data class AllCurrencies(val rowIds: List<Long>) : ReviewDialog
}

enum class PhotoPhase { Ready, Failed, Reading }

@Immutable
data class ReviewPhotoUi(
    val key: String,
    val number: Int,
    val thumbnail: ScanPreview?,
    val phase: PhotoPhase,
    val failure: ScanFailure? = null,
    val confirmation: ScanConfirmation? = null,
    val name: String? = null,
    val collapsed: Boolean = false,
    val section: ReviewState? = null,
)

@Immutable
data class ReviewState(
    val load: ReviewLoad = ReviewLoad.Loading,
    val requestKey: String = "",
    val today: LocalDate = LocalDate.MIN,
    val headerDate: LocalDate? = null,
    val savedCount: Int = 0,
    val sumText: String = "",
    val severalCurrencies: Boolean = false,
    val mainTotalText: String? = null,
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
    val batchDuplicateCount: Int = 0,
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
    val currencyChoices: List<CurrencyChoice> = emptyList(),
    val allCurrencies: List<CurrencyChoice> = emptyList(),
    val photos: List<ReviewPhotoUi> = emptyList(),
    val several: Boolean = false,
    val layout: ScanReviewLayout = ScanReviewLayout.Sections,
    val savingPhotos: Int = 0,
) {
    val canSave: Boolean get() = savedCount > 0 && !saving

    val requestKeys: List<String>
        get() = photos.mapNotNull { it.section?.requestKey }.ifEmpty { listOf(requestKey).filter { it.isNotEmpty() } }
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
    CurrencySet,
    PhotoRemoved,
    PhotoGone,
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
