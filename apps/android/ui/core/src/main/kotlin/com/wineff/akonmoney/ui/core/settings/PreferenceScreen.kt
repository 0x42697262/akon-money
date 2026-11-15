// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader

private val GroupSpacing = 12.dp

@Composable
fun PreferenceScreen(
    items: List<Preference>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    LazyColumn(
        modifier = modifier,
        state = rememberLazyListState(),
        contentPadding = contentPadding,
    ) {
        items.forEachIndexed { index, preference ->
            when (preference) {
                is Preference.PreferenceGroup -> {
                    if (preference.visible) {
                        item { PreferenceGroupHeader(title = preference.title) }
                        items(preference.preferenceItems) { item -> PreferenceItem(item = item) }
                        if (index < items.lastIndex) {
                            item { Spacer(modifier = Modifier.height(GroupSpacing)) }
                        }
                    }
                }

                is Preference.PreferenceItem -> item { PreferenceItem(item = preference) }
            }
        }
    }
}
