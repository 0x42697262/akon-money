package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.ffi.BackupSummaryOut
import com.wineff.akonmoney.ffi.CurrencyOut
import com.wineff.akonmoney.ffi.SpendingTierOut
import com.wineff.akonmoney.ffi.Store
import com.wineff.akonmoney.ffi.StoreInterface
import com.wineff.akonmoney.ffi.convertAmount as ffiConvertAmount
import com.wineff.akonmoney.ffi.currencies as ffiCurrencies
import com.wineff.akonmoney.ffi.evaluateAmount as ffiEvaluateAmount
import com.wineff.akonmoney.ffi.inspectBackup as ffiInspectBackup
import com.wineff.akonmoney.ffi.isKnownZone as ffiIsKnownZone
import com.wineff.akonmoney.ffi.legacyMajorToMinor as ffiLegacyMajorToMinor
import com.wineff.akonmoney.ffi.minorToLegacyMajor as ffiMinorToLegacyMajor
import com.wineff.akonmoney.ffi.spendingTiers as ffiSpendingTiers

internal interface AkonCore : AutoCloseable {
    val store: StoreInterface

    fun currencies(): List<CurrencyOut>

    fun evaluateAmount(expression: String, currencyCode: String): Long

    fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long

    fun validateBackup(path: String): BackupSummaryOut

    fun spendingTiers(exponent: Int): List<SpendingTierOut>

    fun isKnownZone(zoneId: String): Boolean

    fun legacyMajorToMinor(major: Double, exponent: Int): Long

    fun minorToLegacyMajor(minor: Long, exponent: Int): Double
}

internal class FfiCore(path: String) : AkonCore {
    private val opened: Store = Store.open(path)

    override val store: StoreInterface get() = opened

    override fun currencies(): List<CurrencyOut> = ffiCurrencies()

    override fun evaluateAmount(expression: String, currencyCode: String): Long =
        ffiEvaluateAmount(expression, currencyCode)

    override fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long =
        ffiConvertAmount(amountMinor, fromCode, rate, toCode)

    override fun validateBackup(path: String): BackupSummaryOut = ffiInspectBackup(path)

    override fun spendingTiers(exponent: Int): List<SpendingTierOut> = ffiSpendingTiers(exponent.toUInt())

    override fun isKnownZone(zoneId: String): Boolean = ffiIsKnownZone(zoneId)

    override fun legacyMajorToMinor(major: Double, exponent: Int): Long =
        ffiLegacyMajorToMinor(major, exponent.toUInt())

    override fun minorToLegacyMajor(minor: Long, exponent: Int): Double =
        ffiMinorToLegacyMajor(minor, exponent.toUInt())

    override fun close() = opened.close()
}
