package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.amountSmall
import com.wineff.akonmoney.ui.core.theme.padding

private val HeaderTopPadding = 14.dp
private val HeaderBottomPadding = 6.dp
private val TrailingSpacing = 8.dp

@Composable
fun DayHeader(
    label: String,
    total: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(
                start = MaterialTheme.padding.medium,
                end = MaterialTheme.padding.medium,
                top = HeaderTopPadding,
                bottom = HeaderBottomPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (total != null) {
            AmountText(
                text = total,
                style = MaterialTheme.typography.amountSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(TrailingSpacing))
            trailing()
        }
    }
}

@PreviewLightDark
@Composable
private fun DayHeaderPreview() {
    AkonTheme {
        Surface {
            DayHeader(
                label = stringResource(R.string.day_today),
                total = stringResource(R.string.sample_day_total),
            )
        }
    }
}
