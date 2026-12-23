package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun TagsScreen() {
    val viewModel = routeViewModel<TagsViewModel>(Route.Tags)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message =
                when (event) {
                    is TagsEvent.TagDeleted -> resources.getString(R.string.tags_deleted, event.name)
                    is TagsEvent.Error -> errorMessage(resources, event.code)
                    is TagsEvent.SavedWithoutSettings -> resources.getString(R.string.tags_saved_without_settings)
                    is TagsEvent.IconsUnreadable -> resources.getString(R.string.tags_icons_unreadable)
                    TagsEvent.IconsReset -> resources.getString(R.string.tags_icons_reset_done)
                }
            val retry = (event as? TagsEvent.IconsUnreadable)?.retry
            scope.launch {
                val result =
                    snackbarHostState.showSnackbar(
                        message = message,
                        actionLabel = retry?.let { resources.getString(CoreR.string.action_reset) },
                        duration = if (retry == null) SnackbarDuration.Short else SnackbarDuration.Long,
                    )
                if (retry != null && result == SnackbarResult.ActionPerformed) viewModel.askResetIcons(retry)
            }
        }
    }
    TagsContent(state = state, actions = rememberTagsActions(viewModel), snackbarHostState = snackbarHostState)
}

@Composable
private fun rememberTagsActions(viewModel: TagsViewModel): TagsActions {
    val navigator = LocalRouteNavigator.current
    return remember(viewModel, navigator) {
        TagsActions(
            onBack = navigator::back,
            onRetry = viewModel::retry,
            onSearch = viewModel::setSearch,
            onMove = viewModel::move,
            onDrop = viewModel::commitOrder,
            onNew = viewModel::openNew,
            onEdit = viewModel::openEdit,
            onFormChange = viewModel::updateForm,
            onSave = viewModel::saveTag,
            onAskDelete = viewModel::askDeleteTag,
            onCancelDelete = viewModel::cancelDeleteTag,
            onConfirmDelete = viewModel::confirmDeleteTag,
            onOpenCategories = viewModel::openCategories,
            onAddCategory = viewModel::startAddCategory,
            onRenameCategory = viewModel::startRenameCategory,
            onCategoryNameChange = viewModel::updateCategoryName,
            onSaveCategoryName = viewModel::saveCategoryName,
            onAskDeleteCategory = viewModel::askDeleteCategory,
            onConfirmDeleteCategory = viewModel::confirmDeleteCategory,
            onBackToCategories = viewModel::backToCategories,
            onDismiss = viewModel::dismissDialog,
            onConfirmResetIcons = viewModel::confirmResetIcons,
            onOpenIconPicker = viewModel::openIconPicker,
            onIconSearch = viewModel::searchIcons,
            onIconGroup = viewModel::selectIconGroup,
            onPickIcon = viewModel::pickIcon,
            onResetIcon = viewModel::resetIcon,
            onCloseIconPicker = viewModel::closeIconPicker,
            onOpenColorPicker = viewModel::openColorPicker,
            onColorSegment = viewModel::selectColorSegment,
            onPickColor = viewModel::pickColor,
            onSpectrum = viewModel::pickSpectrum,
            onHexChange = viewModel::editHex,
            onApplyColor = viewModel::applyColor,
            onCancelColor = viewModel::cancelColorPicker,
        )
    }
}
