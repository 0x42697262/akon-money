package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.icon
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import java.time.format.DateTimeFormatter

private const val TIME_PATTERN = "HH:mm"
private const val TAG_SEPARATOR = ", "
private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern(TIME_PATTERN)
internal val CardShape = RoundedCornerShape(16.dp)
internal val CardContentPadding = 16.dp
internal val CardSpacing = 12.dp

@Composable
internal fun expenseTitle(item: ExpenseItem): String = item.note.ifBlank {
    item.tags.firstOrNull()?.name ?: stringResource(R.string.home_no_note)
}

@Composable
internal fun expenseSubtitle(item: ExpenseItem, trailing: String?, showId: Boolean): String {
    val tags = item.tags.joinToString(TAG_SEPARATOR) { it.name }.ifEmpty { stringResource(R.string.home_untagged) }
    val base =
        when {
            item.isTransfer -> stringResource(R.string.home_row_transfer, tags)
            trailing != null -> stringResource(R.string.home_row_meta, tags, trailing)
            else -> tags
        }.let { if (item.ratePending) stringResource(R.string.home_row_rate_pending, it) else it }
    return if (showId) stringResource(R.string.home_row_id, item.id, base) else base
}

@Composable
internal fun HomeExpenseRow(
    item: ExpenseItem,
    showId: Boolean,
    onOpen: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    trailing: String? = item.time?.format(timeFormatter),
) {
    SwipeToDeleteBox(
        onDelete = { onDelete(item.id) },
        modifier = Modifier.testTag(TestTags.EXPENSE_ROW_PREFIX + item.id),
    ) {
        StaticExpenseRow(item = item, showId = showId, onOpen = onOpen, trailing = trailing)
    }
}

@Composable
internal fun StaticExpenseRow(
    item: ExpenseItem,
    showId: Boolean,
    onOpen: (Long) -> Unit,
    trailing: String? = item.time?.format(timeFormatter),
    modifier: Modifier = Modifier,
) {
    val tag = item.tags.firstOrNull()
    ExpenseRow(
        title = expenseTitle(item),
        subtitle = expenseSubtitle(item, trailing, showId),
        amount = item.amount,
        avatarColor = tag?.color() ?: FallbackTagColor,
        icon = tag?.icon() ?: AkonIcons.Label,
        modifier = modifier,
        muted = item.isTransfer,
        onClick = { onOpen(item.id) },
    )
}

@Composable
internal fun HomeCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(CardContentPadding),
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(modifier = Modifier.padding(contentPadding)) { content() }
    }
}

@Composable
internal fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = MaterialTheme.padding.medium),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
