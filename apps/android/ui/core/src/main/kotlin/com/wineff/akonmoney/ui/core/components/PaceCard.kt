package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.amountLarge

private val CardShape = RoundedCornerShape(16.dp)
private val CardHorizontalPadding = 16.dp
private val CardVerticalPadding = 14.dp
private val SectionSpacing = 8.dp
private val TrackHeight = 10.dp
private val TickOverhang = 4.dp
private val TickWidth = 2.dp
private val TrackTopPadding = 14.dp

enum class PaceTrend { Up, Down, Flat }

@Composable
fun PaceCard(
    title: String,
    amount: String,
    change: String,
    changeSuffix: String,
    trend: PaceTrend,
    progress: Float,
    tick: Float?,
    footerStart: String,
    footerEnd: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(horizontal = CardHorizontalPadding, vertical = CardVerticalPadding)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            AmountText(
                text = amount,
                modifier = Modifier.padding(top = SectionSpacing),
                style = MaterialTheme.typography.amountLarge,
                color = colors.onSurface,
            )
            ChangeLine(change = change, suffix = changeSuffix, trend = trend)
            PaceTrack(progress = progress, tick = tick, modifier = Modifier.padding(top = TrackTopPadding))
            Row(modifier = Modifier.fillMaxWidth().padding(top = SectionSpacing)) {
                Text(
                    text = footerStart,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Text(text = footerEnd, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = CardShape, color = colors.surfaceContainerLow) {
            content()
        }
    } else {
        Surface(modifier = modifier, shape = CardShape, color = colors.surfaceContainerLow) { content() }
    }
}

@Composable
private fun ChangeLine(change: String, suffix: String, trend: PaceTrend) {
    val trendColor =
        when (trend) {
            PaceTrend.Up -> MaterialTheme.akonColors.warn
            PaceTrend.Down -> MaterialTheme.akonColors.good
            PaceTrend.Flat -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    val arrow =
        when (trend) {
            PaceTrend.Up -> stringResource(R.string.trend_up_arrow)
            PaceTrend.Down -> stringResource(R.string.trend_down_arrow)
            PaceTrend.Flat -> ""
        }
    Text(
        text =
        buildAnnotatedString {
            withStyle(SpanStyle(color = trendColor)) {
                if (arrow.isNotEmpty()) {
                    append(arrow)
                    append(' ')
                }
                append(change)
            }
            append(' ')
            append(suffix)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun PaceTrack(
    progress: Float,
    tick: Float?,
    modifier: Modifier = Modifier,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    tickColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val fraction = progress.coerceIn(0f, 1f)
    Canvas(
        modifier =
        modifier
            .fillMaxWidth()
            .height(TrackHeight + TickOverhang * 2)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
    ) {
        val overhang = TickOverhang.toPx()
        val trackHeight = TrackHeight.toPx()
        val radius = CornerRadius(trackHeight / 2)
        drawRoundRect(trackColor, Offset(0f, overhang), Size(size.width, trackHeight), radius)
        if (fraction > 0f) {
            drawRoundRect(fillColor, Offset(0f, overhang), Size(size.width * fraction, trackHeight), radius)
        }
        if (tick != null) {
            val tickWidth = TickWidth.toPx()
            val x = (size.width * tick.coerceIn(0f, 1f) - tickWidth / 2).coerceIn(0f, size.width - tickWidth)
            drawRect(tickColor, Offset(x, 0f), Size(tickWidth, size.height))
        }
    }
}

private const val PREVIEW_PROGRESS = 0.47f
private const val PREVIEW_TICK = 0.43f

@PreviewLightDark
@Composable
private fun PaceCardPreview() {
    AkonTheme {
        Surface {
            PaceCard(
                title = stringResource(R.string.sample_pace_title),
                amount = stringResource(R.string.sample_pace_amount),
                change = stringResource(R.string.sample_pace_change),
                changeSuffix = stringResource(R.string.sample_pace_change_suffix),
                trend = PaceTrend.Up,
                progress = PREVIEW_PROGRESS,
                tick = PREVIEW_TICK,
                footerStart = stringResource(R.string.sample_pace_footer_start),
                footerEnd = stringResource(R.string.sample_pace_footer_end),
            )
        }
    }
}
