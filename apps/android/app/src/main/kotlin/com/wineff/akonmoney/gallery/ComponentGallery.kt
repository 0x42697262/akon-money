package com.wineff.akonmoney.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.R
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.AppBarActions
import com.wineff.akonmoney.ui.core.components.AppBarTitle
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.FastScrollLazyColumn
import com.wineff.akonmoney.ui.core.components.PaceCard
import com.wineff.akonmoney.ui.core.components.PaceTrend
import com.wineff.akonmoney.ui.core.components.PageTabs
import com.wineff.akonmoney.ui.core.components.SampleColors
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.SearchToolbar
import com.wineff.akonmoney.ui.core.components.TagGlyph
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.DayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.SwitchPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.ThemeChoice
import com.wineff.akonmoney.ui.core.settings.widget.ThemeModePreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.ThemePresetPreferenceWidget
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import com.wineff.akonmoney.ui.core.R as CoreR

private val Peso = CurrencyFormat(symbol = "₱", exponent = 2)
private val EmptyScreenHeight = 360.dp
private val PaceCardPadding = 16.dp
private val PageTabsBottomPadding = 8.dp
private const val LUNCH_MINOR = 18_900L
private const val GRAB_MINOR = 24_500L
private const val COFFEE_MINOR = 8_600L
private const val TODAY_MINOR = 52_000L
private const val MARKET_MINOR = 112_875L
private const val SAVINGS_MINOR = 500_000L
private const val YESTERDAY_MINOR = 112_875L
private const val PACE_PROGRESS = 0.47f
private const val PACE_TICK = 0.43f

@Composable
fun ComponentGallery() {
    var themeMode by rememberSaveable { mutableStateOf(ThemeMode.System) }
    var choice by remember { mutableStateOf<ThemeChoice>(ThemeChoice.Preset(ThemePreset.Default)) }
    var pureBlack by rememberSaveable { mutableStateOf(false) }
    AkonTheme(
        themeMode = themeMode,
        preset = (choice as? ThemeChoice.Preset)?.preset ?: ThemePreset.Default,
        pureBlack = pureBlack,
        dynamicColor = choice == ThemeChoice.Dynamic,
    ) {
        GalleryScaffold {
            item { GalleryPages() }
            item {
                GalleryPaceCard()
            }
            sampleExpenses()
            item { PreferenceGroupHeader(title = stringResource(R.string.gallery_section_theme)) }
            item { ThemeModePreferenceWidget(value = themeMode, onItemClick = { themeMode = it }) }
            item {
                ThemePresetPreferenceWidget(
                    selected = choice,
                    themeMode = themeMode,
                    pureBlack = pureBlack,
                    onSelect = { choice = it },
                )
            }
            item {
                SwitchPreferenceWidget(
                    title = stringResource(R.string.gallery_pure_black),
                    checked = pureBlack,
                    onCheckedChanged = { pureBlack = it },
                )
            }
            item { PreferenceGroupHeader(title = stringResource(R.string.gallery_section_empty)) }
            item { GalleryEmptyScreen() }
        }
    }
}

@Composable
private fun GalleryScaffold(content: LazyListScope.() -> Unit) {
    var searchQuery by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = { scrollBehavior ->
            SearchToolbar(
                searchQuery = searchQuery,
                onChangeSearchQuery = { searchQuery = it },
                titleContent = { AppBarTitle(stringResource(R.string.gallery_title)) },
                actions = {
                    AppBarActions(
                        listOf(
                            AppBar.Action(
                                title = stringResource(R.string.gallery_filter),
                                icon = AkonIcons.FilterList,
                                onClick = {},
                            ),
                            AppBar.OverflowAction(title = stringResource(R.string.gallery_about), onClick = {}),
                        ),
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.gallery_add)) },
                icon = { Icon(AkonIcons.Add, contentDescription = null) },
                onClick = {},
            )
        },
    ) { padding ->
        FastScrollLazyColumn(contentPadding = padding, content = content)
    }
}

@Composable
private fun GalleryPages() {
    var page by rememberSaveable { mutableIntStateOf(0) }
    PageTabs(
        titles =
        listOf(
            stringResource(CoreR.string.sample_page_pace),
            stringResource(CoreR.string.sample_page_breakdown),
            stringResource(CoreR.string.sample_page_calendar),
        ),
        selectedIndex = page,
        onSelect = { page = it },
        modifier = Modifier.padding(bottom = PageTabsBottomPadding),
    )
}

@Composable
private fun GalleryPaceCard() {
    PaceCard(
        title = stringResource(CoreR.string.sample_pace_title),
        amount = stringResource(CoreR.string.sample_pace_amount),
        change = stringResource(CoreR.string.sample_pace_change),
        changeSuffix = stringResource(CoreR.string.sample_pace_change_suffix),
        trend = PaceTrend.Up,
        progress = PACE_PROGRESS,
        tick = PACE_TICK,
        footerStart = stringResource(CoreR.string.sample_pace_footer_start),
        footerEnd = stringResource(CoreR.string.sample_pace_footer_end),
        modifier = Modifier.fillMaxWidth().padding(horizontal = PaceCardPadding),
        onClick = {},
    )
}

private fun LazyListScope.sampleExpenses() {
    item { DayHeader(label = dayLabelText(DayLabel.Today), total = formatMoney(TODAY_MINOR, Peso)) }
    item {
        ExpenseRow(
            title = stringResource(CoreR.string.sample_expense_lunch),
            subtitle = stringResource(CoreR.string.sample_expense_lunch_meta),
            amount = formatMoney(LUNCH_MINOR, Peso),
            avatarColor = SampleColors.food,
            icon = TagGlyph.Vector(AkonIcons.Restaurant),
            onClick = {},
        )
    }
    item {
        ExpenseRow(
            title = stringResource(CoreR.string.sample_expense_grab),
            subtitle = stringResource(CoreR.string.sample_expense_grab_meta),
            amount = formatMoney(GRAB_MINOR, Peso),
            avatarColor = SampleColors.transport,
            icon = TagGlyph.Vector(AkonIcons.DirectionsCar),
            onClick = {},
        )
    }
    item {
        ExpenseRow(
            title = stringResource(CoreR.string.sample_expense_coffee),
            subtitle = stringResource(CoreR.string.sample_expense_coffee_meta),
            amount = formatMoney(COFFEE_MINOR, Peso),
            avatarColor = SampleColors.coffee,
            icon = TagGlyph.Vector(AkonIcons.Coffee),
            onClick = {},
        )
    }
    item { DayHeader(label = dayLabelText(DayLabel.Yesterday), total = formatMoney(YESTERDAY_MINOR, Peso)) }
    item {
        ExpenseRow(
            title = stringResource(CoreR.string.sample_expense_market),
            subtitle = stringResource(CoreR.string.sample_expense_market_meta),
            amount = formatMoney(MARKET_MINOR, Peso),
            avatarColor = SampleColors.grocery,
            icon = TagGlyph.Vector(AkonIcons.ShoppingCart),
            onClick = {},
        )
    }
    item {
        ExpenseRow(
            title = stringResource(CoreR.string.sample_expense_savings),
            subtitle = stringResource(CoreR.string.sample_expense_savings_meta),
            amount = formatMoney(SAVINGS_MINOR, Peso),
            avatarColor = SampleColors.savings,
            icon = TagGlyph.Vector(AkonIcons.Savings),
            muted = true,
            onClick = {},
        )
    }
}

@Composable
private fun GalleryEmptyScreen() {
    Box(modifier = Modifier.fillMaxWidth().height(EmptyScreenHeight)) {
        EmptyScreen(
            title = stringResource(CoreR.string.sample_empty_title),
            message = stringResource(CoreR.string.sample_empty_message),
            icon = AkonIcons.Savings,
            actions =
            listOf(
                EmptyScreenAction(stringResource(CoreR.string.sample_empty_restore), null, primary = true) {},
                EmptyScreenAction(stringResource(CoreR.string.sample_empty_add), AkonIcons.Add) {},
            ),
        )
    }
}

@Preview
@Composable
private fun ComponentGalleryPreview() {
    ComponentGallery()
}
