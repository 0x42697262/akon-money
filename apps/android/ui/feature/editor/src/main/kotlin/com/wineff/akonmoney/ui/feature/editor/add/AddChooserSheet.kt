package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.addbutton.AddChooserContent
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route

@Composable
fun AddChooserSheet(onDismiss: () -> Unit, startWithSource: Boolean = false) {
    AdaptiveSheet(onDismissRequest = onDismiss) { AddChooserFlow(onDismiss, startWithSource) }
}

@Composable
internal fun AddChooserFlow(onDismiss: () -> Unit, startWithSource: Boolean) {
    val navigator = LocalRouteNavigator.current
    var choosingSource by rememberSaveable { mutableStateOf(startWithSource) }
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
