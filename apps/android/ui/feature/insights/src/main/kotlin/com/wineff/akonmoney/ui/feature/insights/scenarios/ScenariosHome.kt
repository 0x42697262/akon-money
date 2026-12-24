package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.DropdownMenu
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.R

private val CardShape = RoundedCornerShape(16.dp)
private val ChipShape = RoundedCornerShape(12.dp)
private val ChipAvatar = 20.dp
private val ChipGlyph = 12.dp
private val ListBottom = 24.dp
private val CardGap = 10.dp

@Composable
internal fun HomePage(state: ScenariosState, actions: ScenariosActions, snackbarHostState: SnackbarHostState?) {
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.scenarios_title),
                navigateUp = actions.onBack,
                actions = {
                    IconButton(
                        onClick = actions.onAdjust,
                        enabled = state.empty == null,
                        modifier = Modifier.testTag(TestTags.SCENARIOS_SETTINGS),
                    ) {
                        Icon(AkonIcons.Settings, contentDescription = stringResource(R.string.scenarios_adjust_title))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val home = state.home
        val empty = state.empty
        when {
            empty != null -> EmptyHome(empty, Modifier.padding(padding))

            home != null -> HomeList(
                home,
                actions,
                PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
            )
        }
    }
}

@Composable
private fun EmptyHome(empty: ScenariosEmpty, modifier: Modifier) {
    val spending = empty == ScenariosEmpty.NoSpending
    EmptyScreen(
        title = stringResource(if (spending) R.string.scenarios_empty_title else R.string.scenarios_month_title),
        modifier = modifier.fillMaxSize().testTag(TestTags.SCENARIOS_EMPTY),
        message = stringResource(if (spending) R.string.scenarios_empty_body else R.string.scenarios_month_body),
        icon = InsightIcons.Tune,
    )
}

@Composable
private fun HomeList(home: HomeUi, actions: ScenariosActions, contentPadding: PaddingValues) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TestTags.SCENARIOS_HOME),
        contentPadding = contentPadding,
    ) {
        item(key = KEY_CONTEXT) { Context(home.yearly, canCreate = home.unreadable == null) }
        item(key = KEY_NEW) { NewButton(actions.onNew, enabled = home.unreadable == null) }
        item(key = KEY_LABEL) { SectionLabel(stringResource(R.string.scenarios_yours)) }
        val unreadable = home.unreadable
        when {
            unreadable != null -> item(key = KEY_UNREADABLE) { Unreadable(errorMessage(unreadable), actions.onRetry) }

            home.cards.isEmpty() -> item(key = KEY_NONE) { None() }

            else ->
                itemsIndexed(home.cards, key = { _, card -> card.key }) { index, card ->
                    SavedCard(card, index, actions, Modifier.animateItem())
                }
        }
    }
}

@Composable
private fun Context(yearly: String, canCreate: Boolean) {
    val template =
        stringResource(if (canCreate) R.string.scenarios_context else R.string.scenarios_context_unreadable, yearly)
    val start = template.indexOf(yearly)
    val text =
        buildAnnotatedString {
            append(template)
            if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, start + yearly.length)
        }
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NewButton(onNew: () -> Unit, enabled: Boolean) {
    FilledTonalButton(
        enabled = enabled,
        onClick = onNew,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.SCENARIOS_NEW),
    ) {
        Icon(AkonIcons.Add, contentDescription = null)
        Text(stringResource(R.string.scenarios_new), modifier = Modifier.padding(start = MaterialTheme.padding.small))
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier =
        modifier.padding(
            start = MaterialTheme.padding.medium,
            end = MaterialTheme.padding.medium,
            top = MaterialTheme.padding.large,
            bottom = MaterialTheme.padding.small,
        ),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun None() {
    HintText(
        stringResource(R.string.scenarios_none_saved),
        Modifier.padding(horizontal = MaterialTheme.padding.medium),
    )
}

@Composable
private fun Unreadable(message: String, onRetry: () -> Unit) {
    Surface(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .testTag(TestTags.SCENARIOS_UNREADABLE),
        shape = CardShape,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Icon(AkonIcons.Error, contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.scenarios_unreadable_new), style = MaterialTheme.typography.bodyMedium)
                TextButton(
                    onClick = onRetry,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                    modifier = Modifier.testTag(TestTags.SCENARIOS_RETRY),
                ) {
                    Text(stringResource(R.string.scenarios_retry))
                }
            }
        }
    }
}

@Composable
private fun SavedCard(card: CardUi, index: Int, actions: ScenariosActions, modifier: Modifier) {
    Surface(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = CardGap / 2)
            .testTag(TestTags.SCENARIOS_CARD_PREFIX + index),
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = { actions.onOpenSaved(index) },
    ) {
        Column(
            modifier = Modifier.padding(start = MaterialTheme.padding.medium, bottom = MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = card.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                CardMenu(card, index, actions)
            }
            Saves(card.savings)
            CardTags(card, Modifier.padding(end = MaterialTheme.padding.medium, top = MaterialTheme.padding.extraSmall))
        }
    }
}

@Composable
private fun Saves(savings: String) {
    val template = stringResource(R.string.scenarios_card_saves, savings)
    val start = template.indexOf(savings)
    val good = scenarioGood()
    val text =
        buildAnnotatedString {
            if (start < 0) {
                append(template)
            } else {
                append(template.substring(0, start))
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = good)) { append(savings) }
                append(template.substring(start + savings.length))
            }
        }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun CardMenu(card: CardUi, index: Int, actions: ScenariosActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = {
            open = true
        }, modifier = Modifier.testTag(TestTags.SCENARIOS_CARD_MENU_PREFIX + index)) {
            Icon(AkonIcons.MoreVert, contentDescription = stringResource(R.string.scenarios_card_menu, card.name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.scenarios_rename)) },
                leadingIcon = { Icon(AkonIcons.Edit, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onRenameSaved(index)
                },
                modifier = Modifier.testTag(TestTags.SCENARIOS_RENAME),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.scenarios_delete)) },
                leadingIcon = { Icon(AkonIcons.Delete, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onDeleteSaved(index)
                },
                modifier = Modifier.testTag(TestTags.SCENARIOS_DELETE),
            )
        }
    }
}

@Composable
private fun CardTags(card: CardUi, modifier: Modifier) {
    if (card.tags.isEmpty()) {
        HintText(stringResource(R.string.scenarios_card_no_changes), modifier)
        return
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        card.tags.forEach { tag ->
            Surface(shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Row(
                    modifier = Modifier.padding(
                        start = MaterialTheme.padding.extraSmall,
                        end = MaterialTheme.padding.small,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    TagAvatar(tag.color(), tag.glyph(), size = ChipAvatar, iconSize = ChipGlyph)
                    Text(
                        tag.name,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (card.more > 0) {
            Surface(shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(
                    stringResource(R.string.scenarios_card_more, card.more),
                    modifier = Modifier.padding(horizontal = MaterialTheme.padding.small),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private const val KEY_CONTEXT = "context"
private const val KEY_NEW = "new"
private const val KEY_LABEL = "label"
private const val KEY_UNREADABLE = "unreadable"
private const val KEY_NONE = "none"
