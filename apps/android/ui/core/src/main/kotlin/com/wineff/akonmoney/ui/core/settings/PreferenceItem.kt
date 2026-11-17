// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.settings.widget.ChevronWidget
import com.wineff.akonmoney.ui.core.settings.widget.InfoWidget
import com.wineff.akonmoney.ui.core.settings.widget.ListPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.SwitchPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget

private val DefaultPreferenceMinHeight = 56.dp

val LocalPreferenceMinHeight = compositionLocalOf(structuralEqualityPolicy()) { DefaultPreferenceMinHeight }

@Composable
fun PreferenceItem(item: Preference.PreferenceItem) {
    AnimatedVisibility(
        visible = item.visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        when (item) {
            is Preference.PreferenceItem.SwitchPreference ->
                SwitchPreferenceWidget(
                    title = item.title,
                    subtitle = item.subtitle,
                    icon = item.icon,
                    checked = item.checked,
                    enabled = item.enabled,
                    onCheckedChanged = item.onCheckedChange,
                )

            is Preference.PreferenceItem.ListPreference<*> -> ListItem(item)

            is Preference.PreferenceItem.TextPreference ->
                TextPreferenceWidget(
                    title = item.title,
                    subtitle = item.subtitle,
                    icon = item.icon,
                    enabled = item.enabled,
                    widget = item.widget ?: chevronOrNull(item.showChevron),
                    onPreferenceClick = item.onClick,
                )

            is Preference.PreferenceItem.InfoPreference -> InfoWidget(text = item.title)

            is Preference.PreferenceItem.CustomPreference -> item.content()
        }
    }
}

private val ChevronTrailing: @Composable () -> Unit = { ChevronWidget() }

private fun chevronOrNull(show: Boolean): (@Composable () -> Unit)? = if (show) ChevronTrailing else null

@Composable
private fun <T> ListItem(item: Preference.PreferenceItem.ListPreference<T>) {
    ListPreferenceWidget(
        value = item.value,
        title = item.title,
        subtitle = item.subtitle,
        icon = item.icon,
        entries = item.entries,
        onValueChange = item.onValueChange,
        entrySummaries = item.entrySummaries,
    )
}
