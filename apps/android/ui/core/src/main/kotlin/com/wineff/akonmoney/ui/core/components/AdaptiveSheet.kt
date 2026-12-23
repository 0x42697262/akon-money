// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wineff.akonmoney.ui.core.util.isTabletUi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val ALPHA_ANIMATION_LABEL = "alpha"
private const val SHEET_ANIMATION_MILLIS = 350
private const val ANCHOR_OPEN = 0
private const val ANCHOR_CLOSED = 1
private val SheetMaxWidth = 460.dp
private val SheetDialogVerticalPadding = 16.dp
private val SheetPositionalThreshold = 56.dp
private val sheetAnimationSpec = tween<Float>(durationMillis = SHEET_ANIMATION_MILLIS)
private val dialogProperties =
    DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
    )

@Composable
fun AdaptiveSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    enableImplicitDismiss: Boolean = true,
    content: @Composable () -> Unit,
) {
    val isTabletUi = isTabletUi()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = dialogProperties,
    ) {
        AdaptiveSheetContent(
            isTabletUi = isTabletUi,
            enableImplicitDismiss = enableImplicitDismiss,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            content = content,
        )
    }
}

@Composable
fun AdaptiveSheetContent(
    isTabletUi: Boolean,
    enableImplicitDismiss: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (isTabletUi) {
        CenteredSheet(enableImplicitDismiss, onDismissRequest, modifier, content)
    } else {
        BottomSheet(enableImplicitDismiss, onDismissRequest, modifier, content)
    }
}

@Composable
private fun CenteredSheet(
    enableImplicitDismiss: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var targetAlpha by remember { mutableFloatStateOf(0f) }
    val alpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = sheetAnimationSpec,
        label = ALPHA_ANIMATION_LABEL,
    )
    val internalOnDismissRequest: () -> Unit = {
        scope.launch {
            targetAlpha = 0f
            onDismissRequest()
        }
    }
    Box(
        modifier =
        Modifier
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enableImplicitDismiss,
                onClick = internalOnDismissRequest,
            ).fillMaxSize()
            .alpha(alpha),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier =
            Modifier
                .requiredWidthIn(max = SheetMaxWidth)
                .clickable(interactionSource = null, indication = null, onClick = {})
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
                .padding(vertical = SheetDialogVerticalPadding)
                .then(modifier),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = {
                BackHandler(
                    enabled = enableImplicitDismiss && remember { derivedStateOf { alpha > 0f } }.value,
                    onBack = internalOnDismissRequest,
                )
                content()
            },
        )
        LaunchedEffect(Unit) {
            targetAlpha = 1f
        }
    }
}

@Composable
private fun BottomSheet(
    enableImplicitDismiss: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state =
        rememberSaveable(saver = AnchoredDraggableState.Saver()) {
            AnchoredDraggableState(initialValue = ANCHOR_CLOSED)
        }
    val flingBehavior = rememberSheetFlingBehavior(state)
    val internalOnDismissRequest = {
        if (state.settledValue == ANCHOR_OPEN) {
            scope.launch { state.animateTo(ANCHOR_CLOSED) }
        }
    }
    Box(
        modifier =
        Modifier
            .clickable(interactionSource = null, indication = null, onClick = internalOnDismissRequest)
            .fillMaxSize()
            .onSizeChanged {
                state.updateAnchors(
                    DraggableAnchors {
                        ANCHOR_OPEN at 0f
                        ANCHOR_CLOSED at it.height.toFloat()
                    },
                )
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier =
            Modifier
                .widthIn(max = SheetMaxWidth)
                .clickable(interactionSource = null, indication = null, onClick = {})
                .sheetDrag(state, enableImplicitDismiss)
                .then(modifier)
                .offset { IntOffset(0, state.offset.takeIf { it.isFinite() }?.roundToInt() ?: 0) }
                .anchoredDraggable(
                    state = state,
                    orientation = Orientation.Vertical,
                    enabled = enableImplicitDismiss,
                    flingBehavior = flingBehavior,
                ).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .statusBarsPadding(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            content = {
                BackHandler(
                    enabled = enableImplicitDismiss && state.targetValue == ANCHOR_OPEN,
                    onBack = internalOnDismissRequest,
                )
                content()
            },
        )
        SheetOpenEffect(state, onDismissRequest)
    }
}

@Composable
private fun rememberSheetFlingBehavior(state: AnchoredDraggableState<Int>): TargetedFlingBehavior {
    val density = LocalDensity.current
    return AnchoredDraggableDefaults.flingBehavior(
        state = state,
        positionalThreshold = { _: Float -> with(density) { SheetPositionalThreshold.toPx() } },
        animationSpec = sheetAnimationSpec,
    )
}

@Composable
private fun SheetOpenEffect(state: AnchoredDraggableState<Int>, onDismissRequest: () -> Unit) {
    LaunchedEffect(state) {
        launch { state.animateTo(ANCHOR_OPEN) }
        snapshotFlow { state.settledValue }
            .drop(1)
            .filter { it == ANCHOR_CLOSED }
            .collectLatest { onDismissRequest() }
    }
}

@Composable
private fun Modifier.sheetDrag(state: AnchoredDraggableState<Int>, enabled: Boolean): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val connection =
        remember(state) {
            state.preUpPostDownNestedScrollConnection {
                scope.launch { state.settle(sheetAnimationSpec) }
            }
        }
    return this.nestedScroll(connection)
}

private fun <T> AnchoredDraggableState<T>.preUpPostDownNestedScrollConnection(onFling: (velocity: Float) -> Unit) =
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val delta = available.y
            return if (delta < 0 && source == NestedScrollSource.UserInput) {
                Offset(0f, dispatchRawDelta(delta))
            } else {
                Offset.Zero
            }
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (source == NestedScrollSource.UserInput) {
                Offset(0f, dispatchRawDelta(available.y))
            } else {
                Offset.Zero
            }

        override suspend fun onPreFling(available: Velocity): Velocity {
            val toFling = available.y
            return if (toFling < 0 && offset > anchors.minPosition()) {
                onFling(toFling)
                available
            } else {
                Velocity.Zero
            }
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            onFling(available.y)
            return if (targetValue != settledValue) available else Velocity.Zero
        }
    }
