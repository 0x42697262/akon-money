package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.amount
import com.wineff.akonmoney.ui.core.theme.amountLarge
import com.wineff.akonmoney.ui.core.theme.padding
import java.time.LocalDate

private val CardShape = RoundedCornerShape(16.dp)
private val BarShape = RoundedCornerShape(3.dp)
private val BarHeight = 6.dp
private val RowMinHeight = 64.dp
private val LineSpacing = 4.dp
private const val TRACK_ALPHA = 0.12f

@Composable
internal fun SummaryCard(summary: TimelineSummary) {
    Surface(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.HISTORY_SUMMARY_CARD),
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
            Text(
                text = pluralStringResource(R.plurals.history_summary_spent, summary.count, summary.count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AmountText(text = summary.total, style = MaterialTheme.typography.amountLarge)
        }
    }
}

@Composable
internal fun SummaryRowItem(row: SummaryRow, onDrill: (TimelineGroup, LocalDate, LocalDate) -> Unit) {
    val expenses = pluralStringResource(R.plurals.history_summary_expenses, row.count, row.count)
    val line =
        if (row.level == TimelineGroup.Day) {
            expenses
        } else {
            stringResource(
                R.string.history_summary_line,
                expenses,
                pluralStringResource(R.plurals.history_summary_days, row.days, row.days),
            )
        }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clickable(onClickLabel = stringResource(R.string.history_summary_open, row.label)) {
                onDrill(row.level, row.from, row.to)
            }.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.HISTORY_SUMMARY_PREFIX + row.level.name.lowercase() + "_" + row.from),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LineSpacing)) {
            Text(text = row.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SummaryBar(row.fraction)
        }
        AmountText(text = row.total, style = MaterialTheme.typography.amount)
        Icon(AkonIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SummaryBar(fraction: Float) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(BarHeight)
            .background(colors.onSurface.copy(alpha = TRACK_ALPHA), BarShape),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(BarHeight)
                .background(colors.primary, BarShape),
        )
    }
}
