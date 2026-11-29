package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.NormalMonth
import com.wineff.akonmoney.ffi.AppStateEntryOut
import com.wineff.akonmoney.ffi.CurrencyOut
import com.wineff.akonmoney.ffi.DaySummaryOut
import com.wineff.akonmoney.ffi.DbStatsOut
import com.wineff.akonmoney.ffi.ExpensePageOut
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.MonthCurveOut
import com.wineff.akonmoney.ffi.RateInputRecord
import com.wineff.akonmoney.ffi.RateSourceInput
import com.wineff.akonmoney.ffi.StoredRateOut
import com.wineff.akonmoney.ffi.TagOut
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId

internal fun CurrencyOut.toDomain(): Currency = Currency(code, symbol, exponent.toInt(), onlineRates)

internal fun TagOut.toDomain(): Tag = Tag(id, name, color, category, isTransfer)

internal fun AppStateEntryOut.toDomain(): AppStateEntry = AppStateEntry(key, version, value, updatedAt)

internal fun DaySummaryOut.toDomain(): DaySummary? = parseDateOrNull(date)?.let {
    DaySummary(it, spentMinor, count.toInt(), transferCount.toInt(), transferMinor, recurringMinor)
}

internal fun DbStatsOut.toDomain(schemaVersion: Long): DbStats =
    DbStats(sizeBytes, expenseCount, tagCount, schemaVersion)

internal fun parseDateOrNull(text: String): LocalDate? =
    text.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

internal fun localDateOf(spentAt: String, zone: ZoneId): LocalDate {
    val text = spentAt.trim()
    return runCatching { OffsetDateTime.parse(text).atZoneSameInstant(zone).toLocalDate() }.getOrNull()
        ?: parseDateOrNull(text.take(DataConstants.ISO_DATE_LENGTH))
        ?: LocalDate.MIN
}

internal fun ExpenseRecordOut.toDomain(currencies: CurrencyTable, zone: ZoneId): Expense = Expense(
    id = id,
    amountMinor = amountMinor,
    currency = currencies.of(currencyCode, currencyExponent.toInt()),
    mainAmountMinor = mainAmountMinor,
    mainCurrency = currencies.of(mainCurrencyCode),
    exchangeRate = exchangeRate,
    rateSource = RateOriginCodes.parse(rateSource),
    rateDate = parseDateOrNull(rateDate),
    notes = notes,
    spentAt = spentAt,
    spentOn = localDateOf(spentAt, zone),
    createdAt = createdAt,
    updatedAt = updatedAt,
    tags = tags.map { it.toDomain() },
    amountDisplay = amountDisplay,
    mainAmountDisplay = mainAmountDisplay,
)

internal fun ExpensePageOut.toDomain(currencies: CurrencyTable, zone: ZoneId): Page<Expense> =
    Page(items.map { it.toDomain(currencies, zone) }, total, page.toInt(), pageSize.toInt())

internal fun StoredRateOut.toDomain(): ExchangeRate? =
    parseDateOrNull(rateDate)?.let { ExchangeRate(rate, RateOriginCodes.parse(source), it) }

internal fun RateOrigin.toInput(): RateSourceInput = when (this) {
    RateOrigin.Same -> RateSourceInput.SAME
    RateOrigin.Ecb -> RateSourceInput.ECB
    RateOrigin.EcbProvisional -> RateSourceInput.ECB_PROVISIONAL
    RateOrigin.Manual -> RateSourceInput.MANUAL
}

internal fun ExchangeRate.toInput(): RateInputRecord = RateInputRecord(rate, source.toInput(), date.toString())

internal fun MonthCurveOut.toDomain(): MonthCurve? = runCatching { YearMonth.parse(month) }.getOrNull()?.let {
    MonthCurve(
        month = it,
        daysInMonth = daysInMonth.toInt(),
        elapsedDays = elapsedDays.toInt(),
        isCurrent = isCurrent,
        daily = daily,
        cumulative = cumulative,
        totalMinor = totalMinor,
        normal = normal?.let { band -> NormalMonth(band.months.toInt(), band.median, band.low, band.high) },
        lastMonth = lastMonth,
        projection = projection,
        projectedTotalMinor = projectedTotalMinor,
        changeVsNormal = changeVsNormal,
        perDayMinor = perDayMinor,
        medianDayMinor = medianDayMinor,
        biggestDayMinor = biggestDayMinor,
        biggestDay = biggestDay?.toInt(),
    )
}
