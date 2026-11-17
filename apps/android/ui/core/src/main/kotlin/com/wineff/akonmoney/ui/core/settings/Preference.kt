// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Preference {
    abstract val title: String
    abstract val visible: Boolean

    sealed class PreferenceItem : Preference() {
        abstract val subtitle: String?
        abstract val icon: ImageVector?

        data class TextPreference(
            override val title: String,
            override val subtitle: String? = null,
            override val icon: ImageVector? = null,
            override val visible: Boolean = true,
            val enabled: Boolean = true,
            val showChevron: Boolean = false,
            val widget: @Composable (() -> Unit)? = null,
            val onClick: (() -> Unit)? = null,
        ) : PreferenceItem()

        data class SwitchPreference(
            override val title: String,
            val checked: Boolean,
            val onCheckedChange: (Boolean) -> Unit,
            override val subtitle: String? = null,
            override val icon: ImageVector? = null,
            override val visible: Boolean = true,
            val enabled: Boolean = true,
        ) : PreferenceItem()

        data class ListPreference<T>(
            override val title: String,
            val value: T,
            val entries: Map<T, String>,
            val onValueChange: (T) -> Unit,
            val entrySummaries: Map<T, String> = emptyMap(),
            override val subtitle: String? = entries[value],
            override val icon: ImageVector? = null,
            override val visible: Boolean = true,
        ) : PreferenceItem()

        data class InfoPreference(override val title: String) : PreferenceItem() {
            override val visible: Boolean = true
            override val subtitle: String? = null
            override val icon: ImageVector? = null
        }

        data class CustomPreference(
            override val title: String,
            override val visible: Boolean = true,
            val content: @Composable () -> Unit,
        ) : PreferenceItem() {
            override val subtitle: String? = null
            override val icon: ImageVector? = null
        }
    }

    data class PreferenceGroup(
        override val title: String,
        val preferenceItems: List<PreferenceItem>,
        override val visible: Boolean = true,
    ) : Preference()
}
