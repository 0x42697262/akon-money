package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R
import com.wineff.akonmoney.ui.core.R as CoreR

private val OptionShape = RoundedCornerShape(8.dp)
private val OptionHeight = 48.dp
private val SymbolWidth = 32.dp

@Composable
fun SelectionCurrencyContent(count: Int, choices: List<CurrencyChoice>, onPick: (String) -> Unit, onAll: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Text(
            text = pluralStringResource(R.plurals.review_currency_title_rows, count, count),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = stringResource(R.string.review_currency_selection_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        choices.forEach { choice ->
            CurrencyOption(
                symbol = choice.symbol.trim(),
                code = choice.code,
                label = choiceLabel(choice),
                selected = choice.selected,
                onClick = { onPick(choice.code) },
                tag = TestTags.SCAN_REVIEW_CURRENCY_PREFIX + choice.code,
            )
        }
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = OptionHeight)
                .clip(OptionShape)
                .clickable(onClick = onAll)
                .padding(horizontal = MaterialTheme.padding.small)
                .testTag(TestTags.SCAN_REVIEW_ALL_CURRENCIES),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Icon(AkonIcons.Search, contentDescription = null, modifier = Modifier.widthIn(min = SymbolWidth))
            Text(text = stringResource(R.string.review_currency_all), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun CurrencyOption(
    symbol: String,
    code: String,
    label: String?,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = OptionHeight)
            .clip(OptionShape)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = MaterialTheme.padding.small, vertical = MaterialTheme.padding.extraSmall)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = SymbolWidth),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = code, style = MaterialTheme.typography.bodyLarge)
            label?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) Icon(AkonIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun AllCurrenciesDialog(choices: List<CurrencyChoice>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.review_all_currencies_title)) },
        text = {
            LazyColumn {
                items(choices, key = { it.code }) { choice ->
                    CurrencyOption(
                        symbol = choice.symbol.trim(),
                        code = choice.code,
                        label = null,
                        selected = choice.selected,
                        onClick = { onPick(choice.code) },
                        tag = TestTags.SCAN_REVIEW_CURRENCY_PREFIX + choice.code,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
