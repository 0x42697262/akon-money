package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R

private val TrackHeight = 6.dp
private val TrackShape = RoundedCornerShape(3.dp)

@Composable
fun PassphraseMeterView(meter: MeterUi, modifier: Modifier = Modifier) {
    val assessment = meter.assessment
    val fill =
        when {
            meter.codePoints == 0 -> 0f

            assessment == null -> SyncUiConstants.METER_MIN_FILL

            else ->
                (assessment.guessesLog10 / SyncUiConstants.METER_FULL_GUESSES_LOG10).toFloat()
                    .coerceIn(SyncUiConstants.METER_MIN_FILL, 1f)
        }
    val color = meterColor(meter)
    val animatedFill by animateFloatAsState(fill, spring())
    val animatedColor by animateColorAsState(color)
    Column(
        modifier = modifier.fillMaxWidth().testTag(TestTags.SYNC_METER),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(TrackHeight)
                .clip(TrackShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier =
                Modifier
                    .fillMaxWidth(animatedFill)
                    .fillMaxHeight()
                    .clip(TrackShape)
                    .background(animatedColor),
            )
        }
        MeterLabel(meter, animatedColor)
        Text(
            text = meterAdvice(meter),
            style = MaterialTheme.typography.bodySmall,
            color = if (assessment?.refusal !=
                null
            ) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun MeterLabel(meter: MeterUi, color: Color) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        meterLabel(meter)?.let { label ->
            Text(
                text = label,
                color = color,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (meter.codePoints > 0) {
            Text(
                text = pluralStringResource(R.plurals.sync_meter_characters, meter.codePoints, meter.codePoints),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun meterColor(meter: MeterUi): Color {
    val assessment = meter.assessment ?: return MaterialTheme.colorScheme.outline
    return when {
        assessment.refusal != null || assessment.strength == PassphraseStrength.Weak -> MaterialTheme.colorScheme.error
        assessment.strength == PassphraseStrength.Fair -> MaterialTheme.akonColors.warn
        else -> MaterialTheme.akonColors.good
    }
}

@Composable
private fun meterLabel(meter: MeterUi): String? {
    val assessment = meter.assessment ?: return null
    return when {
        assessment.refusal == ErrorCode.SyncPassphraseBlocklisted -> stringResource(R.string.sync_meter_common)

        assessment.refusal is ErrorCode.SyncPassphraseTooShort -> stringResource(R.string.sync_meter_too_short)

        assessment.refusal != null || assessment.strength == PassphraseStrength.Weak ->
            stringResource(R.string.sync_meter_weak)

        assessment.strength == PassphraseStrength.Fair -> stringResource(R.string.sync_meter_fair)

        else -> stringResource(R.string.sync_meter_strong)
    }
}

@Composable
private fun meterAdvice(meter: MeterUi): String {
    val assessment = meter.assessment
    val refusal = assessment?.refusal
    return when {
        meter.codePoints == 0 || assessment == null -> stringResource(R.string.sync_meter_hint)

        refusal is ErrorCode.SyncPassphraseTooShort -> {
            val missing = (refusal.min - meter.codePoints).coerceAtLeast(1).toInt()
            pluralStringResource(R.plurals.sync_meter_more_needed, missing, missing)
        }

        refusal != null -> errorMessage(refusal)

        assessment.strength == PassphraseStrength.Fair ->
            stringResource(R.string.sync_meter_fair_advice, crackTime(assessment.offlineSeconds))

        else -> stringResource(R.string.sync_meter_time, crackTime(assessment.offlineSeconds))
    }
}

@Composable
fun crackTime(seconds: Double): String {
    val years = seconds / SyncUiConstants.SECONDS_PER_YEAR
    return when {
        seconds < SyncUiConstants.SECONDS_PER_MINUTE -> stringResource(R.string.sync_time_under_minute)

        seconds < SyncUiConstants.SECONDS_PER_HOUR -> counted(
            R.plurals.sync_time_minutes,
            seconds / SyncUiConstants.SECONDS_PER_MINUTE,
        )

        seconds < SyncUiConstants.SECONDS_PER_DAY -> counted(
            R.plurals.sync_time_hours,
            seconds / SyncUiConstants.SECONDS_PER_HOUR,
        )

        seconds < SyncUiConstants.SECONDS_PER_MONTH -> counted(
            R.plurals.sync_time_days,
            seconds / SyncUiConstants.SECONDS_PER_DAY,
        )

        years < 1 -> counted(R.plurals.sync_time_months, seconds / SyncUiConstants.SECONDS_PER_MONTH)

        years < SyncUiConstants.YEARS_SHOWN_MAX -> counted(R.plurals.sync_time_years, years)

        else -> stringResource(R.string.sync_time_over_million_years)
    }
}

@Composable
private fun counted(plural: Int, value: Double): String {
    val count = value.toLong().coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
    return pluralStringResource(plural, count, count)
}
