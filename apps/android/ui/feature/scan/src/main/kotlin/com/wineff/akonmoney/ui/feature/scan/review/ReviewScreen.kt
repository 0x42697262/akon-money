package com.wineff.akonmoney.ui.feature.scan.review

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.ConfirmDialog
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerSheet
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.navigation.LocalDraftResults
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSavedExpensesUndo
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.scan.R
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun ScanReviewScreen() {
    val viewModel = routeViewModel<ReviewViewModel>(Route.ScanReview)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val results = LocalDraftResults.current
    val navigator = LocalRouteNavigator.current
    var scrollRequest by remember { mutableStateOf<Int?>(null) }
    ReviewEvents(viewModel, snackbarHostState, listState) { index -> scrollRequest = index }
    LaunchedEffect(state.requestKeys) {
        state.requestKeys.forEach { key ->
            launch {
                results.pending(key).collect { pending ->
                    pending.forEach { result ->
                        results.consume(result)
                        viewModel.onDraftResult(result)
                    }
                }
            }
        }
    }
    LaunchedEffect(state.load) { if (state.load == ReviewLoad.Gone) navigator.back() }
    BackHandler { if (state.selecting) viewModel.endSelection() else viewModel.requestDiscard() }
    val actions = remember(viewModel) { reviewActions(viewModel) }
    ReviewContent(
        state = state,
        actions = actions,
        snackbarHostState = snackbarHostState,
        listState = listState,
        scrollRequest = scrollRequest,
        onScrolled = { scrollRequest = null },
    )
    ReviewDialogs(state, viewModel)
}

private fun reviewActions(viewModel: ReviewViewModel) = ReviewActions(
    onDiscard = viewModel::requestDiscard,
    onSelect = { viewModel.startSelection() },
    onAdjust = viewModel::openAdjust,
    onEndSelection = viewModel::endSelection,
    onSelectAll = viewModel::selectAll,
    onSetTagForSelection = viewModel::openTagsForSelection,
    onSetCurrencyForSelection = viewModel::openCurrencyForSelection,
    onSharedNote = viewModel::setSharedNote,
    onOpenSharedNote = viewModel::openSharedNote,
    onRemoveSharedNote = viewModel::removeSharedNote,
    onSetDate = viewModel::openSetDate,
    onSkipAll = viewModel::skipAllDuplicates,
    row =
    ReviewRowActions(
        onOpen = viewModel::editRow,
        onLongPress = viewModel::startSelection,
        onToggleSelected = viewModel::toggleSelection,
        onToggleIncluded = viewModel::toggleIncluded,
        onTag = viewModel::openTags,
        onAccept = viewModel::acceptSuggestion,
        onDismissSuggestion = viewModel::dismissSuggestion,
        onDismissSuggestedTag = viewModel::dismissSuggestedTag,
        onRemoveTags = viewModel::removeTags,
        onNewTag = viewModel::openNewTag,
        onSkip = viewModel::skipDuplicate,
        onKeep = viewModel::keepDuplicate,
        onDelete = viewModel::deleteRow,
        onCurrency = viewModel::openCurrencyMenu,
        menu =
        CurrencyMenuActions(
            onPick = viewModel::setCurrency,
            onAll = viewModel::openAllCurrencies,
            onDismiss = viewModel::dismissDialog,
        ),
    ),
    onAddRow = viewModel::addRow,
    onAddLine = viewModel::addLine,
    onShowUntagged = viewModel::showUntagged,
    onSave = viewModel::save,
    photo =
    PhotoActions(
        onToggle = viewModel::togglePhoto,
        onRemove = viewModel::removePhoto,
        onRetry = viewModel::retryPhoto,
        onRetake = viewModel::retakePhoto,
        onSetDate = viewModel::openSetDate,
        onOpenNote = viewModel::openSharedNote,
        onNote = { key, text -> viewModel.setSharedNote(text, key) },
        onRemoveNote = viewModel::removeSharedNote,
        onAddRow = viewModel::addRow,
        onAddLine = { index, key -> viewModel.addLine(index, key) },
    ),
)

@Composable
internal fun ReviewEvents(
    viewModel: ReviewViewModel,
    snackbarHostState: SnackbarHostState,
    listState: LazyListState,
    onScrollRequest: (Int) -> Unit,
) {
    val navigator = LocalRouteNavigator.current
    val undo = LocalSavedExpensesUndo.current
    val appSnackbar = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val locale = currentLocale()
    val scope = rememberCoroutineScope()
    var shown by remember { mutableIntStateOf(0) }
    var latestUndoable by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ReviewEvent.Saved -> {
                    navigator.navigate(Route.Home)
                    undo.offer(event.expenses)
                }

                is ReviewEvent.Error ->
                    scope.launch { snackbarHostState.showSnackbar(errorMessage(resources, event.code)) }

                is ReviewEvent.Message -> {
                    val undoable = event.kind in UNDOABLE
                    shown += 1
                    val mine = shown
                    if (undoable) latestUndoable = mine
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result =
                            snackbarHostState.showSnackbar(
                                message = messageText(resources, event, locale),
                                actionLabel = if (undoable) resources.getString(R.string.review_undo) else null,
                                duration = SnackbarDuration.Short,
                            )
                        when {
                            result == SnackbarResult.ActionPerformed -> viewModel.undo()
                            undoable && mine == latestUndoable -> viewModel.undoExpired()
                        }
                    }
                }

                is ReviewEvent.Navigate -> navigator.navigate(event.route)

                is ReviewEvent.ScrollTo ->
                    if (viewModel.state.value.several) {
                        onScrollRequest(event.index)
                    } else {
                        scope.launch { listState.animateScrollToItem(event.index + LEADING_ITEMS) }
                    }

                ReviewEvent.Close -> {
                    appSnackbar.currentSnackbarData?.dismiss()
                    navigator.back()
                }
            }
        }
    }
}

private val UNDOABLE =
    setOf(ReviewMessage.RowDeleted, ReviewMessage.DatesSet, ReviewMessage.DuplicatesSkipped, ReviewMessage.PhotoRemoved)

private fun messageText(resources: Resources, event: ReviewEvent.Message, locale: java.util.Locale): String =
    when (event.kind) {
        ReviewMessage.RowDeleted -> resources.getString(R.string.review_row_deleted)

        ReviewMessage.DatesSet ->
            resources.getString(
                R.string.review_dates_set,
                event.date?.let { DateFormats.format(it, DateSkeleton.Day, locale) }.orEmpty(),
            )

        ReviewMessage.DuplicatesSkipped ->
            resources.getQuantityString(R.plurals.review_duplicates_skipped, event.count, event.count)

        ReviewMessage.TagSet -> resources.getQuantityString(R.plurals.review_tag_set, event.count, event.count)

        ReviewMessage.RowAdded, ReviewMessage.LineAdded -> resources.getString(R.string.review_row_added)

        ReviewMessage.RowUpdated -> resources.getString(R.string.review_row_updated)

        ReviewMessage.TagCreated -> resources.getString(R.string.review_tag_created, event.name.orEmpty())

        ReviewMessage.CurrencySet ->
            resources.getQuantityString(R.plurals.review_currency_set, event.count, event.count)

        ReviewMessage.PhotoRemoved -> resources.getString(R.string.review_photo_removed, event.count)

        ReviewMessage.PhotoGone -> resources.getString(R.string.review_photo_gone, event.count)
    }

@Composable
private fun ReviewDialogs(state: ReviewState, viewModel: ReviewViewModel) {
    when (val dialog = state.dialog) {
        ReviewDialog.Discard ->
            ConfirmDialog(
                title = stringResource(R.string.review_discard_title),
                text = stringResource(R.string.review_discard_text),
                confirmLabel = stringResource(R.string.review_discard_rows),
                onConfirm = viewModel::discard,
                onDismissRequest = viewModel::dismissDialog,
                dismissLabel = stringResource(R.string.review_keep_editing),
            )

        ReviewDialog.SetDate ->
            AdaptiveSheet(onDismissRequest = viewModel::dismissDialog) {
                SetDateContent(viewModel::setToday, viewModel::setYesterday, viewModel::pickDate)
            }

        ReviewDialog.PickDate -> PickDateDialog(
            state.headerDate ?: state.today,
            viewModel::setAllDates,
            viewModel::dismissDialog,
        )

        ReviewDialog.Adjust ->
            AdaptiveSheet(onDismissRequest = viewModel::dismissDialog) {
                AdjustContent(state.suggestTags, viewModel::setSuggestTags, viewModel::dismissDialog)
            }

        is ReviewDialog.Tags -> {
            val picker = state.picker ?: return
            TagPickerSheet(
                title =
                if (dialog.rowIds.size > 1) {
                    pluralStringResource(R.plurals.review_tags_title_rows, dialog.rowIds.size, dialog.rowIds.size)
                } else {
                    stringResource(R.string.review_tags_title)
                },
                groups = state.tagGroups,
                state = picker,
                actions =
                TagPickerActions(
                    onToggle = viewModel::pickerToggle,
                    onRemove = viewModel::pickerRemove,
                    onQuery = viewModel::pickerQuery,
                    onCategory = viewModel::pickerCategory,
                    onDone = viewModel::confirmTags,
                    onDismiss = viewModel::dismissDialog,
                ),
                emptyLabel = stringResource(R.string.review_tags_empty),
            )
        }

        is ReviewDialog.NewTag -> NewTagDialog(dialog, state.categories, viewModel)

        is ReviewDialog.SelectionCurrency, is ReviewDialog.AllCurrencies -> CurrencyDialog(dialog, state, viewModel)

        is ReviewDialog.CurrencyMenu, null -> Unit
    }
}

@Composable
private fun CurrencyDialog(dialog: ReviewDialog, state: ReviewState, viewModel: ReviewViewModel) {
    when (dialog) {
        is ReviewDialog.SelectionCurrency ->
            AdaptiveSheet(onDismissRequest = viewModel::dismissDialog) {
                SelectionCurrencyContent(
                    dialog.rowIds.size,
                    state.currencyChoices,
                    viewModel::setCurrency,
                    viewModel::openAllCurrencies,
                )
            }

        is ReviewDialog.AllCurrencies ->
            AllCurrenciesDialog(state.allCurrencies, viewModel::setCurrency, viewModel::dismissDialog)

        else -> Unit
    }
}

@Composable
private fun NewTagDialog(dialog: ReviewDialog.NewTag, categories: List<String>, viewModel: ReviewViewModel) {
    AdaptiveSheet(onDismissRequest = viewModel::dismissDialog) {
        NewTagContent(
            sheet = dialog,
            categories = categories,
            actions =
            NewTagActions(
                onName = viewModel::setNewTagName,
                onCategory = viewModel::setNewTagCategory,
                onCreate = viewModel::createNewTag,
                onCancel = viewModel::dismissDialog,
            ),
        )
    }
}

@Composable
fun SetDateContent(onToday: () -> Unit, onYesterday: () -> Unit, onPick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(text = stringResource(R.string.review_set_date), style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(R.string.review_date_sheet_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            AssistChip(onClick = onToday, label = { Text(text = stringResource(R.string.review_date_today)) })
            AssistChip(onClick = onYesterday, label = { Text(text = stringResource(R.string.review_date_yesterday)) })
            AssistChip(onClick = onPick, label = { Text(text = stringResource(R.string.review_date_pick)) })
        }
    }
}

@Composable
fun AdjustContent(suggestTags: Boolean, onSuggestTags: (Boolean) -> Unit, onDone: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(text = stringResource(R.string.review_adjust_title), style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(R.string.review_suggest_tags), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(R.string.review_suggest_tags_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = suggestTags, onCheckedChange = onSuggestTags)
        }
        TextButton(onClick = onDone, modifier = Modifier.align(Alignment.End)) {
            Text(text = stringResource(R.string.review_done))
        }
    }
}

@Composable
private fun PickDateDialog(initial: LocalDate, onDate: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    if (millis ==
                        null
                    ) {
                        onDismiss()
                    } else {
                        onDate(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
            ) { Text(text = stringResource(R.string.review_date_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) } },
    ) {
        DatePicker(state = state)
    }
}
