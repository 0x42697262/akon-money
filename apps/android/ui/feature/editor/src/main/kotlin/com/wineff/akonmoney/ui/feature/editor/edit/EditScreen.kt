package com.wineff.akonmoney.ui.feature.editor.edit

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.navigation.LocalDraftResults
import com.wineff.akonmoney.ui.core.navigation.LocalExpenseUndo
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.EditorDialog
import com.wineff.akonmoney.ui.feature.editor.EditorDialogHost
import com.wineff.akonmoney.ui.feature.editor.EditorEvent
import com.wineff.akonmoney.ui.feature.editor.RateState

@Composable
fun EditExpenseScreen(route: Route) {
    val viewModel = routeViewModel<EditViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker by viewModel.tagPicker.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    EditEventEffect(viewModel, snackbarHostState)
    BackHandler(onBack = viewModel::back)

    val actions =
        remember(viewModel) {
            EditActions(
                onBack = viewModel::back,
                onSave = viewModel::save,
                onExpression = viewModel::setExpression,
                onCurrency = { viewModel.openDialog(EditorDialog.CurrencyPicker) },
                onEditRate = { viewModel.editRateFrom(viewModel.state.value) },
                onRemoveTag = viewModel::removeTag,
                onAddSuggested = viewModel::toggleTag,
                onAddTag = viewModel::openTagPicker,
                onNote = viewModel::setNote,
                onPickDate = { viewModel.openDialog(EditorDialog.DatePicker) },
                onPickTime = { viewModel.openDialog(EditorDialog.TimePicker) },
                onDuplicate = viewModel::duplicate,
                onDelete = viewModel::delete,
                onDiscard = viewModel::discard,
                onKeepEditing = viewModel::dismissDialog,
                onRetry = viewModel::retry,
            )
        }
    EditContent(state = state, actions = actions, snackbarHostState = snackbarHostState)
    state.draft?.let { draft ->
        EditorDialogHost(state.dialog, draft, state.currencies, state.tagGroups, picker, viewModel)
    }
}

@Composable
private fun EditEventEffect(viewModel: EditViewModel, snackbarHostState: SnackbarHostState) {
    val navigator = LocalRouteNavigator.current
    val undo = LocalExpenseUndo.current
    val results = LocalDraftResults.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.Saved, EditorEvent.Close -> navigator.back()

                is EditorEvent.Deleted -> {
                    navigator.back()
                    undo.offer(event.expense)
                }

                is EditorEvent.Duplicate -> navigator.navigate(Route.AddExpense(event.seed))

                is EditorEvent.OpenForm -> navigator.navigate(Route.NewExpenseForm(event.seed))

                is EditorEvent.DraftReturned -> {
                    results.deliver(event.result)
                    navigator.back()
                }

                is EditorEvent.Error -> snackbarHostState.showSnackbar(errorMessage(resources, event.code))
            }
        }
    }
}

private fun EditViewModel.editRateFrom(state: EditState) {
    val main = state.main ?: return
    val rate = state.rate
    editRate(
        main = main,
        lastKnown = (rate as? RateState.Missing)?.lastKnown,
        current = (rate as? RateState.Resolved)?.rate,
        amountMinor = (state.amount as? AmountPreview.Value)?.minor,
    )
}
