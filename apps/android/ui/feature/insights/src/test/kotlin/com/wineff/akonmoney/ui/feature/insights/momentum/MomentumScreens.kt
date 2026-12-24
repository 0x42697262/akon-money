package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState

val MOMENTUM_PESO = CurrencyFormat("₱", 2)
private const val SCRIM_ALPHA = 0.5f

fun momentumState(
    report: MomentumReport = SAMPLE_MOMENTUM,
    custom: Boolean = false,
    leftOut: List<String> = emptyList(),
    range: InsightsRange = InsightsRange.All,
): MomentumState {
    val lookup = MomentumTags(MOMENTUM_TAGS)
    val counted = report.countedCount > 0
    return MomentumState(
        load = LoadState.Content,
        period = InsightsPeriod(range),
        today = MOMENTUM_TODAY,
        empty = momentumEmpty(report),
        threshold = money(report.thresholdMinor, MOMENTUM_PESO),
        custom = custom,
        verdict = verdictUi(report, MOMENTUM_PESO, custom, leftOut),
        purchases = report.events.map { purchaseUi(it, report, lookup, MOMENTUM_PESO) },
        bins = if (counted) binsUi(report.bins) else emptyList(),
        categories = if (counted) report.byCategory.map { categoryUi(it, lookup) } else emptyList(),
        groups = tagGroups(MOMENTUM_TAGS.filterNot { it.isTransfer }, listOf("Shopping", "Bills")),
        windowDays = report.rules.windowDays,
    )
}

fun samplePurchase(id: Long, report: MomentumReport = SAMPLE_MOMENTUM): PurchaseUi =
    purchaseUi(report.events.single { it.id == id }, report, MomentumTags(MOMENTUM_TAGS), MOMENTUM_PESO)

fun adjustUi(
    custom: Boolean = false,
    text: String = "2000",
    invalid: Boolean = false,
    excluded: List<Long> = listOf(RENT.id, APPLIANCES.id),
    error: ErrorCode? = if (invalid) ErrorCode.AmountNotPositive else null,
): AdjustUi = AdjustUi(
    custom = custom,
    text = text,
    invalid = invalid,
    canSave = !invalid,
    auto = "₱2,000",
    count = if (invalid) null else MOMENTUM_EVENTS.size,
    excluded = MomentumTags(MOMENTUM_TAGS).known(excluded),
    symbol = "₱",
    floor = "₱2,000",
    zero = "₱0",
    topPercent = "10%",
    error = error,
    shown = if (custom) text else "2,000",
)

@Composable
fun SheetFrame(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = SCRIM_ALPHA))) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) { content() }
    }
}
