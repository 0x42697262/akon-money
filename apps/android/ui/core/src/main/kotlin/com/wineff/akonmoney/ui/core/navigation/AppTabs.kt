package com.wineff.akonmoney.ui.core.navigation

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons

data class AppTab(
    val route: Route,
    @StringRes val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val testTag: String,
    val showsAddButton: Boolean,
)

object AppTabs {
    val all: List<AppTab> =
        listOf(
            AppTab(Route.Home, R.string.nav_home, AkonIcons.Home, AkonIcons.HomeFilled, TestTags.NAV_HOME, true),
            AppTab(
                Route.History,
                R.string.nav_history,
                AkonIcons.History,
                AkonIcons.History,
                TestTags.NAV_HISTORY,
                true,
            ),
            AppTab(
                Route.Insights,
                R.string.nav_insights,
                AkonIcons.Insights,
                AkonIcons.Insights,
                TestTags.NAV_INSIGHTS,
                false,
            ),
            AppTab(Route.More, R.string.nav_more, AkonIcons.MoreHoriz, AkonIcons.MoreHoriz, TestTags.NAV_MORE, false),
        )

    fun of(route: Route): AppTab = all.firstOrNull { it.route == route } ?: all.first()

    fun showsAddButton(route: Route): Boolean = all.any { it.route == route && it.showsAddButton }
}
