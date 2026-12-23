package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.NameAmountRow
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.LocalDate

private val RowVertical = 8.dp
private val RowGap = 12.dp
private val BadgeGap = 4.dp
private val BadgeTop = 2.dp
private val AvatarSize = 32.dp
private val AvatarGlyphSize = 18.dp
private const val BADGE_ALPHA = 0.18f

@Composable
internal fun <T> FeedCard(
    title: String,
    total: Int,
    rows: List<T>,
    cardTestTag: String,
    empty: String,
    hints: List<String>,
    row: @Composable (T) -> Unit,
) {
    var expanded by rememberSaveable(cardTestTag) { mutableStateOf(false) }
    val shown = if (expanded) rows else rows.take(UnusualConstants.FEED_PREVIEW)
    InsightCard(
        modifier = Modifier.testTag(cardTestTag),
        title = title,
        trailing = {
            if (total > 0) {
                Pill(
                    text = pluralStringResource(R.plurals.unusual_flagged, total, total),
                    color = MaterialTheme.colorScheme.error.copy(alpha = BADGE_ALPHA),
                    contentColor = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
    ) {
        hints.forEach { HintText(it) }
        if (rows.isEmpty()) {
            Text(text = empty, style = MaterialTheme.typography.bodyMedium)
        }
        shown.forEach { row(it) }
        if (rows.size > UnusualConstants.FEED_PREVIEW) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag(TestTags.UNUSUAL_MORE),
            ) {
                Text(
                    text =
                    if (expanded) {
                        stringResource(R.string.unusual_show_less)
                    } else {
                        val more = rows.size - UnusualConstants.FEED_PREVIEW
                        pluralStringResource(R.plurals.unusual_show_more, more, more)
                    },
                )
            }
        }
    }
}

@Composable
private fun FeedRow(
    tag: Tag,
    amount: String,
    note: String,
    rowTestTag: String,
    onClick: () -> Unit,
    details: @Composable ColumnScope.() -> Unit,
) {
    val color = tag.color()
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = RowVertical)
            .testTag(rowTestTag),
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        TagAvatar(
            color = color,
            icon = tag.glyph(),
            size = AvatarSize,
            iconSize = AvatarGlyphSize,
            tint = pillTextColor(color).color(),
        )
        Column(modifier = Modifier.weight(1f)) {
            NameAmountRow(
                name = {
                    Text(
                        text = tag.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                amount = { AmountText(text = amount) },
            )
            if (note.isNotEmpty()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            details()
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Pill(
        text = text,
        color = color.copy(alpha = BADGE_ALPHA),
        contentColor = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun severityColor(severity: UnusualSeverity): Color = when (severity) {
    UnusualSeverity.Notable -> MaterialTheme.colorScheme.primary
    UnusualSeverity.Unusual -> MaterialTheme.colorScheme.tertiary
    UnusualSeverity.Extreme -> MaterialTheme.colorScheme.error
}

@Composable
private fun kindColor(kind: SpikeKind): Color = when (kind) {
    SpikeKind.Spike -> MaterialTheme.colorScheme.primary
    SpikeKind.FreshReturn -> MaterialTheme.colorScheme.tertiary
    SpikeKind.FreshSpike -> MaterialTheme.colorScheme.error
}

@Composable
internal fun UnusualRow(row: UnusualRowUi, reference: LocalDate?, onOpen: (HistorySeed) -> Unit) {
    FeedRow(row.tag, row.amount, row.note, TestTags.UNUSUAL_ROW_PREFIX + row.id, { onOpen(row.history) }) {
        Row(
            modifier = Modifier.padding(top = BadgeTop),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BadgeGap),
        ) {
            Badge(stringResource(severityLabel(row.severity)), severityColor(row.severity))
        }
        HintText(rowDetail(row, reference))
    }
}

@Composable
internal fun SpikeRow(row: SpikeRowUi, reference: LocalDate?, onOpen: (HistorySeed) -> Unit) {
    FeedRow(row.tag, row.amount, row.note, TestTags.UNUSUAL_SPIKE_PREFIX + row.id, { onOpen(row.history) }) {
        Row(
            modifier = Modifier.padding(top = BadgeTop),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BadgeGap),
        ) {
            Badge(stringResource(spikeLabel(row.kind)), kindColor(row.kind))
            if (row.rare) Badge(stringResource(R.string.unusual_rare), MaterialTheme.colorScheme.error)
        }
        HintText(spikeDetail(row, reference))
    }
}
