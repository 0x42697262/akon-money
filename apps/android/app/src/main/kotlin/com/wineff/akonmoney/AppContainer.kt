package com.wineff.akonmoney

import android.content.Context
import com.wineff.akonmoney.data.DataLayer
import com.wineff.akonmoney.domain.currency.ProvisionalRateRefresher
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

interface AppContainer {
    val expenses: ExpenseRepository
    val tags: TagRepository
    val reports: ReportRepository
    val currency: CurrencyRepository
    val preferences: PreferencesRepository
    val income: IncomeRepository
    val projection: ProjectionRepository
    val compare: CompareRepository
    val unusual: UnusualRepository
    val backup: BackupRepository
    val debugLog: DebugLogRepository
    val rateRefresher: ProvisionalRateRefresher
}

class DataAppContainer(context: Context) : AppContainer {
    private val data = DataLayer(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val expenses: ExpenseRepository get() = data.expenses
    override val tags: TagRepository get() = data.tags
    override val reports: ReportRepository get() = data.reports
    override val currency: CurrencyRepository get() = data.currency
    override val preferences: PreferencesRepository get() = data.preferences
    override val income: IncomeRepository get() = data.income
    override val projection: ProjectionRepository get() = data.projection
    override val compare: CompareRepository get() = data.compare
    override val unusual: UnusualRepository get() = data.unusual
    override val backup: BackupRepository get() = data.backup
    override val debugLog: DebugLogRepository get() = data.debugLog
    override val rateRefresher: ProvisionalRateRefresher =
        ProvisionalRateRefresher(
            refresh = data.currency::refreshProvisional,
            scope = scope,
            now = System::currentTimeMillis,
        )
}
