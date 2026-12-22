package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch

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
                    is TagsEvent.Error -> event.message ?: resources.getString(R.string.tags_error)
                    is TagsEvent.SavedWithoutSettings -> resources.getString(R.string.tags_saved_without_settings)
                }
            scope.launch { snackbarHostState.showSnackbar(message) }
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
