package com.wineff.akonmoney.domain.report

import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.DaySummary
import java.time.LocalDate
import java.time.YearMonth

data class UnusualDayRule(val factor: Double, val maxPerMonth: Int) {
    val isOff: Boolean get() = maxPerMonth <= 0

    companion object {
        val DEFAULT =
            UnusualDayRule(DomainConstants.DEFAULT_UNUSUAL_DAY_FACTOR, DomainConstants.DEFAULT_UNUSUAL_DAYS_PER_MONTH)
        val OFF = UnusualDayRule(DomainConstants.DEFAULT_UNUSUAL_DAY_FACTOR, 0)
    }
}

object UnusualDays {
    fun typical(amounts: Collection<Long>): Double {
        val sorted = amounts.filter { it > 0 }.sorted()
        if (sorted.isEmpty()) return 0.0
        val middle = sorted.size / DomainConstants.MEDIAN_HALF
        return if (sorted.size % DomainConstants.MEDIAN_HALF == 0) {
            (sorted[middle - 1] + sorted[middle]) / DomainConstants.MEDIAN_HALF.toDouble()
        } else {
            sorted[middle].toDouble()
        }
    }

    fun mark(everyday: Map<LocalDate, Long>, rule: UnusualDayRule): Set<LocalDate> {
        if (rule.isOff) return emptySet()
        return everyday.entries
            .groupBy { YearMonth.from(it.key) }
            .values
            .flatMap { month ->
                val threshold = typical(month.map { it.value }) * rule.factor
                month
                    .filter { threshold > 0 && it.value >= threshold }
                    .sortedWith(compareByDescending<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key })
                    .take(rule.maxPerMonth)
                    .map { it.key }
            }.toSet()
    }

    fun markSummaries(days: List<DaySummary>, rule: UnusualDayRule): Set<LocalDate> =
        mark(days.associate { it.date to it.everydayMinor }, rule)
}
