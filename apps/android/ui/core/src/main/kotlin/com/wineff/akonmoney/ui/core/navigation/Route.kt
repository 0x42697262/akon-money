package com.wineff.akonmoney.ui.core.navigation

import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime

data class ExpenseSeed(
    val expression: String = "",
    val currencyCode: String? = null,
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val tagIds: List<Long> = emptyList(),
    val note: String = "",
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class HistorySeed(
    val tagIds: List<Long> = emptyList(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
    val weekdays: List<Int> = emptyList(),
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

sealed interface Route : Serializable {
    data object Home : Route

    data object History : Route

    data object Insights : Route

    data object More : Route

    data object Tags : Route

    data object Settings : Route

    data object SettingsAppearance : Route

    data object SettingsGeneral : Route

    data object SettingsTags : Route

    data object SettingsAdvanced : Route

    data object SettingsCurrency : Route

    data object SettingsSync : Route

    data object DebugLog : Route

    data object LifestyleInflation : Route

    data object Projection : Route

    data object CompareTags : Route

    data object UnusualSpending : Route

    data object About : Route

    data object Backup : Route

    data object CsvExport : Route

    data object NeedsDate : Route

    data object Sync : Route

    data object SyncCreateAccount : Route

    data object SyncChangePassphrase : Route

    data object SyncResetServer : Route

    data class SyncSignIn(val accountName: String = "") : Route

    data class SyncRecover(val accountName: String = "") : Route

    data class HistoryFiltered(val seed: HistorySeed) : Route

    data class InsightDetail(val detail: InsightDrill) : Route

    data class Momentum(val adjust: Boolean = false) : Route

    data class Impulse(val adjust: Boolean = false) : Route

    data class Scenarios(val adjust: Boolean = false) : Route

    data object SettingsScanning : Route

    data object AddChooser : Route

    data object ScanSourceChooser : Route

    data object ScanProcessing : Route

    data object ScanReview : Route

    data class ScanCapture(val source: ScanSource, val target: String? = null) : Route

    data class AddExpense(val seed: ExpenseSeed = ExpenseSeed(), val target: DraftTarget? = null) : Route

    data class EditExpense(val expenseId: Long) : Route

    data class NewExpenseForm(val seed: ExpenseSeed, val target: DraftTarget? = null) : Route
}

enum class ScanSource { Camera, Gallery }
