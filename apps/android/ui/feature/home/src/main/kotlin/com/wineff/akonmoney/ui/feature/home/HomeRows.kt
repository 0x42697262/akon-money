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
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.row.ExpenseListRow
import com.wineff.akonmoney.ui.core.components.row.ExpenseRowData
import com.wineff.akonmoney.ui.core.components.row.clockTime
import com.wineff.akonmoney.ui.core.format.is24HourClock
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale

internal val CardShape = RoundedCornerShape(16.dp)
internal val CardContentPadding = 16.dp
internal val CardSpacing = 12.dp

internal fun ExpenseItem.toRow(trailing: String?): ExpenseRowData = ExpenseRowData(
    id = id,
    note = note,
    tags = tags,
    amount = amount,
    time = trailing,
    isTransfer = isTransfer,
    ratePending = ratePending,
)

@Composable
internal fun HomeExpenseRow(
    item: ExpenseItem,
    showId: Boolean,
    modifier: Modifier = Modifier,
    trailing: String? = item.time?.let { clockTime(it, currentLocale(), is24HourClock()) },
) {
    ExpenseListRow(
        data = item.toRow(trailing),
        modifier = modifier.fillMaxWidth().testTag(TestTags.EXPENSE_ROW_PREFIX + item.id),
        showId = showId,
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
