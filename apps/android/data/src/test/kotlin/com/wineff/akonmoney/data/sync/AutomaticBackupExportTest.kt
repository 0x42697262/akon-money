package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.backup.DocumentStreams
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.ffi.AutomaticBackupKind
import com.wineff.akonmoney.ffi.AutomaticBackupOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

private const val JOIN_BACKUP = "akon-money-before-sign-in-2026-11-15.db"
private const val SERVER = "https://sync.example.org"

private class ListingClient(private val names: List<String>) : SyncClientInterface by UnusedClient {
    override fun automaticBackups(): List<AutomaticBackupOut> =
        names.map { AutomaticBackupOut("/private/automatic-backups/$it", it, AutomaticBackupKind.BEFORE_SIGN_IN, 0uL) }
}

class AutomaticBackupExportTest {
    private val root: File = Files.createTempDirectory("akon-backup-export").toFile()
    private val backups = File(root, "automatic-backups").apply { mkdirs() }
    private val dispatcher = StandardTestDispatcher()
    private val runner = fakeRunner(FakeStore(), dispatcher)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun repository(client: SyncClientInterface) = SyncRepositoryImpl(
        runner,
        true,
        { client },
        UnusedScheduler,
        ::emptyList,
        AutomaticBackupFiles(backups, PathOnlyStreams),
        SERVER,
    )

    @Test
    fun `listing automatic backups does not invalidate the status that triggered the read`() = runTest(dispatcher) {
        val change = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runner.changes.first() }
        repository(ListingClient(listOf(JOIN_BACKUP))).automaticBackups()
        runCurrent()
        assertFalse(change.isCompleted)
    }

    @Test
    fun `an automatic backup the client lists is copied byte for byte to the chosen file`() = runTest(dispatcher) {
        val bytes = ByteArray(4_096) { index -> index.toByte() }
        File(backups, JOIN_BACKUP).writeBytes(bytes)
        val target = File(root, "export.db")

        val written = repository(ListingClient(listOf(JOIN_BACKUP))).exportAutomaticBackup(
            JOIN_BACKUP,
            FileLocation.Path(target.path),
        )

        assertEquals(bytes.size.toLong(), written)
        assertContentEquals(bytes, target.readBytes())
    }

    @Test
    fun `a name the client does not list is refused and nothing is read or written`() = runTest(dispatcher) {
        File(root, "akon.db").writeBytes(byteArrayOf(1, 2, 3))
        val target = File(root, "export.db")

        val refused =
            assertFailsWith<DomainError> {
                repository(ListingClient(listOf(JOIN_BACKUP))).exportAutomaticBackup(
                    "../akon.db",
                    FileLocation.Path(target.path),
                )
            }

        assertEquals(ErrorCode.NotFound, refused.code)
        assertFalse(target.exists())
    }

    @Test
    fun `the server address is the configured one`() {
        assertEquals(SERVER, repository(ListingClient(emptyList())).serverAddress)
    }
}

private object UnusedScheduler : SyncScheduling {
    override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) = Unit

    override fun schedulePeriodic(schedule: SyncSchedule) = Unit

    override fun cancelAll() = Unit
}

private object PathOnlyStreams : DocumentStreams {
    override fun openInput(uri: String) = throw UnsupportedOperationException(uri)

    override fun openOutput(uri: String) = throw UnsupportedOperationException(uri)
}
