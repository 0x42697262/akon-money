package com.wineff.akonmoney.data

import android.content.Context
import com.wineff.akonmoney.data.backup.BackupRepositoryImpl
import com.wineff.akonmoney.data.backup.ContentResolverStreams
import com.wineff.akonmoney.data.compare.CompareRepositoryImpl
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.EventLog
import com.wineff.akonmoney.data.core.FfiCore
import com.wineff.akonmoney.data.currency.CurrencyRepositoryImpl
import com.wineff.akonmoney.data.debuglog.DebugLogFile
import com.wineff.akonmoney.data.debuglog.DebugLogRepositoryImpl
import com.wineff.akonmoney.data.expense.DateRepairRepositoryImpl
import com.wineff.akonmoney.data.expense.ExpenseRepositoryImpl
import com.wineff.akonmoney.data.impulse.ImpulseRepositoryImpl
import com.wineff.akonmoney.data.income.IncomeRepositoryImpl
import com.wineff.akonmoney.data.momentum.MomentumRepositoryImpl
import com.wineff.akonmoney.data.preferences.PreferencesRepositoryImpl
import com.wineff.akonmoney.data.preview.ReportPreviewRepositoryImpl
import com.wineff.akonmoney.data.projection.ProjectionRepositoryImpl
import com.wineff.akonmoney.data.rates.FrankfurterRateSource
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.data.report.ReportRepositoryImpl
import com.wineff.akonmoney.data.scenarios.ScenariosRepositoryImpl
import com.wineff.akonmoney.data.tag.TagRepositoryImpl
import com.wineff.akonmoney.data.unusual.UnusualRepositoryImpl
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.time.Clock

class DataLayer(
    context: Context,
    scope: CoroutineScope,
    rateSource: RateSource = FrankfurterRateSource(),
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    clock: Clock,
    databaseName: String = DataConstants.DATABASE_FILE_NAME,
) : AutoCloseable {
    private val appContext: Context = context.applicationContext
    private val streams = ContentResolverStreams(appContext.contentResolver)
    private val log =
        DebugLogRepositoryImpl(
            DebugLogFile(
                log = File(appContext.filesDir, DebugLogConstants.LOG_FILE_NAME),
                flag = File(appContext.filesDir, DebugLogConstants.FLAG_FILE_NAME),
                clock = clock,
                maxBytes = DebugLogConstants.MAX_LOG_BYTES,
                trimToBytes = DebugLogConstants.TRIM_TO_BYTES,
            ),
            dispatcher.limitedParallelism(1),
            streams,
            scope,
        )
    private val runner =
        CoreRunner(
            open = { FfiCore(databaseFile(appContext, databaseName).path) },
            dispatcher = dispatcher,
            clock = clock,
            onError = log::recordError,
            log = EventLog(log::record),
        )

    val expenses: ExpenseRepository = ExpenseRepositoryImpl(runner)
    val dateRepair: DateRepairRepository = DateRepairRepositoryImpl(runner)
    val tags: TagRepository = TagRepositoryImpl(runner)
    val reports: ReportRepository = ReportRepositoryImpl(runner)
    val currency: CurrencyRepository = CurrencyRepositoryImpl(runner, rateSource)
    val preferences: PreferencesRepository = PreferencesRepositoryImpl(runner)
    val income: IncomeRepository = IncomeRepositoryImpl(runner)
    val projection: ProjectionRepository = ProjectionRepositoryImpl(runner)
    val compare: CompareRepository = CompareRepositoryImpl(runner)
    val unusual: UnusualRepository = UnusualRepositoryImpl(runner)
    val momentum: MomentumRepository = MomentumRepositoryImpl(runner)
    val impulse: ImpulseRepository = ImpulseRepositoryImpl(runner)
    val scenarios: ScenariosRepository = ScenariosRepositoryImpl(runner)
    val previews: ReportPreviewRepository = ReportPreviewRepositoryImpl(runner)
    val backup: BackupRepository =
        BackupRepositoryImpl(runner, streams, appContext.cacheDir)
    val debugLog: DebugLogRepository = log

    override fun close() = runner.close()
}

private fun databaseFile(context: Context, name: String): File =
    context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
