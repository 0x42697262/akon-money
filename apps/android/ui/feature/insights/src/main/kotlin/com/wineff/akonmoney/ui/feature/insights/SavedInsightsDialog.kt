package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.report.GroupBy
import java.io.Serializable

internal enum class SavedInsightsDialogKind { CustomRange, ConfirmResetFilters }

internal data class SavedInsightsDialog(val kind: SavedInsightsDialogKind, val groupBy: GroupBy? = null) :
    Serializable {
    fun toDialog(): InsightsDialog? = when (kind) {
        SavedInsightsDialogKind.CustomRange -> InsightsDialog.CustomRange
        SavedInsightsDialogKind.ConfirmResetFilters -> groupBy?.let(InsightsDialog::ConfirmResetFilters)
    }

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(dialog: InsightsDialog?): SavedInsightsDialog? = when (dialog) {
            null -> null

            InsightsDialog.CustomRange -> SavedInsightsDialog(SavedInsightsDialogKind.CustomRange)

            is InsightsDialog.ConfirmResetFilters ->
                SavedInsightsDialog(SavedInsightsDialogKind.ConfirmResetFilters, dialog.groupBy)
        }
    }
}
