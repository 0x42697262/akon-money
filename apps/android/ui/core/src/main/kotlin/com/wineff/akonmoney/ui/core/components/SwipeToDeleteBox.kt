package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding

val LocalSwipeDelete = staticCompositionLocalOf { SwipeDelete.Left }

fun SwipeDelete.deleteDirection(layoutDirection: LayoutDirection): SwipeToDismissBoxValue? {
    val leftIsEndToStart = layoutDirection == LayoutDirection.Ltr
    return when (this) {
        SwipeDelete.Off -> null

        SwipeDelete.Left ->
            if (leftIsEndToStart) SwipeToDismissBoxValue.EndToStart else SwipeToDismissBoxValue.StartToEnd

        SwipeDelete.Right ->
            if (leftIsEndToStart) SwipeToDismissBoxValue.StartToEnd else SwipeToDismissBoxValue.EndToStart
    }
}

fun deletes(deleteDirection: SwipeToDismissBoxValue?, dismissed: SwipeToDismissBoxValue): Boolean =
    deleteDirection != null && dismissed == deleteDirection

@Composable
fun SwipeToDeleteBox(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    swipe: SwipeDelete = LocalSwipeDelete.current,
    content: @Composable () -> Unit,
) {
    val deleteDirection = swipe.deleteDirection(LocalLayoutDirection.current)
    if (deleteDirection == null) {
        Box(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { content() }
        return
    }
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = deleteDirection == SwipeToDismissBoxValue.StartToEnd,
        enableDismissFromEndToStart = deleteDirection == SwipeToDismissBoxValue.EndToStart,
        onDismiss = { value -> if (deletes(deleteDirection, value)) onDelete() },
        backgroundContent = {
            val alignment =
                if (deleteDirection == SwipeToDismissBoxValue.StartToEnd) {
                    Arrangement.Start
                } else {
                    Arrangement.End
                }
            Row(
                modifier =
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = MaterialTheme.padding.large),
                horizontalArrangement = alignment,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AkonIcons.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { content() }
    }
}
