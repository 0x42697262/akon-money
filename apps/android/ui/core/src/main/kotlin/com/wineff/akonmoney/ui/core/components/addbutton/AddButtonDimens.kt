package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object AddButtonDimens {
    val Size: Dp = 56.dp
    val Raise: Dp = 37.dp
    val ClearZone: Dp = 6.dp
    val NotchRadius: Dp = Size / 2 + ClearZone
    val CenterAboveBar: Dp = Raise - Size / 2
    val ContentGap: Dp = 8.dp
    val ContentClearance: Dp = Raise + ClearZone + ContentGap
    val DialGap: Dp = 16.dp
    val DialSpacing: Dp = 12.dp
    val DialOptionHeight: Dp = 56.dp
    val DialOptionStart: Dp = 16.dp
    val DialOptionEnd: Dp = 22.dp
    val DialIconGap: Dp = 10.dp
    val DialElevation: Dp = 3.dp
    val TabSpacing: Dp = 8.dp
    val IndicatorWidth: Dp = 56.dp
    val IndicatorHeight: Dp = 32.dp
    val IndicatorTop: Dp = 12.dp
    val PillClearance: Dp = 4.dp
}

object AddButtonMotion {
    const val NOTCH_MILLIS = 220
    const val ICON_MILLIS = 250
    const val SCRIM_MILLIS = 200
    const val DIAL_MILLIS = 260
    const val DIAL_STAGGER_MILLIS = 40
    const val BUTTON_MILLIS = 180
    const val QUARTER_TURN_DEGREES = 90f
    const val HIDDEN_SCALE = 0.6f
    const val SCRIM_ALPHA = 0.32f
    const val ICON_LABEL = "addButtonIcon"
    const val NOTCH_LABEL = "barNotch"
}
