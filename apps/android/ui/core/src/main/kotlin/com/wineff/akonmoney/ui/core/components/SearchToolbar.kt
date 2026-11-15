// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.util.clearFocusOnSoftKeyboardHide
import com.wineff.akonmoney.ui.core.util.runOnEnterKeyPressed
import com.wineff.akonmoney.ui.core.util.secondaryItemAlpha
import com.wineff.akonmoney.ui.core.util.showSoftKeyboard
import kotlinx.coroutines.flow.drop

private val SearchFontSize = 18.sp

@Composable
fun SearchToolbar(
    searchQuery: String?,
    onChangeSearchQuery: (String?) -> Unit,
    modifier: Modifier = Modifier,
    titleContent: @Composable () -> Unit = {},
    navigateUp: (() -> Unit)? = null,
    searchEnabled: Boolean = true,
    placeholderText: String? = null,
    onSearch: (String) -> Unit = {},
    onClickCloseSearch: () -> Unit = { onChangeSearchQuery(null) },
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val focusRequester = remember { FocusRequester() }
    val searchFieldState = rememberTextFieldState(searchQuery.orEmpty())
    SyncSearchField(searchFieldState, searchQuery, onChangeSearchQuery)

    AppBar(
        modifier = modifier,
        titleContent = {
            if (searchQuery == null) {
                titleContent()
            } else {
                SearchField(
                    state = searchFieldState,
                    initiallyEmpty = remember { searchQuery.isEmpty() },
                    focusRequester = focusRequester,
                    placeholderText = placeholderText ?: stringResource(R.string.action_search_hint),
                    interactionSource = interactionSource,
                    onSearch = onSearch,
                )
            }
        },
        navigateUp = if (searchQuery == null) navigateUp else onClickCloseSearch,
        actions = {
            key(SEARCH_ACTION_KEY) {
                SearchAction(
                    searchEnabled = searchEnabled,
                    searchQuery = searchQuery,
                    onOpen = { onChangeSearchQuery("") },
                    onReset = {
                        searchFieldState.clearText()
                        onChangeSearchQuery("")
                        focusRequester.requestFocus()
                    },
                )
            }
            key(OTHER_ACTIONS_KEY) { actions() }
        },
        isActionMode = false,
        scrollBehavior = scrollBehavior,
    )
}

private const val SEARCH_ACTION_KEY = "search"
private const val OTHER_ACTIONS_KEY = "actions"

@Composable
private fun SyncSearchField(state: TextFieldState, searchQuery: String?, onChangeSearchQuery: (String?) -> Unit) {
    val currentOnChangeSearchQuery by rememberUpdatedState(onChangeSearchQuery)
    val searchOpen by rememberUpdatedState(searchQuery != null)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .drop(1)
            .collect { if (searchOpen) currentOnChangeSearchQuery(it) }
    }
    LaunchedEffect(searchQuery) {
        when {
            searchQuery == null -> state.clearText()
            searchQuery != state.text.toString() -> state.setTextAndPlaceCursorAtEnd(searchQuery)
        }
    }
}

@Composable
private fun SearchField(
    state: TextFieldState,
    initiallyEmpty: Boolean,
    focusRequester: FocusRequester,
    placeholderText: String,
    interactionSource: MutableInteractionSource,
    onSearch: (String) -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val searchAndClearFocus: () -> Unit = {
        val query = state.text.toString()
        if (query.isNotBlank()) {
            onSearch(query)
            focusManager.clearFocus()
            keyboardController?.hide()
            focusManager.moveFocus(FocusDirection.Next)
        }
    }
    val textStyle = searchTextStyle()
    BasicTextField(
        state = state,
        modifier =
        Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .runOnEnterKeyPressed(action = searchAndClearFocus)
            .showSoftKeyboard(initiallyEmpty)
            .clearFocusOnSoftKeyboardHide(),
        textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onBackground),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { searchAndClearFocus() },
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onBackground),
        interactionSource = interactionSource,
        decorator =
        TextFieldDefaults.decorator(
            state = state,
            enabled = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = null,
            interactionSource = interactionSource,
            placeholder = {
                Text(
                    modifier = Modifier.secondaryItemAlpha(),
                    text = placeholderText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = textStyle,
                )
            },
            container = {},
        ),
    )
}

@Composable
private fun searchTextStyle(): TextStyle = MaterialTheme.typography.titleMedium.copy(
    fontWeight = FontWeight.Normal,
    fontSize = SearchFontSize,
)

@Composable
private fun SearchAction(searchEnabled: Boolean, searchQuery: String?, onOpen: () -> Unit, onReset: () -> Unit) {
    when {
        !searchEnabled -> Unit

        searchQuery == null ->
            TooltipIconButton(
                tooltip = stringResource(R.string.action_search),
                icon = AkonIcons.Search,
                onClick = onOpen,
            )

        searchQuery.isNotEmpty() ->
            TooltipIconButton(
                tooltip = stringResource(R.string.action_reset),
                icon = AkonIcons.Close,
                onClick = onReset,
            )
    }
}
