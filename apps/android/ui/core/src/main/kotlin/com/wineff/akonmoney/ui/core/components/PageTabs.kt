package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.padding
import kotlinx.coroutines.launch

private val PageTabHorizontalPadding = 12.dp
private val PageTabVerticalPadding = 6.dp
private val PageTabSpacing = 4.dp

@Composable
fun PageTabs(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = MaterialTheme.padding.medium),
) {
    Row(
        modifier =
        modifier
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(PageTabSpacing),
    ) {
        titles.forEachIndexed { index, title ->
            PageTab(title = title, selected = index == selectedIndex, onClick = { onSelect(index) })
        }
    }
}

@Composable
fun PageTabs(titles: List<String>, pagerState: PagerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    PageTabs(
        titles = titles,
        selectedIndex = pagerState.currentPage,
        onSelect = { scope.launch { pagerState.animateScrollToPage(it) } },
        modifier = modifier,
    )
}

@Composable
private fun PageTab(title: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        selected = selected,
        modifier = Modifier.semantics { role = Role.Tab },
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor =
        if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = title,
            modifier = Modifier.padding(horizontal = PageTabHorizontalPadding, vertical = PageTabVerticalPadding),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@PreviewLightDark
@Composable
private fun PageTabsPreview() {
    AkonTheme {
        Surface {
            PageTabs(
                titles =
                listOf(
                    stringResource(R.string.sample_page_pace),
                    stringResource(R.string.sample_page_breakdown),
                    stringResource(R.string.sample_page_calendar),
                ),
                selectedIndex = 1,
                onSelect = {},
            )
        }
    }
}
