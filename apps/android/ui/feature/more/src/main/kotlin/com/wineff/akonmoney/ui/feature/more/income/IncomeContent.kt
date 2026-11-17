package com.wineff.akonmoney.ui.feature.more.income

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.more.R

@Composable
fun IncomeContent(state: IncomeState, actions: IncomeActions) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.income_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Text(
                text = stringResource(R.string.income_explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IncomeField(
                label = stringResource(R.string.income_before),
                value = state.before,
                symbol = state.currencySymbol,
                enabled = !state.loading,
                tag = TestTags.INCOME_BEFORE,
                imeAction = ImeAction.Next,
                onChange = actions.onBefore,
            )
            IncomeField(
                label = stringResource(R.string.income_now),
                value = state.now,
                symbol = state.currencySymbol,
                enabled = !state.loading,
                tag = TestTags.INCOME_NOW,
                imeAction = ImeAction.Done,
                onChange = actions.onNow,
            )
        }
    }
}

@Composable
private fun IncomeField(
    label: String,
    value: String,
    symbol: String,
    enabled: Boolean,
    tag: String,
    imeAction: ImeAction,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        enabled = enabled,
        label = { Text(text = label) },
        prefix = { Text(text = symbol) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Start),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
    )
}
