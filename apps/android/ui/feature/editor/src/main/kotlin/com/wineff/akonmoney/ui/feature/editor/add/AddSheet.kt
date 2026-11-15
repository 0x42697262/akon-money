package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.EditorDialog
import com.wineff.akonmoney.ui.feature.editor.EditorDialogActions
import com.wineff.akonmoney.ui.feature.editor.EditorDialogHost
import com.wineff.akonmoney.ui.feature.editor.EditorEvent
import com.wineff.akonmoney.ui.feature.editor.R
import com.wineff.akonmoney.ui.feature.editor.RateState

@Composable
fun AddExpenseSheet(route: Route.AddExpense, onDismiss: () -> Unit) {
    val viewModel = routeViewModel<AddViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val resources = LocalResources.current
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.Saved, EditorEvent.Close -> onDismiss()

                is EditorEvent.OpenForm -> {
                    onDismiss()
                    navigator.navigate(Route.NewExpenseForm(event.seed))
                }

                is EditorEvent.Error -> error = event.message ?: resources.getString(R.string.editor_error)

                is EditorEvent.Duplicate, is EditorEvent.Deleted -> Unit
            }
        }
    }

    val actions =
        remember(viewModel) {
            AddActions(
                onKey = {
                    error = null
                    viewModel.onKey(it)
                },
                onCurrency = { viewModel.openDialog(EditorDialog.CurrencyPicker) },
                onExpand = viewModel::expand,
                onToday = viewModel::selectToday,
                onYesterday = viewModel::selectYesterday,
                onPickDate = { viewModel.openDialog(EditorDialog.DatePicker) },
                onPickTime = { viewModel.openDialog(EditorDialog.TimePicker) },
                onToggleTag = viewModel::toggleTag,
                onAllTags = { viewModel.openDialog(EditorDialog.TagPicker) },
                onNote = viewModel::setNote,
                onRepeat = viewModel::repeat,
                onEditRate = { viewModel.editRateFrom(viewModel.state.value) },
                onSave = viewModel::save,
            )
        }
    val dialogActions =
        remember(viewModel) {
            EditorDialogActions(
                onDismiss = viewModel::dismissDialog,
                onCurrency = viewModel::setCurrency,
                onToggleTag = viewModel::toggleTag,
                onDate = viewModel::setDate,
                onTime = viewModel::setTime,
                onConfirmRate = viewModel::confirmManualRate,
            )
        }

    AdaptiveSheet(onDismissRequest = onDismiss) {
        AddContent(state = state, actions = actions, error = error)
    }
    state.draft?.let { draft ->
        EditorDialogHost(state.dialog, draft, state.currencies, state.tagGroups, dialogActions)
    }
}

private fun AddViewModel.editRateFrom(state: AddState) {
    val main = state.main ?: return
    val rate = state.rate
    editRate(
        main = main,
        lastKnown = (rate as? RateState.Missing)?.lastKnown,
        current = (rate as? RateState.Resolved)?.rate,
        amountMinor = (state.amount as? AmountPreview.Value)?.minor,
    )
}
