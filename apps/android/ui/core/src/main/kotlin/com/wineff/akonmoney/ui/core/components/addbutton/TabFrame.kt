package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeMeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.AppTabs
import com.wineff.akonmoney.ui.core.navigation.Route

private enum class FrameSlot { Bar, Content, Scrim, Dial, Button }

private object FrameOrder {
    const val CONTENT = 0f
    const val DIAL = 1f
    const val BUTTON = 2f
    const val BAR = 3f
}

@Stable
class AddDialState {
    var open: Boolean by mutableStateOf(false)
}

@Composable
fun rememberAddDialState(selected: Route, barVisible: Boolean): AddDialState =
    remember(selected, barVisible) { AddDialState() }

private class FrameSlots(
    val modal: Boolean,
    val barInsets: WindowInsets,
    val bar: @Composable (Dp) -> Unit,
    val content: @Composable () -> Unit,
    val scrim: @Composable () -> Unit,
    val dial: @Composable (Modifier) -> Unit,
    val button: @Composable () -> Unit,
)

@Composable
fun TabFrame(
    selected: Route,
    onSelect: (Route) -> Unit,
    barVisible: Boolean,
    dialOpen: Boolean,
    onAdd: () -> Unit,
    onDismissDial: () -> Unit,
    onOption: (AddOption) -> Unit,
    modifier: Modifier = Modifier,
    options: List<AddOption> = AddOptions.all,
    content: @Composable () -> Unit,
) {
    val buttonShown = barVisible && AppTabs.showsAddButton(selected)
    val open = dialOpen && buttonShown
    BackHandler(enabled = open, onBack = onDismissDial)
    val barInsets = NavigationBarDefaults.windowInsets
    val slots =
        FrameSlots(
            modal = open,
            barInsets = barInsets,
            bar = { centerAbove ->
                if (barVisible) {
                    AppTabBar(selected, onSelect, buttonShown, centerAboveEdge = centerAbove, windowInsets = barInsets)
                }
            },
            content = content,
            scrim = { Scrim(open, onDismissDial) },
            dial = { dialModifier -> SpeedDial(open, options, onOption, dialModifier) },
            button = { FrameButton(buttonShown, open, onAdd, onDismissDial) },
        )
    val background = MaterialTheme.colorScheme.background
    SubcomposeLayout(
        modifier = modifier.background(background).semantics { isTraversalGroup = true },
    ) { constraints -> layoutFrame(constraints, slots) }
}

private fun SubcomposeMeasureScope.layoutFrame(constraints: Constraints, slots: FrameSlots): MeasureResult {
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val insetLeft = slots.barInsets.getLeft(this, layoutDirection)
    val tabsWidth = (width - insetLeft - slots.barInsets.getRight(this, layoutDirection)).coerceAtLeast(0)
    val centerX = insetLeft + tabsWidth / 2
    val centerAbove = NotchGeometry.centerAboveBar(tabsWidth.toDp(), AppTabs.all.size)
    val bar =
        subcompose(FrameSlot.Bar) {
            Box(modifier = Modifier.ordered(FrameOrder.BAR).hiddenWhen(slots.modal)) { slots.bar(centerAbove) }
        }.map { it.measure(loose) }
    val barHeight = bar.maxOfOrNull { it.height } ?: 0
    val barTop = height - barHeight
    val clearance = barHeight.toDp()
    val body =
        subcompose(FrameSlot.Content) {
            Box(
                modifier =
                Modifier
                    .consumeWindowInsets(PaddingValues(bottom = clearance))
                    .ordered(FrameOrder.CONTENT)
                    .hiddenWhen(slots.modal),
            ) { slots.content() }
        }.map { it.measure(Constraints.fixed(width, barTop.coerceAtLeast(0))) }
    val scrim = subcompose(FrameSlot.Scrim, slots.scrim).map { it.measure(Constraints.fixed(width, height)) }
    val centerY = barTop - centerAbove.roundToPx()
    val buttonTop = centerY - (AddButtonDimens.Size / 2).roundToPx()
    val dialBottom = (buttonTop - AddButtonDimens.DialGap.roundToPx()).coerceAtLeast(0)
    val dial =
        subcompose(FrameSlot.Dial) { slots.dial(Modifier.semantics { traversalIndex = FrameOrder.DIAL }) }
            .map { it.measure(loose.copy(maxHeight = dialBottom)) }
    val button = subcompose(FrameSlot.Button, slots.button).map { it.measure(loose) }
    return layout(width, height) {
        body.forEach { it.place(0, 0) }
        bar.forEach { it.place(0, barTop) }
        scrim.forEach { it.place(0, 0) }
        dial.forEach { it.place(centerX - it.width / 2, dialBottom - it.height) }
        button.forEach { it.place(centerX - it.width / 2, centerY - it.height / 2) }
    }
}

private fun Modifier.ordered(index: Float): Modifier = semantics {
    isTraversalGroup = true
    traversalIndex = index
}

private fun Modifier.hiddenWhen(hidden: Boolean): Modifier = if (hidden) clearAndSetSemantics {} else this

@Composable
private fun FrameButton(shown: Boolean, open: Boolean, onAdd: () -> Unit, onDismissDial: () -> Unit) {
    AnimatedVisibility(
        visible = shown,
        enter =
        scaleIn(tween(AddButtonMotion.BUTTON_MILLIS), AddButtonMotion.HIDDEN_SCALE) +
            fadeIn(tween(AddButtonMotion.BUTTON_MILLIS)),
        exit =
        scaleOut(tween(AddButtonMotion.BUTTON_MILLIS), AddButtonMotion.HIDDEN_SCALE) +
            fadeOut(tween(AddButtonMotion.BUTTON_MILLIS)),
    ) {
        AddButton(
            open = open,
            onClick = if (open) onDismissDial else onAdd,
            modifier = Modifier.semantics { traversalIndex = FrameOrder.BUTTON },
        )
    }
}

@Composable
private fun Scrim(visible: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(AddButtonMotion.SCRIM_MILLIS)),
        exit = fadeOut(tween(AddButtonMotion.SCRIM_MILLIS)),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .testTag(TestTags.ADD_SCRIM)
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = AddButtonMotion.SCRIM_ALPHA))
                .clickable(interactionSource = null, indication = null, onClick = onDismiss)
                .clearAndSetSemantics {},
        )
    }
}

@Composable
fun AppTabBar(
    selected: Route,
    onSelect: (Route) -> Unit,
    notched: Boolean,
    modifier: Modifier = Modifier,
    centerAboveEdge: Dp = AddButtonDimens.CenterAboveBar,
    windowInsets: WindowInsets = NavigationBarDefaults.windowInsets,
) {
    val radius by animateDpAsState(
        targetValue = if (notched) AddButtonDimens.NotchRadius else 0.dp,
        animationSpec = tween(AddButtonMotion.NOTCH_MILLIS),
        label = AddButtonMotion.NOTCH_LABEL,
    )
    val container = NavigationBarDefaults.containerColor
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insetLeft = with(density) { windowInsets.getLeft(density, direction).toDp() }
    val insetRight = with(density) { windowInsets.getRight(density, direction).toDp() }
    Surface(
        shape = NotchedBarShape(radius, centerAboveEdge, insetLeft, insetRight),
        color = container,
        contentColor = MaterialTheme.colorScheme.contentColorFor(container),
        tonalElevation = NavigationBarDefaults.Elevation,
        modifier = modifier,
    ) {
        NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp, windowInsets = windowInsets) {
            AppTabs.all.forEach { tab ->
                val isSelected = selected == tab.route
                NavigationBarItem(
                    selected = isSelected,
                    onClick = { onSelect(tab.route) },
                    modifier = Modifier.testTag(tab.testTag),
                    icon = { Icon(if (isSelected) tab.selectedIcon else tab.icon, contentDescription = null) },
                    label = { Text(text = stringResource(tab.label)) },
                )
            }
        }
    }
}
