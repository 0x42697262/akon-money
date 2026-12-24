package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.DropdownMenu
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.NameAmountRow
import com.wineff.akonmoney.ui.feature.insights.R

private val StickyShape = RoundedCornerShape(16.dp)
private val BarShape = RoundedCornerShape(3.dp)
private val BarHeight = 6.dp
private val RowAvatar = 36.dp
private val RowGlyph = 20.dp
private val DirtyDot = 8.dp
private val TitleMinSize = 14.sp
private val GhostStroke = 1.dp
private const val GHOST_ALPHA = 0.55f
private const val TRACK_ALPHA = 0.35f
private const val NAME_SHARE = 0.3f
private const val WHAT_IF_ANIMATION = "whatIf"
private const val BAR_ANIMATION = "bar"
private const val GHOST_ANIMATION = "ghost"

@Composable
internal fun EditorPage(state: ScenariosState, actions: ScenariosActions, snackbarHostState: SnackbarHostState?) {
    val editor = lastShown(state.editor)
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                titleContent = { editor?.let { EditorTitle(it, actions.onRename) } },
                navigateUp = actions.onBack,
                actions = { if (editor != null) EditorActions(editor, actions) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (editor == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(
                top = padding.calculateTopPadding(),
            ).testTag(TestTags.SCENARIOS_EDITOR),
        ) {
            StickyBar(editor, compact = state.sheet != null, onDetails = actions.onDetails)
            Box(modifier = Modifier.weight(1f)) {
                EditorRows(editor, actions.onOpenTag)
                TagPanel((state.sheet as? ScenarioSheet.TagChange)?.ui, actions)
            }
        }
    }
}

@Composable
private fun EditorTitle(editor: EditorUi, onRename: () -> Unit) {
    Row(
        modifier = Modifier.clickable(onClick = onRename).testTag(TestTags.SCENARIOS_NAME),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(
            editor.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(
                minFontSize = TitleMinSize,
                maxFontSize = MaterialTheme.typography.titleLarge.fontSize,
            ),
            modifier = Modifier.weight(1f, fill = false),
        )
        if (editor.dirty) {
            val unsaved = stringResource(R.string.scenarios_unsaved)
            Box(
                modifier =
                Modifier
                    .size(DirtyDot)
                    .background(scenarioWarn(), CircleShape)
                    .semantics { contentDescription = unsaved }
                    .testTag(TestTags.SCENARIOS_DIRTY),
            )
        }
    }
}

@Composable
private fun EditorActions(editor: EditorUi, actions: ScenariosActions) {
    TextButton(onClick = actions.onSave, enabled = editor.dirty, modifier = Modifier.testTag(TestTags.SCENARIOS_SAVE)) {
        Text(stringResource(R.string.scenarios_save))
    }
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(TestTags.SCENARIOS_MENU)) {
            Icon(AkonIcons.MoreVert, contentDescription = stringResource(R.string.scenarios_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.scenarios_add_suggestions)) },
                leadingIcon = { Icon(InsightIcons.Bolt, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onAddSuggestions()
                },
                modifier = Modifier.testTag(TestTags.SCENARIOS_ADD_SUGGESTIONS),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.scenarios_add_solver)) },
                leadingIcon = { Icon(AkonIcons.Savings, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onAddSolver()
                },
                modifier = Modifier.testTag(TestTags.SCENARIOS_ADD_SOLVER),
            )
        }
    }
}

@Composable
internal fun <T : Any> lastShown(value: T?): T? {
    val holder = remember { LastShown<T>() }
    if (value != null) holder.value = value
    return value ?: holder.value
}

private class LastShown<T : Any> {
    var value: T? = null
}

@Composable
internal fun tweened(target: Long): Long {
    val animatable = remember { Animatable(target.toFloat()) }
    LaunchedEffect(target) { animatable.animateTo(target.toFloat(), tween(ScenariosConstants.TWEEN_MILLIS)) }
    return if (animatable.isRunning) animatable.value.toLong() else target
}

@Composable
private fun StickyBar(editor: EditorUi, compact: Boolean, onDetails: () -> Unit) {
    Surface(
        onClick = onDetails,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.SCENARIOS_STICKY),
        shape = StickyShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StickyHeadline(editor, Modifier.weight(1f))
                Icon(AkonIcons.ChevronRight, contentDescription = stringResource(R.string.scenarios_sticky_open))
            }
            AnimatedVisibility(visible = !compact) {
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                    WhatIfBar(editor.whatIfFraction)
                    val whatIf = money(tweened(editor.scenarioYearMinor), editor.format)
                    NameAmountRow(
                        name = { HintText(stringResource(R.string.scenarios_sticky_whatif, whatIf)) },
                        amount = { HintText(stringResource(R.string.scenarios_sticky_now, editor.baselineYear)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StickyHeadline(editor: EditorUi, modifier: Modifier) {
    if (!editor.hasChanges) {
        Text(
            stringResource(R.string.scenarios_sticky_none),
            modifier = modifier,
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    val year = money(tweened(editor.savingsYearMinor), editor.format)
    val month = money(tweened(editor.savingsMonthMinor), editor.format)
    Text(
        highlighted(stringResource(R.string.scenarios_sticky, year, month), year),
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun highlighted(text: String, part: String) = buildAnnotatedString {
    val start = text.indexOf(part)
    val good = scenarioGood()
    if (start < 0) {
        append(text)
    } else {
        append(text.substring(0, start))
        withStyle(SpanStyle(color = good, fontWeight = FontWeight.SemiBold)) { append(part) }
        append(text.substring(start + part.length))
    }
}

@Composable
private fun WhatIfBar(fraction: Float) {
    val width by animateFloatAsState(
        fraction.coerceIn(0f, 1f),
        tween(ScenariosConstants.BAR_MILLIS),
        label = WHAT_IF_ANIMATION,
    )
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(BarHeight)
            .background(MaterialTheme.colorScheme.outlineVariant, BarShape),
    ) {
        Box(Modifier.fillMaxWidth(width).height(BarHeight).background(MaterialTheme.colorScheme.primary, BarShape))
    }
}

@Composable
private fun EditorRows(editor: EditorUi, onOpenTag: (String) -> Unit) {
    val othersLabel = if (editor.changed.isEmpty()) R.string.scenarios_your_tags else R.string.scenarios_other_tags
    val entries =
        buildList {
            if (editor.changed.isNotEmpty()) add(EditorEntry.Label(KEY_CHANGED, R.string.scenarios_changed))
            editor.changed.forEach { add(EditorEntry.Row(it)) }
            add(EditorEntry.Label(KEY_OTHERS, othersLabel))
            editor.others.forEach { add(EditorEntry.Row(it)) }
        }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = MaterialTheme.padding.large),
    ) {
        items(entries, key = EditorEntry::key, contentType = { it::class }) { entry ->
            when (entry) {
                is EditorEntry.Label -> SectionLabel(stringResource(entry.text), Modifier.animateItem())
                is EditorEntry.Row -> TagRow(entry.row, onOpenTag, Modifier.animateItem())
            }
        }
    }
}

private sealed interface EditorEntry {
    val key: Any

    data class Label(override val key: Int, @StringRes val text: Int) : EditorEntry

    data class Row(val row: TagRowUi) : EditorEntry {
        override val key: Any get() = RowKey(row.name)
    }
}

@Composable
private fun TagRow(row: TagRowUi, onOpenTag: (String) -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().clickable {
            onOpenTag(row.name)
        }.testTag(TestTags.SCENARIOS_TAG_PREFIX + row.name),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = MaterialTheme.padding.medium,
                vertical = MaterialTheme.padding.small,
            ),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TagAvatar(row.tag.color(), row.tag.glyph(), size = RowAvatar, iconSize = RowGlyph)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            ) {
                TagRowHeader(row)
                TagBars(row)
                TagRowWords(row)
            }
        }
        HorizontalDivider(modifier = Modifier.padding(start = MaterialTheme.padding.medium * 2 + RowAvatar))
    }
}

@Composable
private fun TagRowHeader(row: TagRowUi) {
    SideOrStack(
        nameShare = NAME_SHARE,
        name = {
            Text(
                row.name,
                modifier = Modifier.padding(end = MaterialTheme.padding.small),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        amount = { TagRowAmount(row) },
    )
}

@Composable
private fun TagRowAmount(row: TagRowUi) {
    val next = row.next
    val text =
        if (next == null) {
            stringResource(R.string.scenarios_per_month, row.now)
        } else {
            stringResource(R.string.scenarios_per_month_change, row.now, next)
        }
    val styled =
        buildAnnotatedString {
            val start = if (next == null) -1 else text.lastIndexOf(next)
            if (start < 0) {
                append(text)
            } else {
                append(text.substring(0, start))
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(next.orEmpty()) }
                append(text.substring(start + next.orEmpty().length))
            }
        }
    Text(styled, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun TagBars(row: TagRowUi) {
    val color = row.tag.color()
    val next by animateFloatAsState(
        row.nextFraction.coerceIn(0f, 1f),
        tween(ScenariosConstants.BAR_MILLIS),
        label = BAR_ANIMATION,
    )
    val ghost by animateFloatAsState(
        if (row.words !=
            null
        ) {
            1f
        } else {
            0f
        },
        tween(ScenariosConstants.BAR_MILLIS),
        label = GHOST_ANIMATION,
    )
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(BarHeight)) {
        val full = maxWidth
        Box(
            modifier =
            Modifier
                .width(full * row.nowFraction.coerceIn(0f, 1f))
                .height(BarHeight)
                .border(GhostStroke, color.copy(alpha = GHOST_ALPHA * ghost), BarShape)
                .background(color.copy(alpha = TRACK_ALPHA * ghost * GHOST_ALPHA), BarShape),
        )
        Box(Modifier.width(full * next).height(BarHeight).background(color, BarShape))
    }
}

@Composable
private fun TagRowWords(row: TagRowUi) {
    val words = row.words ?: return
    NameAmountRow(
        name = { HintText(changeText(words), Modifier.padding(end = MaterialTheme.padding.small)) },
        amount = { HintText(row.savings?.let { stringResource(R.string.scenarios_row_saves, it) }.orEmpty()) },
    )
    if (row.noSpending) {
        Text(
            stringResource(R.string.scenarios_no_spending),
            style = MaterialTheme.typography.bodySmall,
            color = scenarioWarn(),
        )
    }
}

private const val KEY_CHANGED = 0
private const val KEY_OTHERS = 1
