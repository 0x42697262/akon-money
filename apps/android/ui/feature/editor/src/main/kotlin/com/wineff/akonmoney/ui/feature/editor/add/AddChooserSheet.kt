package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.editor.R

@Composable
fun AddChooserSheet(onDismiss: () -> Unit, startWithSource: Boolean = false) {
    val navigator = LocalRouteNavigator.current
    var choosingSource by rememberSaveable { mutableStateOf(startWithSource) }
    AdaptiveSheet(onDismissRequest = onDismiss) {
        if (choosingSource) {
            ScanSourceContent(
                onSource = { source ->
                    onDismiss()
                    navigator.navigate(Route.ScanCapture(source))
                },
                onBack = { if (startWithSource) onDismiss() else choosingSource = false },
            )
        } else {
            AddChooserContent(
                onScan = { choosingSource = true },
                onAddExpense = {
                    onDismiss()
                    navigator.navigate(Route.AddExpense())
                },
            )
        }
    }
}

@Composable
fun AddChooserContent(onScan: () -> Unit, onAddExpense: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.ADD_CHOOSER)
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = MaterialTheme.padding.large),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        SheetHandle(Modifier.align(Alignment.CenterHorizontally))
        Text(text = stringResource(R.string.add_chooser_title), style = MaterialTheme.typography.headlineSmall)
        SourceRow(
            icon = ScanIcons.DocumentScanner,
            title = stringResource(R.string.add_chooser_scan),
            subtitle = stringResource(R.string.add_chooser_scan_hint),
            modifier = Modifier.testTag(TestTags.ADD_SCAN),
            onClick = onScan,
        )
        SourceRow(
            icon = AkonIcons.Edit,
            title = stringResource(R.string.add_chooser_expense),
            subtitle = stringResource(R.string.add_chooser_expense_hint),
            modifier = Modifier.testTag(TestTags.ADD_CHOOSER_EXPENSE),
            onClick = onAddExpense,
        )
    }
}
