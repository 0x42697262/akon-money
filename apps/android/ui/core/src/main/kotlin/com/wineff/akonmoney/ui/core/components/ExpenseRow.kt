package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.amount
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.selectedBackground

private val RowVerticalPadding = 9.dp
private val RowSpacing = 14.dp
private val SubtitleSpacing = 2.dp
private const val MUTED_AVATAR_ALPHA = 0.7f
private const val MUTED_AMOUNT_ALPHA = 0.5f

@Composable
fun ExpenseRow(
    title: String,
    subtitle: String,
    amount: String,
    avatarColor: Color,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .selectedBackground(selected)
            .combinedClickable(
                enabled = onClick != null || onLongClick != null,
                onClick = { onClick?.invoke() },
                onLongClick = onLongClick,
            ).padding(horizontal = MaterialTheme.padding.medium, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowSpacing),
    ) {
        if (leading != null) {
            leading()
        } else {
            TagAvatar(
                color = avatarColor,
                icon = icon,
                modifier = if (muted) Modifier.alpha(MUTED_AVATAR_ALPHA) else Modifier,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (muted) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                modifier = Modifier.padding(top = SubtitleSpacing),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AmountText(
            text = amount,
            style = MaterialTheme.typography.amount,
            color = if (muted) colors.onSurface.copy(alpha = MUTED_AMOUNT_ALPHA) else colors.onSurface,
        )
    }
}

@PreviewLightDark
@Composable
private fun ExpenseRowPreview() {
    AkonTheme {
        Surface {
            Column {
                ExpenseRow(
                    title = stringResource(R.string.sample_expense_lunch),
                    subtitle = stringResource(R.string.sample_expense_lunch_meta),
                    amount = stringResource(R.string.sample_expense_lunch_amount),
                    avatarColor = SampleColors.food,
                    icon = AkonIcons.Restaurant,
                )
                ExpenseRow(
                    title = stringResource(R.string.sample_expense_savings),
                    subtitle = stringResource(R.string.sample_expense_savings_meta),
                    amount = stringResource(R.string.sample_expense_savings_amount),
                    avatarColor = SampleColors.savings,
                    icon = AkonIcons.Savings,
                    muted = true,
                )
            }
        }
    }
}
