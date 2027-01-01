package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumnChoice
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportFilter
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvFormat
import com.wineff.akonmoney.domain.model.CsvLayout
import com.wineff.akonmoney.domain.model.CsvPresets
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import java.io.Serializable
import java.time.LocalDate
import java.time.Month
import java.time.Year
import java.time.YearMonth

enum class CsvRange { ThisMonth, LastMonth, ThisYear, AllTime, Custom }

sealed interface CsvPresetChoice : Serializable {
    data class BuiltIn(val preset: CsvBuiltInPreset) : CsvPresetChoice {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class Saved(val name: String) : CsvPresetChoice {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data object Custom : CsvPresetChoice {
        private fun readResolve(): Any = Custom
    }
}

data class SavedCsvColumn(val key: CsvColumnKey, val header: String, val enabled: Boolean) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class CsvDraft(
    val preset: CsvPresetChoice = CsvPresetChoice.BuiltIn(CsvBuiltInPreset.Spreadsheet),
    val columns: ArrayList<SavedCsvColumn> = columnsOf(CsvPresets.layout(CsvBuiltInPreset.Spreadsheet)),
    val amountsDivided: Boolean = true,
    val dateOnly: Boolean = true,
    val tagsAsIds: Boolean = false,
    val separator: CsvSeparator = CsvSeparator.Comma,
    val range: CsvRange = CsvRange.ThisMonth,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val includeTagIds: ArrayList<Long> = ArrayList(),
    val excludeTagIds: ArrayList<Long> = ArrayList(),
    val currencyCode: String? = null,
) : Serializable {
    val layout: CsvLayout
        get() = CsvLayout(
            columns.map { CsvColumnChoice(it.key, it.header, it.enabled) },
            CsvFormat(amountsDivided, dateOnly, tagsAsIds, separator),
        )

    fun withLayout(next: CsvLayout, choice: CsvPresetChoice): CsvDraft = copy(
        preset = choice,
        columns = columnsOf(next),
        amountsDivided = next.format.amountsDivided,
        dateOnly = next.format.dateOnly,
        tagsAsIds = next.format.tagsAsIds,
        separator = next.format.separator,
    )

    fun filter(today: LocalDate): CsvExportFilter {
        val (start, end) = bounds(today)
        return CsvExportFilter(start, end, includeTagIds, excludeTagIds, currencyCode)
    }

    fun bounds(today: LocalDate): Pair<LocalDate?, LocalDate?> {
        val month = YearMonth.from(today)
        return when (range) {
            CsvRange.ThisMonth -> month.atDay(1) to month.atEndOfMonth()
            CsvRange.LastMonth -> month.minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
            CsvRange.ThisYear -> Year.from(today).let { it.atDay(1) to it.atMonth(Month.DECEMBER).atEndOfMonth() }
            CsvRange.AllTime -> null to null
            CsvRange.Custom -> from to to
        }
    }

    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

fun columnsOf(layout: CsvLayout): ArrayList<SavedCsvColumn> =
    ArrayList(layout.columns.map { SavedCsvColumn(it.key, it.header, it.enabled) })

sealed interface CsvSummaryState {
    data object Loading : CsvSummaryState

    data object NoColumns : CsvSummaryState

    data class Ready(val summary: CsvExportSummary) : CsvSummaryState

    data object Unavailable : CsvSummaryState
}

sealed interface CsvExportSheet {
    data object Columns : CsvExportSheet

    data object Format : CsvExportSheet

    data class Rename(val key: CsvColumnKey) : CsvExportSheet

    data object SavePreset : CsvExportSheet

    data class Tags(val query: String = "", val category: String? = null) : CsvExportSheet

    data object DateRange : CsvExportSheet
}

@Immutable
data class CsvExportState(
    val today: LocalDate,
    val preset: CsvPresetChoice = CsvPresetChoice.BuiltIn(CsvBuiltInPreset.Spreadsheet),
    val savedPresets: List<String> = emptyList(),
    val layout: CsvLayout = CsvPresets.layout(CsvBuiltInPreset.Spreadsheet),
    val range: CsvRange = CsvRange.ThisMonth,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val includeTags: List<Tag> = emptyList(),
    val excludeTags: List<Tag> = emptyList(),
    val groups: List<TagGroup> = emptyList(),
    val currencies: List<String> = emptyList(),
    val currencyCode: String? = null,
    val summary: CsvSummaryState = CsvSummaryState.Loading,
    val sheet: CsvExportSheet? = null,
    val busy: Boolean = false,
    val defaultHeaders: Map<CsvColumnKey, String> = emptyMap(),
) {
    val rowCount: Long get() = (summary as? CsvSummaryState.Ready)?.summary?.rowCount ?: 0

    val canExport: Boolean get() = !busy && rowCount > 0
}

sealed interface CsvExportEvent {
    data class Saved(val sizeBytes: Long) : CsvExportEvent

    data class Share(val uri: String) : CsvExportEvent

    data class PresetSaved(val name: String) : CsvExportEvent

    data class Failed(val code: ErrorCode) : CsvExportEvent
}
