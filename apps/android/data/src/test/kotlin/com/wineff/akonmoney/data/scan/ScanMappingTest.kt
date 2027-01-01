package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCurrencySource
import com.wineff.akonmoney.domain.model.ScanDuplicateMatch
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.ffi.DuplicateMatchOut
import com.wineff.akonmoney.ffi.ReceiptConfirmationOut
import com.wineff.akonmoney.ffi.ReceiptCurrencySourceOut
import com.wineff.akonmoney.ffi.ReceiptLineReasonOut
import com.wineff.akonmoney.ffi.ReceiptProblemOut
import com.wineff.akonmoney.ffi.ReceiptRowFlagOut
import com.wineff.akonmoney.ffi.ReceiptRowKindOut
import com.wineff.akonmoney.ffi.ReceiptVatOut
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScanMappingTest {
    @Test
    fun `every receipt code from the core has its own domain variant`() {
        assertEquals(ScanRowFlag.entries, ReceiptRowFlagOut.entries.map { sameNamed<ScanRowFlag>(it) })
        assertEquals(ScanLineReason.entries, ReceiptLineReasonOut.entries.map { sameNamed<ScanLineReason>(it) })
        assertEquals(ScanProblem.entries, ReceiptProblemOut.entries.map { sameNamed<ScanProblem>(it) })
        assertEquals(ScanRowKind.entries, ReceiptRowKindOut.entries.map { sameNamed<ScanRowKind>(it) })
        assertEquals(ScanVat.entries, ReceiptVatOut.entries.map { sameNamed<ScanVat>(it) })
        assertEquals(ScanDuplicateMatch.entries, DuplicateMatchOut.entries.map { sameNamed<ScanDuplicateMatch>(it) })
        assertEquals(
            ScanConfirmation.entries,
            ReceiptConfirmationOut.entries.map { sameNamed<ScanConfirmation>(it) },
        )
        assertEquals(
            ScanCurrencySource.entries,
            ReceiptCurrencySourceOut.entries.map { sameNamed<ScanCurrencySource>(it) },
        )
    }

    @Test
    fun `scan settings default to suggesting tags with the automatic reader and read their stored strings`() {
        assertEquals(ScanSettings(true, ScanReader.Automatic), ScanSettingsCodec.decode(emptyMap()))
        val stored =
            mapOf(PreferenceKeys.SCAN_SUGGEST_TAGS to "false", PreferenceKeys.SCAN_READER to "tiny")
        assertEquals(ScanSettings(false, ScanReader.Tiny), ScanSettingsCodec.decode(stored))
        assertEquals("small", ScanSettingsCodec.encodeReader(ScanReader.Small))
        assertEquals(ScanReader.Automatic, ScanSettingsCodec.decode(mapOf(PreferenceKeys.SCAN_READER to "huge")).reader)
        assertEquals(
            setOf(PreferenceKeys.SCAN_READER, PreferenceKeys.SCAN_SUGGEST_TAGS),
            PreferenceCodec.malformedKeys(
                mapOf(PreferenceKeys.SCAN_READER to "huge", PreferenceKeys.SCAN_SUGGEST_TAGS to "yes"),
            ),
        )
    }

    @Test
    fun `the bundled model catalog is data with no entries, and an entry without a digest is unverified`() {
        val bundled = java.io.File("src/main/assets/scan/model-catalog.json").readText()
        assertTrue(ModelCatalog.parse(bundled).isEmpty())
        val one =
            """{"version":1,"models":[{"id":"m","display_name":"M","family":"qwen3","context_size":8192,""" +
                """"quantization":"Q4_K_M","size_bytes":10,"sources":[{"label":"HF","url":"https://x"}]}]}"""
        val parsed = ModelCatalog.parse(one).single()
        assertEquals("M", parsed.displayName)
        assertEquals(false, parsed.verified)
    }
}
