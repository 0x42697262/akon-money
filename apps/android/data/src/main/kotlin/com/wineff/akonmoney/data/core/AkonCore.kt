package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.ffi.BackupSummaryOut
import com.wineff.akonmoney.ffi.CurrencyOut
import com.wineff.akonmoney.ffi.HttpSender
import com.wineff.akonmoney.ffi.KeystoreSealer
import com.wineff.akonmoney.ffi.OcrPageInput
import com.wineff.akonmoney.ffi.ReceiptNoteOut
import com.wineff.akonmoney.ffi.ReceiptParseOut
import com.wineff.akonmoney.ffi.ReviewAmountInput
import com.wineff.akonmoney.ffi.ReviewTotalsOut
import com.wineff.akonmoney.ffi.SpendingTierOut
import com.wineff.akonmoney.ffi.Store
import com.wineff.akonmoney.ffi.StoreInterface
import com.wineff.akonmoney.ffi.SyncClient
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncConfig
import com.wineff.akonmoney.ffi.WhatIfBaselineRecord
import com.wineff.akonmoney.ffi.WhatIfEditInput
import com.wineff.akonmoney.ffi.WhatIfGoalOut
import com.wineff.akonmoney.ffi.WhatIfImpactOut
import com.wineff.akonmoney.ffi.WhatIfProposalOut
import com.wineff.akonmoney.ffi.WhatIfRuleRecord
import com.wineff.akonmoney.ffi.WhatIfRulesOut
import com.wineff.akonmoney.ffi.convertAmount as ffiConvertAmount
import com.wineff.akonmoney.ffi.currencies as ffiCurrencies
import com.wineff.akonmoney.ffi.dollarCurrencies as ffiDollarCurrencies
import com.wineff.akonmoney.ffi.evaluateAmount as ffiEvaluateAmount
import com.wineff.akonmoney.ffi.evaluateLimit as ffiEvaluateLimit
import com.wineff.akonmoney.ffi.inspectBackup as ffiInspectBackup
import com.wineff.akonmoney.ffi.isKnownZone as ffiIsKnownZone
import com.wineff.akonmoney.ffi.legacyMajorToMinor as ffiLegacyMajorToMinor
import com.wineff.akonmoney.ffi.minorToLegacyMajor as ffiMinorToLegacyMajor
import com.wineff.akonmoney.ffi.parseReceipt as ffiParseReceipt
import com.wineff.akonmoney.ffi.payeeUsualWindow as ffiPayeeUsualWindow
import com.wineff.akonmoney.ffi.receiptMainAmountPlausible as ffiReceiptMainAmountPlausible
import com.wineff.akonmoney.ffi.receiptNote as ffiReceiptNote
import com.wineff.akonmoney.ffi.receiptReviewTotals as ffiReceiptReviewTotals
import com.wineff.akonmoney.ffi.receiptSharedNoteMaxChars as ffiReceiptSharedNoteMaxChars
import com.wineff.akonmoney.ffi.spendingTiers as ffiSpendingTiers
import com.wineff.akonmoney.ffi.whatIfApply as ffiWhatIfApply
import com.wineff.akonmoney.ffi.whatIfGoal as ffiWhatIfGoal
import com.wineff.akonmoney.ffi.whatIfRule as ffiWhatIfRule
import com.wineff.akonmoney.ffi.whatIfRules as ffiWhatIfRules
import com.wineff.akonmoney.ffi.whatIfSolve as ffiWhatIfSolve

internal interface AkonCore : AutoCloseable {
    val store: StoreInterface

    fun currencies(): List<CurrencyOut>

    fun evaluateAmount(expression: String, currencyCode: String): Long

    fun evaluateLimit(expression: String, currencyCode: String): Long

    fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long

    fun validateBackup(path: String): BackupSummaryOut

    fun spendingTiers(exponent: Int): List<SpendingTierOut>

    fun isKnownZone(zoneId: String): Boolean

    fun legacyMajorToMinor(major: Double, exponent: Int): Long

    fun minorToLegacyMajor(minor: Long, exponent: Int): Double

    fun whatIfApply(
        baseline: WhatIfBaselineRecord,
        rules: List<WhatIfRuleRecord>,
        growthBp: Int,
        years: Int,
    ): WhatIfImpactOut

    fun whatIfSolve(baseline: WhatIfBaselineRecord, targetMinor: Long, leaveBills: Boolean): WhatIfProposalOut

    fun whatIfGoal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): WhatIfGoalOut?

    fun whatIfRule(tag: String, edit: WhatIfEditInput, exponent: Int): WhatIfRuleRecord

    fun whatIfRules(exponent: Int): WhatIfRulesOut

    fun syncClient(config: SyncConfig, sealer: KeystoreSealer, sender: HttpSender): SyncClientInterface? = null

    fun parseReceipt(page: OcrPageInput, zoneId: String, currencyCode: String, dollarCode: String): ReceiptParseOut =
        ffiParseReceipt(page, zoneId, currencyCode, dollarCode)

    fun dollarCurrencies(): List<String> = ffiDollarCurrencies()

    fun receiptMainAmountPlausible(
        amountMinor: Long,
        currencyCode: String,
        mainMinor: Long,
        mainCode: String,
        rate: String,
    ): Boolean = ffiReceiptMainAmountPlausible(amountMinor, currencyCode, mainMinor, mainCode, rate)

    fun receiptNote(sharedNote: String, rowNote: String): ReceiptNoteOut = ffiReceiptNote(sharedNote, rowNote)

    fun receiptSharedNoteMaxChars(): Int = ffiReceiptSharedNoteMaxChars().toInt()

    fun payeeUsualWindow(): Int = ffiPayeeUsualWindow().toInt()

    fun receiptReviewTotals(
        rows: List<ReviewAmountInput>,
        currencyCode: String,
        mainCode: String,
        printedTotalMinor: Long?,
    ): ReviewTotalsOut = ffiReceiptReviewTotals(rows, currencyCode, mainCode, printedTotalMinor)
}

internal class FfiCore(path: String) : AkonCore {
    private val opened: Store = Store.open(path)

    override val store: StoreInterface get() = opened

    override fun currencies(): List<CurrencyOut> = ffiCurrencies()

    override fun evaluateAmount(expression: String, currencyCode: String): Long =
        ffiEvaluateAmount(expression, currencyCode)

    override fun evaluateLimit(expression: String, currencyCode: String): Long =
        ffiEvaluateLimit(expression, currencyCode)

    override fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long =
        ffiConvertAmount(amountMinor, fromCode, rate, toCode)

    override fun validateBackup(path: String): BackupSummaryOut = ffiInspectBackup(path)

    override fun spendingTiers(exponent: Int): List<SpendingTierOut> = ffiSpendingTiers(exponent.toUInt())

    override fun isKnownZone(zoneId: String): Boolean = ffiIsKnownZone(zoneId)

    override fun legacyMajorToMinor(major: Double, exponent: Int): Long =
        ffiLegacyMajorToMinor(major, exponent.toUInt())

    override fun minorToLegacyMajor(minor: Long, exponent: Int): Double =
        ffiMinorToLegacyMajor(minor, exponent.toUInt())

    override fun whatIfApply(
        baseline: WhatIfBaselineRecord,
        rules: List<WhatIfRuleRecord>,
        growthBp: Int,
        years: Int,
    ): WhatIfImpactOut = ffiWhatIfApply(baseline, rules, growthBp.toUInt(), years.toUInt())

    override fun whatIfSolve(
        baseline: WhatIfBaselineRecord,
        targetMinor: Long,
        leaveBills: Boolean,
    ): WhatIfProposalOut = ffiWhatIfSolve(baseline, targetMinor, leaveBills)

    override fun whatIfGoal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): WhatIfGoalOut? =
        ffiWhatIfGoal(goalMinor, setAsideMinor, savingsAnnualMinor)

    override fun whatIfRule(tag: String, edit: WhatIfEditInput, exponent: Int): WhatIfRuleRecord =
        ffiWhatIfRule(tag, edit, exponent.toUInt())

    override fun whatIfRules(exponent: Int): WhatIfRulesOut = ffiWhatIfRules(exponent.toUInt())

    override fun syncClient(config: SyncConfig, sealer: KeystoreSealer, sender: HttpSender): SyncClientInterface =
        SyncClient(opened, config, sealer, sender)

    override fun close() = opened.close()
}
