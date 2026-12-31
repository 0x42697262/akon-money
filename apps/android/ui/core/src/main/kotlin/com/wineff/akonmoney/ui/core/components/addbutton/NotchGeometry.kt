package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

object NotchGeometry {
    fun centerAboveBar(tabsWidth: Dp, tabCount: Int): Dp {
        val spacing = AddButtonDimens.TabSpacing
        val pillRadius = AddButtonDimens.IndicatorHeight / 2
        val count = tabCount.coerceAtLeast(1)
        val itemWidth = (tabsWidth - spacing * (count - 1)) / count
        val arcOffset = itemWidth / 2 + spacing / 2 - (AddButtonDimens.IndicatorWidth / 2 - pillRadius)
        val reach = pillRadius + AddButtonDimens.NotchRadius + AddButtonDimens.PillClearance
        val rise = sqrt((reach.value * reach.value - arcOffset.value * arcOffset.value).coerceAtLeast(0f)).dp
        return maxOf(AddButtonDimens.CenterAboveBar, rise - AddButtonDimens.IndicatorTop - pillRadius)
    }
}
