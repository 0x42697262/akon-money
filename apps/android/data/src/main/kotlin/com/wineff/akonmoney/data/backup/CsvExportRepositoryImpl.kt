package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportFilter
import com.wineff.akonmoney.domain.model.CsvExportRequest
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.CsvExportRepository
import com.wineff.akonmoney.ffi.CsvExportFilterInput
import com.wineff.akonmoney.ffi.CsvSeparatorInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File

internal fun interface ShareUris {
    fun uriFor(file: File): String
}

internal class CsvExportRepositoryImpl(
    private val runner: CoreRunner,
    private val streams: DocumentStreams,
    private val shareDir: File,
    private val shareUris: ShareUris,
) : CsvExportRepository {
    override suspend fun defaultHeaders(): Map<CsvColumnKey, String> =
        runner.call { store.defaultCsvColumns().map { it.toDomain() }.associate { it.key to it.header } }

    override suspend fun summary(request: CsvExportRequest): CsvExportSummary = runner.call {
        val summary =
            store.csvExportSummary(
                request.columns.map { it.toInput() },
                request.filter.toInput(),
                request.separator.toInput(),
                zoneId(),
            )
        CsvExportSummary(
            preview = summary.preview,
            rowCount = summary.rowCount.toLong(),
            sizeBytes = summary.sizeBytes.toLong(),
            currencies = summary.currencies,
        )
    }

    override suspend fun export(request: CsvExportRequest, target: FileLocation): Int {
        val bytes = bytesOf(request)
        runner.io {
            when (target) {
                is FileLocation.Path -> File(target.path).writeBytes(bytes)
                is FileLocation.Document -> streams.openOutput(target.uri).use { it.write(bytes) }
            }
        }
        return bytes.size
    }

    override suspend fun share(request: CsvExportRequest, fileName: String): String {
        val bytes = bytesOf(request)
        return runner.io {
            shareDir.mkdirs()
            shareDir.listFiles()?.forEach { it.delete() }
            val file = File(shareDir, File(fileName).name)
            file.writeBytes(bytes)
            shareUris.uriFor(file)
        }
    }

    override fun presets(): Flow<List<CsvPreset>> =
        runner.observe { CsvPresetCodec.decode(appStateValues()[PreferenceKeys.CSV_PRESETS]) }.distinctUntilChanged()

    suspend fun clearShares() {
        runner.io { shareDir.listFiles()?.forEach { it.delete() } }
    }

    override suspend fun savePreset(preset: CsvPreset) {
        runner.write {
            val stored = appStateValues()[PreferenceKeys.CSV_PRESETS]
            store.putAppState(PreferenceKeys.CSV_PRESETS, CsvPresetCodec.withSaved(stored, preset))
        }
    }

    override suspend fun deletePreset(name: String) {
        runner.write {
            val stored = appStateValues()[PreferenceKeys.CSV_PRESETS]
            store.putAppState(PreferenceKeys.CSV_PRESETS, CsvPresetCodec.withoutName(stored, name))
        }
    }

    private suspend fun bytesOf(request: CsvExportRequest): ByteArray = runner.call {
        store.exportCsvFiltered(
            request.columns.map { it.toInput() },
            request.filter.toInput(),
            request.separator.toInput(),
            zoneId(),
        )
    }
}

private fun CsvExportFilter.toInput(): CsvExportFilterInput = CsvExportFilterInput(
    from = from?.toString(),
    to = to?.toString(),
    includeTagIds = includeTagIds,
    excludeTagIds = excludeTagIds,
    currencyCode = currencyCode,
)

private fun CsvSeparator.toInput(): CsvSeparatorInput = when (this) {
    CsvSeparator.Comma -> CsvSeparatorInput.COMMA
    CsvSeparator.Semicolon -> CsvSeparatorInput.SEMICOLON
    CsvSeparator.Tab -> CsvSeparatorInput.TAB
}
