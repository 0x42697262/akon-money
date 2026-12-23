package com.wineff.akonmoney.data.compare

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.TagComparisonRow
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.ffi.TagComparisonOut
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.YearMonth
import java.time.format.DateTimeParseException

object CompareTagsCodec {
    fun encode(tagIds: List<Long>): String = JsonArray(tagIds.map(::JsonPrimitive)).toString()

    fun decode(raw: String?): List<Long> {
        val array = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonArray
        val ids = array?.map { (it as? JsonPrimitive)?.takeUnless { primitive -> primitive.isString }?.longOrNull }
        return if (ids == null || ids.any { it == null }) emptyList() else ids.filterNotNull().distinct()
    }
}

internal class CompareRepositoryImpl(private val runner: CoreRunner) : CompareRepository {
    override fun selection(): Flow<CompareSelection> = runner.observe {
        val values = appStateValues()
        CompareSelection(
            tagIds = CompareTagsCodec.decode(values[PreferenceKeys.COMPARE_TAGS]),
            period =
            PreferenceCodec.decodeInsightsPeriod(
                values[PreferenceKeys.COMPARE_PERIOD],
                CompareSelection.DEFAULT_PERIOD,
            ),
        )
    }

    override fun compare(tagIds: List<Long>, range: DateRange): Flow<TagComparison> = if (tagIds.isEmpty()) {
        flowOf(TagComparison.EMPTY)
    } else {
        runner.observe {
            val from = range.from?.toString().orEmpty()
            val to = range.to?.toString().orEmpty()
            store.compareTags(tagIds, from, to, zoneMinutes()).toDomain()
        }
    }

    override suspend fun setTagIds(tagIds: List<Long>) {
        runner.write { store.putAppState(PreferenceKeys.COMPARE_TAGS, CompareTagsCodec.encode(tagIds)) }
    }

    override suspend fun setPeriod(period: InsightsPeriod) {
        runner.write { store.putAppState(PreferenceKeys.COMPARE_PERIOD, PreferenceCodec.encodeInsightsPeriod(period)) }
    }
}

private fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}

private fun TagComparisonOut.toDomain(): TagComparison {
    val parsed = months.map(::monthOrNull)
    val kept = parsed.indices.filter { parsed[it] != null }
    return TagComparison(
        months = kept.map { checkNotNull(parsed[it]) },
        rows =
        rows.map { row ->
            TagComparisonRow(
                tagId = row.id,
                name = row.name,
                color = row.color,
                total = row.total,
                count = row.count,
                average = row.avg,
                share = row.share,
                values = kept.mapNotNull { row.values.getOrNull(it) },
            )
        },
        grandTotal = grandTotal,
    )
}
