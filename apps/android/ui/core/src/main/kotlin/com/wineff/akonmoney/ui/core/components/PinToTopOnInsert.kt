package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos

private class TopAnchor(var key: Any?)

@Composable
fun PinToTopOnInsert(listState: LazyListState, firstKey: Any?) {
    val anchor = remember(listState) { TopAnchor(firstKey) }
    LaunchedEffect(listState, firstKey) {
        val previous = anchor.key
        anchor.key = firstKey
        if (previous == null || previous == firstKey) return@LaunchedEffect
        withFrameNanos { }
        val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@LaunchedEffect
        val anchoredOnOldTop = visible.key == previous && listState.firstVisibleItemScrollOffset == 0
        if (anchoredOnOldTop && listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
    }
}
