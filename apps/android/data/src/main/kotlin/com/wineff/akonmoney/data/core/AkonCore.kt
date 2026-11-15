package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.ffi.CurrencyOut
import com.wineff.akonmoney.ffi.Store
import com.wineff.akonmoney.ffi.StoreInterface
import com.wineff.akonmoney.ffi.currencies as ffiCurrencies
import com.wineff.akonmoney.ffi.evaluateAmount as ffiEvaluateAmount
import com.wineff.akonmoney.ffi.validateBackup as ffiValidateBackup

internal interface AkonCore : AutoCloseable {
    val store: StoreInterface

    fun currencies(): List<CurrencyOut>

    fun evaluateAmount(expression: String, currencyCode: String): Long

    fun validateBackup(path: String)
}

internal class FfiCore(path: String) : AkonCore {
    private val opened: Store = Store.open(path)

    override val store: StoreInterface get() = opened

    override fun currencies(): List<CurrencyOut> = ffiCurrencies()

    override fun evaluateAmount(expression: String, currencyCode: String): Long =
        ffiEvaluateAmount(expression, currencyCode)

    override fun validateBackup(path: String) = ffiValidateBackup(path)

    override fun close() = opened.close()
}
