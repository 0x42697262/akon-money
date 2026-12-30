package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.Route

data class AddOption(val icon: ImageVector, @StringRes val label: Int, val testTag: String, val route: Route)

object AddOptions {
    val all: List<AddOption> =
        listOf(
            AddOption(
                ScanIcons.DocumentScanner,
                R.string.add_option_scan,
                TestTags.ADD_DIAL_SCAN,
                Route.ScanSourceChooser,
            ),
            AddOption(AkonIcons.Edit, R.string.add_option_expense, TestTags.ADD_DIAL_EXPENSE, Route.AddExpense()),
        )
}

@Composable
fun AddButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val progress by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(AddButtonMotion.ICON_MILLIS),
        label = AddButtonMotion.ICON_LABEL,
    )
    val description = stringResource(if (open) R.string.add_button_close else R.string.add_button_add)
    FloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        modifier =
        modifier
            .size(AddButtonDimens.Size)
            .testTag(TestTags.ADD_BUTTON)
            .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = AkonIcons.ReceiptLong,
                contentDescription = null,
                modifier =
                Modifier.graphicsLayer {
                    alpha = 1f - progress
                    rotationZ = AddButtonMotion.QUARTER_TURN_DEGREES * progress
                },
            )
            Icon(
                imageVector = AkonIcons.Close,
                contentDescription = null,
                modifier =
                Modifier.graphicsLayer {
                    alpha = progress
                    rotationZ = -AddButtonMotion.QUARTER_TURN_DEGREES * (1f - progress)
                },
            )
        }
    }
}

@Composable
fun SpeedDial(open: Boolean, options: List<AddOption>, onOption: (AddOption) -> Unit, modifier: Modifier = Modifier) {
    val first = remember { FocusRequester() }
    Column(
        modifier = modifier.testTag(TestTags.ADD_DIAL).semantics { isTraversalGroup = true },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AddButtonDimens.DialSpacing),
    ) {
        options.withIndex().reversed().forEach { (index, option) ->
            AnimatedVisibility(
                visible = open,
                enter =
                fadeIn(tween(AddButtonMotion.DIAL_MILLIS, index * AddButtonMotion.DIAL_STAGGER_MILLIS)) +
                    slideInVertically(tween(AddButtonMotion.DIAL_MILLIS, index * AddButtonMotion.DIAL_STAGGER_MILLIS)) {
                        it / 2
                    },
                exit = fadeOut(tween(AddButtonMotion.SCRIM_MILLIS)) + slideOutVertically { it / 2 },
            ) {
                DialOption(
                    option = option,
                    onClick = { onOption(option) },
                    modifier =
                    Modifier
                        .semantics { traversalIndex = index.toFloat() }
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                )
            }
        }
    }
    LaunchedEffect(open) {
        if (open && options.isNotEmpty()) first.requestFocus()
    }
}

@Composable
private fun DialOption(option: AddOption, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = AddButtonDimens.DialElevation,
        modifier = modifier.testTag(option.testTag),
    ) {
        Row(
            modifier =
            Modifier
                .heightIn(min = AddButtonDimens.DialOptionHeight)
                .padding(start = AddButtonDimens.DialOptionStart, end = AddButtonDimens.DialOptionEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AddButtonDimens.DialIconGap),
        ) {
            Icon(imageVector = option.icon, contentDescription = null)
            Text(text = stringResource(option.label), style = MaterialTheme.typography.titleMedium)
        }
    }
}
