package com.wineff.akonmoney

import android.content.Context
import com.wineff.akonmoney.data.DataLayer
import com.wineff.akonmoney.domain.currency.ProvisionalRateRefresher
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(context: Context) {
    private val data = DataLayer(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val expenses: ExpenseRepository get() = data.expenses
    val tags: TagRepository get() = data.tags
    val reports: ReportRepository get() = data.reports
    val currency: CurrencyRepository get() = data.currency
    val preferences: PreferencesRepository get() = data.preferences
    val backup: BackupRepository get() = data.backup
    val debugLog: DebugLogRepository get() = data.debugLog
    val rateRefresher: ProvisionalRateRefresher =
        ProvisionalRateRefresher(
            refresh = data.currency::refreshProvisional,
            scope = scope,
            now = System::currentTimeMillis,
        )
}
