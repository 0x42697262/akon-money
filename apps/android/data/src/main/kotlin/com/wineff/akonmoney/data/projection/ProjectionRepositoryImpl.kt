package com.wineff.akonmoney.data.projection

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.core.storeDate
import com.wineff.akonmoney.data.core.storeMonth
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.report.CategoryProjection
import com.wineff.akonmoney.domain.report.MonthTotal
import com.wineff.akonmoney.domain.report.PacePoint
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ProjectionPoint
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.RemainingMonth
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.domain.report.YearEndCategory
import com.wineff.akonmoney.domain.report.YearEndReport
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.ffi.CategoryProjectionOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.ProjectionMethodInput
import com.wineff.akonmoney.ffi.ProjectionPointOut
import com.wineff.akonmoney.ffi.ProjectionReportOut
import com.wineff.akonmoney.ffi.TrafficLightOut
import com.wineff.akonmoney.ffi.YearEndReportOut
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private const val WEIGHTED = "weighted"
private const val TRAILING = "trailing"
private const val LINEAR = "linear"

object ProjectionMethodCodec {
    fun encode(method: ProjectionMethod): String = when (method) {
        ProjectionMethod.Weighted -> WEIGHTED
        ProjectionMethod.Trailing -> TRAILING
        ProjectionMethod.Linear -> LINEAR
    }

    fun decode(raw: String?): ProjectionMethod = methodOrNull(raw) ?: ProjectionMethod.Weighted

    internal fun methodOrNull(raw: String?): ProjectionMethod? = ProjectionMethod.entries.firstOrNull {
        encode(it) == raw
    }
}

data class LegacyProjection(
    val targetMonth: String,
    val method: ProjectionMethod,
    val central: Double,
    val low: Double,
    val high: Double,
    val savedAt: String,
)

object StoredProjectionsCodec {
    private const val TARGET_MONTH = "targetMonth"
    private const val METHOD = "method"
    private const val CENTRAL = "central"
    private const val LOW = "low"
    private const val HIGH = "high"
    private const val SAVED_AT = "savedAt"
    private const val NUMBER_FIELDS = 3
    private const val TEXT_FIELDS = 2

    fun encode(entries: List<LegacyProjection>): String = entries.joinToString(",", "[", "]") { entry ->
        listOf(
            TARGET_MONTH to text(entry.targetMonth),
            METHOD to text(ProjectionMethodCodec.encode(entry.method)),
            CENTRAL to JsNumber.format(entry.central),
            LOW to JsNumber.format(entry.low),
            HIGH to JsNumber.format(entry.high),
            SAVED_AT to text(entry.savedAt),
        ).joinToString(",", "{", "}") { (key, value) -> text(key) + ":" + value }
    }

    fun decode(raw: String?): List<LegacyProjection> {
        val array = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonArray
        return array?.mapNotNull { (it as? JsonObject)?.let(::entryOf) }.orEmpty()
    }

    fun decodeStrict(raw: String?): List<LegacyProjection>? {
        if (raw == null) return emptyList()
        val array = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonArray
        val entries = array?.map { (it as? JsonObject)?.let(::entryOf) }
        return entries?.filterNotNull()?.takeIf { it.size == entries.size }
    }

    fun record(saved: List<LegacyProjection>, entry: LegacyProjection): List<LegacyProjection> =
        saved.filterNot { it.targetMonth == entry.targetMonth && it.method == entry.method } + entry

    private fun text(value: String): String = JsonPrimitive(value).toString()

    private fun entryOf(entry: JsonObject): LegacyProjection? {
        val numbers = listOf(CENTRAL, LOW, HIGH).mapNotNull { entry.number(it) }
        val texts = listOf(TARGET_MONTH, SAVED_AT).mapNotNull { entry.string(it) }
        return ProjectionMethodCodec
            .methodOrNull(entry.string(METHOD))
            ?.takeIf { numbers.size == NUMBER_FIELDS && texts.size == TEXT_FIELDS }
            ?.let { method ->
                val (central, low, high) = numbers
                val (month, savedAt) = texts
                LegacyProjection(month, method, central, low, high, savedAt)
            }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.number(key: String): Double? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
}

internal object JsNumber {
    private const val NULL = "null"
    private const val ZERO = "0"
    private const val MAX_DIGITS = 17
    private const val PLAIN_MIN = 1e-6
    private const val PLAIN_LIMIT = 1e21
    private const val EXPONENT = "e"
    private const val PLUS = "+"

    fun format(value: Double): String {
        val magnitude = Math.abs(value)
        return when {
            value.isNaN() || value.isInfinite() -> NULL
            value == 0.0 -> ZERO
            magnitude >= PLAIN_MIN && magnitude < PLAIN_LIMIT -> shortest(value).toPlainString()
            else -> scientific(shortest(value))
        }
    }

    private fun shortest(value: Double): BigDecimal {
        val exact = BigDecimal(value)
        val digits =
            (1..MAX_DIGITS).firstOrNull { exact.round(MathContext(it, RoundingMode.HALF_EVEN)).toDouble() == value }
                ?: MAX_DIGITS
        return exact.round(MathContext(digits, RoundingMode.HALF_EVEN)).stripTrailingZeros()
    }

    private fun scientific(value: BigDecimal): String {
        val unscaled = value.unscaledValue().abs().toString()
        val exponent = unscaled.length - 1 - value.scale()
        val mantissa = if (unscaled.length == 1) unscaled else unscaled.first() + "." + unscaled.drop(1)
        val sign = if (value.signum() < 0) "-" else ""
        val exponentSign = if (exponent >= 0) PLUS else ""
        return sign + mantissa + EXPONENT + exponentSign + exponent
    }
}

internal class ProjectionRepositoryImpl(private val runner: CoreRunner) : ProjectionRepository {
    override fun projection(): Flow<ProjectionData> = runner.observe { savedProjection().data }

    override suspend fun setMethod(method: ProjectionMethod) {
        runner.write { store.putAppState(PreferenceKeys.PROJECTION_METHOD, ProjectionMethodCodec.encode(method)) }
    }

    override suspend fun record(entry: StoredProjection) {
        runner.write {
            val key = PreferenceKeys.PROJECTION_STORE
            val saved =
                StoredProjectionsCodec.decodeStrict(appStateValues()[key])
                    ?: throw DomainError.StoredValueMalformed(DataMessages.STORED_VALUE_MALFORMED + key)
            val legacy = toLegacy(entry, mainExponent())
            store.putAppState(key, StoredProjectionsCodec.encode(StoredProjectionsCodec.record(saved, legacy)))
        }
    }
}

internal class SavedProjection(val out: ExtendedReportOut, val data: ProjectionData)

internal fun CoreSession.savedProjection(): SavedProjection {
    val values = appStateValues()
    val method = ProjectionMethodCodec.decode(values[PreferenceKeys.PROJECTION_METHOD])
    val options = ExtendedOptionsInput(null, emptyList(), method.toInput())
    val out = store.extendedMetrics("", "", options, zoneId())
    val exponent = mainExponent()
    val data =
        ProjectionData(
            method = method,
            recorded =
            StoredProjectionsCodec.decode(values[PreferenceKeys.PROJECTION_STORE]).map { toStored(it, exponent) },
            transactionCount = out.transactionCount,
            report = out.projection.toDomain(),
            yearEnd = out.yearEnd?.toDomain(),
        )
    return SavedProjection(out, data)
}

private fun CoreSession.mainExponent(): Int = store.mainCurrency().exponent.toInt()

private fun CoreSession.toStored(entry: LegacyProjection, exponent: Int): StoredProjection = StoredProjection(
    targetMonth = entry.targetMonth,
    method = entry.method,
    centralMinor = core.legacyMajorToMinor(entry.central, exponent),
    lowMinor = core.legacyMajorToMinor(entry.low, exponent),
    highMinor = core.legacyMajorToMinor(entry.high, exponent),
    savedAt = entry.savedAt,
)

private fun CoreSession.toLegacy(entry: StoredProjection, exponent: Int): LegacyProjection = LegacyProjection(
    targetMonth = entry.targetMonth,
    method = entry.method,
    central = core.minorToLegacyMajor(entry.centralMinor, exponent),
    low = core.minorToLegacyMajor(entry.lowMinor, exponent),
    high = core.minorToLegacyMajor(entry.highMinor, exponent),
    savedAt = entry.savedAt,
)

private fun ProjectionMethod.toInput(): ProjectionMethodInput = when (this) {
    ProjectionMethod.Weighted -> ProjectionMethodInput.WEIGHTED
    ProjectionMethod.Trailing -> ProjectionMethodInput.TRAILING
    ProjectionMethod.Linear -> ProjectionMethodInput.LINEAR
}

private fun ProjectionMethodInput.toDomain(): ProjectionMethod = when (this) {
    ProjectionMethodInput.WEIGHTED -> ProjectionMethod.Weighted
    ProjectionMethodInput.TRAILING -> ProjectionMethod.Trailing
    ProjectionMethodInput.LINEAR -> ProjectionMethod.Linear
}

private fun ProjectionPointOut.toDomain(): ProjectionPoint =
    ProjectionPoint(storeMonth(month), centralMinor, lowMinor, highMinor)

private fun CategoryProjectionOut.toDomain(): CategoryProjection =
    CategoryProjection(category, color, recentMinor, projectedMinor, recentMaxMinor, exceedsRecentMax)

private fun ProjectionReportOut.toDomain(): ProjectionReport = ProjectionReport(
    method = method.toDomain(),
    actual = actual.map { row -> MonthTotal(storeMonth(row.month), row.totalMinor) },
    forecast = forecast.map { it.toDomain() },
    nextMonth = nextMonth?.toDomain(),
    threeMonthAverageMinor = threeMonthAverageMinor,
    directionPct = directionPct,
    byCategory = byCategory.map { it.toDomain() },
)

private fun TrafficLightOut.toDomain(): TrafficLight = when (this) {
    TrafficLightOut.GREEN -> TrafficLight.Green
    TrafficLightOut.AMBER -> TrafficLight.Amber
    TrafficLightOut.RED -> TrafficLight.Red
}

private fun YearEndReportOut.toDomain(): YearEndReport = YearEndReport(
    year = year,
    asOfDate = storeDate(asOfDate),
    asOfDay = asOfDay.toInt(),
    daysInYear = daysInYear.toInt(),
    ytdMinor = ytdMinor,
    projectedAnnualMinor = projectedAnnualMinor,
    spentPctOfProjection = spentPctOfProjection,
    priorYearAnnualMinor = priorYearAnnualMinor,
    traffic = traffic.toDomain(),
    pace = pace.map { PacePoint(it.day.toInt(), it.currentMinor, it.priorMinor, it.projectionMinor) },
    categories =
    categories.map {
        YearEndCategory(
            it.category,
            it.color,
            it.projectedAnnualMinor,
            it.priorAnnualMinor,
            it.growthPct,
            it.beatPrior,
        )
    },
    remainingMonths = remainingMonths.map { RemainingMonth(storeMonth(it.month), it.actualMinor, it.projectedMinor) },
)
