package com.wineff.akonmoney

import android.content.Context
import androidx.work.WorkerFactory
import com.wineff.akonmoney.data.DataLayer
import com.wineff.akonmoney.data.scan.ScanNotifier
import com.wineff.akonmoney.data.sync.SyncConfiguration
import com.wineff.akonmoney.domain.currency.ProvisionalRateRefresher
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.logName
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CsvExportRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.domain.sync.SyncRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

interface AppContainer {
    val expenses: ExpenseRepository
    val dateRepair: DateRepairRepository
    val tags: TagRepository
    val usuallyNext: UsuallyNextRepository
    val reports: ReportRepository
    val currency: CurrencyRepository
    val preferences: PreferencesRepository
    val income: IncomeRepository
    val projection: ProjectionRepository
    val compare: CompareRepository
    val unusual: UnusualRepository
    val momentum: MomentumRepository
    val impulse: ImpulseRepository
    val scenarios: ScenariosRepository
    val previews: ReportPreviewRepository
    val backup: BackupRepository
    val csvExport: CsvExportRepository
    val debugLog: DebugLogRepository
    val sync: SyncRepository
    val rateRefresher: ProvisionalRateRefresher
    val clock: Clock
    val scans: ScanRepository
    val scanImages: ScanImages
    val scanSettings: ScanSettingsRepository
    val scanSession: ScanSession

    fun onForeground() {
        rateRefresher.onForeground()
    }

    fun onAppOpened() = Unit

    fun onFreshStart() = Unit
}

class DataAppContainer(context: Context, syncConfiguration: SyncConfiguration?) : AppContainer {
    override val clock: Clock = SystemZoneClock()
    private val scope: CoroutineScope = applicationScope(Dispatchers.Default, ::recordBackgroundFailure)
    private val data: DataLayer = DataLayer(context, scope, clock = clock, syncConfiguration = syncConfiguration)

    init {
        data.recordProcessExits()
    }

    override val expenses: ExpenseRepository get() = data.expenses
    override val dateRepair: DateRepairRepository get() = data.dateRepair
    override val tags: TagRepository get() = data.tags
    override val usuallyNext: UsuallyNextRepository get() = data.usuallyNext
    override val reports: ReportRepository get() = data.reports
    override val currency: CurrencyRepository get() = data.currency
    override val preferences: PreferencesRepository get() = data.preferences
    override val income: IncomeRepository get() = data.income
    override val projection: ProjectionRepository get() = data.projection
    override val compare: CompareRepository get() = data.compare
    override val unusual: UnusualRepository get() = data.unusual
    override val momentum: MomentumRepository get() = data.momentum
    override val impulse: ImpulseRepository get() = data.impulse
    override val scenarios: ScenariosRepository get() = data.scenarios
    override val previews: ReportPreviewRepository get() = data.previews
    override val backup: BackupRepository get() = data.backup
    override val csvExport: CsvExportRepository get() = data.csvExport
    override val sync: SyncRepository get() = data.sync
    override val scans: ScanRepository get() = data.scans
    override val scanImages: ScanImages get() = data.scanImages
    override val scanSettings: ScanSettingsRepository get() = data.scanSettings
    override val scanSession: ScanSession by lazy {
        ScanSession(
            images = data.scanImages,
            scans = data.scans,
            settings = data.scanSettings,
            mainCurrency = { data.currency.mainCurrency().first().code },
            notifications = ScanNotifier(context),
            scope = scope,
            elapsedNanos = System::nanoTime,
        )
    }
    val workerFactory: WorkerFactory get() = data.workerFactory

    override fun onAppOpened() {
        scope.launch { data.onAppOpened() }
    }

    override fun onFreshStart() {
        scope.launch { data.scanImages.discardEarlierCaptures() }
    }

    override val debugLog: DebugLogRepository get() = data.debugLog
    override val rateRefresher: ProvisionalRateRefresher =
        ProvisionalRateRefresher(
            refresh = data.currency::refreshProvisional,
            scope = scope,
            now = clock::millis,
            onFailure = ::recordRefreshFailure,
        )

    private fun recordBackgroundFailure(error: Throwable) =
        recordFailure(AppLogConstants.BACKGROUND_FAILURE_EVENT, error)

    private fun recordRefreshFailure(error: DomainError) = recordFailure(AppLogConstants.REFRESH_FAILED_EVENT, error)

    private fun recordFailure(event: String, error: Throwable) = data.debugLog.record(
        LogLevel.Error,
        AppLogConstants.APP_SERVICE,
        event,
        failureFields(error),
    )
}

internal fun failureFields(error: Throwable): Map<String, Any?> {
    val kind = AppLogConstants.KIND_FIELD to error.javaClass.simpleName
    return when (error) {
        is DomainError -> mapOf(kind, AppLogConstants.CODE_FIELD to error.code.logName())
        else -> mapOf(kind)
    }
}

class SystemZoneClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId): Clock = Clock.system(zone)

    override fun instant(): Instant = Instant.now()

    override fun millis(): Long = System.currentTimeMillis()

    override fun equals(other: Any?): Boolean = other is SystemZoneClock

    override fun hashCode(): Int = SystemZoneClock::class.hashCode()

    override fun toString(): String = NAME_PREFIX + zone.id + NAME_SUFFIX

    private companion object {
        const val NAME_PREFIX = "SystemZoneClock["
        const val NAME_SUFFIX = "]"
    }
}
