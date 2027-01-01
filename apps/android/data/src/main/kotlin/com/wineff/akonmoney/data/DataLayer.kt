package com.wineff.akonmoney.data

import android.content.Context
import androidx.core.content.FileProvider
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import com.wineff.akonmoney.data.backup.BackupRepositoryImpl
import com.wineff.akonmoney.data.backup.ContentResolverStreams
import com.wineff.akonmoney.data.backup.CsvExportRepositoryImpl
import com.wineff.akonmoney.data.compare.CompareRepositoryImpl
import com.wineff.akonmoney.data.core.AkonCore
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.EventLog
import com.wineff.akonmoney.data.core.FfiCore
import com.wineff.akonmoney.data.currency.CurrencyRepositoryImpl
import com.wineff.akonmoney.data.debuglog.AndroidProcessExits
import com.wineff.akonmoney.data.debuglog.DebugLogFile
import com.wineff.akonmoney.data.debuglog.DebugLogRepositoryImpl
import com.wineff.akonmoney.data.debuglog.ProcessExitLog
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
import com.wineff.akonmoney.data.scan.AndroidScanImages
import com.wineff.akonmoney.data.scan.ScanRepositoryImpl
import com.wineff.akonmoney.data.scan.ScanSettingsRepositoryImpl
import com.wineff.akonmoney.data.scenarios.ScenariosRepositoryImpl
import com.wineff.akonmoney.data.sync.AndroidKeyStoreSealer
import com.wineff.akonmoney.data.sync.AutomaticBackupFiles
import com.wineff.akonmoney.data.sync.HttpsSyncSender
import com.wineff.akonmoney.data.sync.KeystoreBridge
import com.wineff.akonmoney.data.sync.RotationOwedRecord
import com.wineff.akonmoney.data.sync.SyncConfiguration
import com.wineff.akonmoney.data.sync.SyncRepositoryImpl
import com.wineff.akonmoney.data.sync.SyncWorkerFactory
import com.wineff.akonmoney.data.sync.ThirdPartyNotices
import com.wineff.akonmoney.data.sync.WorkManagerSyncScheduling
import com.wineff.akonmoney.data.sync.syncAfterLocalWrites
import com.wineff.akonmoney.data.tag.TagRepositoryImpl
import com.wineff.akonmoney.data.unusual.UnusualRepositoryImpl
import com.wineff.akonmoney.data.usual.UsuallyNextRepositoryImpl
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CsvExportRepository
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
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.ffi.SyncConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.time.Clock

class DataLayer internal constructor(
    context: Context,
    scope: CoroutineScope,
    rateSource: RateSource,
    dispatcher: CoroutineDispatcher,
    clock: Clock,
    databaseName: String,
    syncConfiguration: SyncConfiguration?,
    openCore: (String) -> AkonCore,
) : AutoCloseable {
    constructor(
        context: Context,
        scope: CoroutineScope,
        rateSource: RateSource = FrankfurterRateSource(),
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        clock: Clock,
        databaseName: String = DataConstants.DATABASE_FILE_NAME,
        syncConfiguration: SyncConfiguration? = SyncConfiguration.fromBuild(),
    ) : this(context, scope, rateSource, dispatcher, clock, databaseName, syncConfiguration, ::FfiCore)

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
            open = { openCore(databaseFile(appContext, databaseName).path) },
            dispatcher = dispatcher,
            clock = clock,
            onError = log::recordError,
            log = EventLog(log::record),
        )

    val expenses: ExpenseRepository = ExpenseRepositoryImpl(runner)
    val dateRepair: DateRepairRepository = DateRepairRepositoryImpl(runner)
    val tags: TagRepository = TagRepositoryImpl(runner)
    val usuallyNext: UsuallyNextRepository = UsuallyNextRepositoryImpl(runner)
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
    private val csvExportImpl =
        CsvExportRepositoryImpl(runner, streams, File(appContext.cacheDir, DataConstants.CSV_SHARE_DIR)) { file ->
            FileProvider.getUriForFile(appContext, appContext.packageName + DataConstants.CSV_SHARE_AUTHORITY, file)
                .toString()
        }
    val csvExport: CsvExportRepository = csvExportImpl
    val debugLog: DebugLogRepository = log
    val scans: ScanRepository =
        ScanRepositoryImpl(runner) { code, date -> currency.rateFor(code, date) is RateResolution.Resolved }
    val scanImages: ScanImages by lazy { AndroidScanImages(appContext, dispatcher, clock::millis) }
    val scanSettings: ScanSettingsRepository =
        ScanSettingsRepositoryImpl(runner) {
            appContext.assets.open(SCAN_CATALOG).use { it.readBytes().toString(Charsets.UTF_8) }
        }
    private val syncImpl =
        SyncRepositoryImpl(
            runner = runner,
            configured = syncConfiguration != null,
            client = { syncConfiguration?.let { configuration -> syncClient(configuration) } },
            scheduler = WorkManagerSyncScheduling { WorkManager.getInstance(appContext) },
            noticeTexts = ThirdPartyNotices::load,
            backupFiles = AutomaticBackupFiles(syncBackupDir(appContext), streams),
            serverAddress = syncConfiguration?.serverUrl,
            rotationOwed = RotationOwedRecord(File(syncIdentityDir(appContext), ROTATION_OWED_FILE)),
        )
    val sync: SyncRepository = syncImpl
    val workerFactory: WorkerFactory = SyncWorkerFactory { sync }

    private val processExits =
        ProcessExitLog(
            source = AndroidProcessExits(appContext),
            checkpoint = File(appContext.noBackupFilesDir, DebugLogConstants.PROCESS_EXITS_CHECKPOINT),
            log = log,
            isEnabled = { log.isEnabled },
            zone = clock::getZone,
        )
    private val startScope = scope
    private val startDispatcher = dispatcher

    init {
        syncAfterLocalWrites(runner.localWrites, syncImpl::onLocalWrite, scope)
        scope.launch(dispatcher) { csvExportImpl.clearShares() }
    }

    fun recordProcessExits() {
        startScope.launch(startDispatcher) { processExits.recordSinceLastCheck() }
    }

    suspend fun onAppOpened() = syncImpl.onAppOpened()

    private fun syncClient(configuration: SyncConfiguration) = runner.onSession {
        val config =
            SyncConfig(
                serverKey = configuration.serverKey(),
                identityDir = syncIdentityDir(appContext).apply { mkdirs() }.path,
                backupDir = syncBackupDir(appContext).path,
                zoneId = zoneId(),
            )
        core.syncClient(config, KeystoreBridge(AndroidKeyStoreSealer()), HttpsSyncSender(configuration.serverUrl))
    }

    override fun close() = runner.close()
}

private fun databaseFile(context: Context, name: String): File =
    context.getDatabasePath(name).also { it.parentFile?.mkdirs() }

private const val SYNC_IDENTITY_DIR = "sync"
private const val SYNC_BACKUP_DIR = "automatic-backups"
private const val ROTATION_OWED_FILE = "rotation-owed"
private const val SCAN_CATALOG = "scan/model-catalog.json"

internal fun syncIdentityDir(context: Context): File = File(context.noBackupFilesDir, SYNC_IDENTITY_DIR)

internal fun syncBackupDir(context: Context): File = File(context.filesDir, SYNC_BACKUP_DIR)
