package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.FakeCore
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.clockAt
import com.wineff.akonmoney.data.core.AkonCore
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ffi.BackupSummaryOut
import com.wineff.akonmoney.ffi.RestoreOutcomeOut
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

private class RepairingStore(private val repaired: Long) : FakeStore() {
    override fun restoreDb(candidatePath: String): RestoreOutcomeOut = RestoreOutcomeOut(repaired)
}

private object NoDocuments : DocumentStreams {
    override fun openInput(uri: String): InputStream = throw UnsupportedOperationException(uri)

    override fun openOutput(uri: String): OutputStream = throw UnsupportedOperationException(uri)
}

class RestoreRepairLogTest {
    private suspend fun restoreWith(repaired: Long, log: RecordingLog, runner: (AkonCore) -> CoreRunner) {
        val store = RepairingStore(repaired)
        val core =
            object : AkonCore by FakeCore(store) {
                override fun validateBackup(path: String): BackupSummaryOut = BackupSummaryOut(1, 1, 7)
            }
        val tempDir = Files.createTempDirectory("restore-log").toFile()
        val source = Files.createTempFile("candidate", ".db").toFile()
        BackupRepositoryImpl(runner(core), NoDocuments, tempDir).restore(FileLocation.Path(source.path))
        source.delete()
        tempDir.deleteRecursively()
    }

    @Test
    fun `a restore that repaired dates logs one event with the count and no values`() = runTest {
        val log = RecordingLog()
        val dispatcher = StandardTestDispatcher(testScheduler)

        restoreWith(3, log) { core -> CoreRunner({ core }, dispatcher, clockAt("2026-11-15T04:00:00Z"), {}, log) }

        val events = log.named("restore_dates_repaired")
        assertEquals(1, events.size)
        assertEquals(LogLevel.Info, events.single().level)
        assertEquals(mapOf<String, Any?>("count" to 3L), events.single().fields)
    }

    @Test
    fun `a restore with nothing to repair logs nothing about dates`() = runTest {
        val log = RecordingLog()
        val dispatcher = StandardTestDispatcher(testScheduler)

        restoreWith(0, log) { core -> CoreRunner({ core }, dispatcher, clockAt("2026-11-15T04:00:00Z"), {}, log) }

        assertEquals(emptyList(), log.named("restore_dates_repaired"))
    }
}
