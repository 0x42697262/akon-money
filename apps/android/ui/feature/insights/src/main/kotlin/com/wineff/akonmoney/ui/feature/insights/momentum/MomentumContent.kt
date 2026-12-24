package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.CardGap
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.PeriodChip
import com.wineff.akonmoney.ui.feature.insights.PeriodRangeDialog
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.periodLabel
import java.time.LocalDate

private val ListBottom = 16.dp
private val SegmentPadding = 16.dp
private val CardCorner = 16.dp
private val RowVertical = 12.dp
private val RowGap = 12.dp
private val AvatarSize = 36.dp
private val AvatarGlyphSize = 20.dp
private val StripHeight = 42.dp
private val StripTop = 6.dp
private val BinLabelWidth = 72.dp
private val RatioTrackWidth = 80.dp
private val LegendGap = 12.dp
private val PillStart = 4.dp
private val PillHorizontal = 8.dp
private val PillVertical = 2.dp
private val NumberWidth = 44.dp
private val CountWidth = 24.dp
private const val KEY_PERIOD = "period"
private const val KEY_VERDICT = "verdict"
private const val KEY_EVENTS_HEADER = "events_header"
private const val KEY_EVENTS_LEGEND = "events_legend"
private const val KEY_EVENT_PREFIX = "event_"
private const val KEY_BINS = "bins"
private const val KEY_CATEGORIES = "categories"

private enum class Segment { Top, Middle, Bottom }

@Composable
fun MomentumContent(state: MomentumState, actions: MomentumActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.momentum_title),
                navigateUp = actions.onBack,
                actions = {
                    IconButton(
                        onClick = actions.onAdjust,
                        enabled = state.load == LoadState.Content,
                        modifier = Modifier.testTag(TestTags.MOMENTUM_SETTINGS),
                    ) {
                        Icon(AkonIcons.Settings, contentDescription = stringResource(R.string.momentum_adjust_title))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        when {
            state.load == LoadState.Loading -> LoadingScreen(Modifier.padding(padding))

            state.load == LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))

            state.empty != null -> EmptyState(state, state.empty, actions, Modifier.padding(padding))

            else ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag(TestTags.MOMENTUM_LIST),
                    contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
                ) { report(state, actions) }
        }
    }
    MomentumDialogs(state, actions)
}

@Composable
private fun Period(state: MomentumState, actions: MomentumActions) {
    PeriodChip(
        label = periodLabel(state.period, state.from, state.to),
        range = state.period.range,
        onRange = actions.onRange,
        chipTestTag = TestTags.MOMENTUM_PERIOD,
        rangeTestTagPrefix = TestTags.MOMENTUM_RANGE_PREFIX,
    )
}

@Composable
private fun EmptyState(state: MomentumState, empty: MomentumEmpty, actions: MomentumActions, modifier: Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        Period(state, actions)
        val period = periodPhrase(state.period.range)
        val allTime = state.period.range == InsightsRange.All
        val spendingTitle =
            if (allTime) R.string.momentum_empty_spending_title_all else R.string.momentum_empty_spending_title
        val spendingBody =
            if (allTime) R.string.momentum_empty_spending_body_all else R.string.momentum_empty_spending_body
        when (empty) {
            MomentumEmpty.NoSpending ->
                EmptyScreen(
                    title = stringResource(spendingTitle),
                    modifier = Modifier.weight(1f).testTag(TestTags.MOMENTUM_EMPTY),
                    message = stringResource(spendingBody),
                    icon = InsightIcons.Speed,
                )

            MomentumEmpty.NoBigPurchases ->
                EmptyScreen(
                    title = stringResource(R.string.momentum_empty_big_title),
                    modifier = Modifier.weight(1f).testTag(TestTags.MOMENTUM_EMPTY),
                    message =
                    when {
                        allTime -> stringResource(R.string.momentum_empty_big_body_all, state.threshold)
                        state.custom -> stringResource(R.string.momentum_empty_big_body_custom, state.threshold, period)
                        else -> stringResource(R.string.momentum_empty_big_body, state.threshold, period)
                    },
                    icon = InsightIcons.Speed,
                    actions =
                    listOf(
                        EmptyScreenAction(
                            title = stringResource(R.string.momentum_adjust),
                            icon = AkonIcons.Settings,
                            primary = true,
                            testTag = TestTags.MOMENTUM_EMPTY_ADJUST,
                            onClick = actions.onAdjust,
                        ),
                    ),
                )
        }
    }
}

private fun LazyListScope.report(state: MomentumState, actions: MomentumActions) {
    item(key = KEY_PERIOD) { Period(state, actions) }
    state.verdict?.let { verdict -> item(key = KEY_VERDICT) { VerdictCard(verdict, state, actions.onAdjust) } }
    item(key = KEY_EVENTS_HEADER) { EventsHeader(state.purchases.size) }
    itemsIndexed(state.purchases, key = { _, purchase -> KEY_EVENT_PREFIX + purchase.id }) { index, purchase ->
        CardSegment(Segment.Middle) {
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EventRow(purchase, state.today, actions.onOpenEvent)
        }
    }
    item(key = KEY_EVENTS_LEGEND) { CardSegment(Segment.Bottom) { EventsLegend(state.windowDays) } }
    if (state.bins.isNotEmpty()) item(key = KEY_BINS) { BinsCard(state.bins, state.windowDays) }
    if (state.categories.isNotEmpty()) item(key = KEY_CATEGORIES) { CategoriesCard(state.categories) }
}

@Composable
private fun CardSegment(segment: Segment, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape: Shape =
        when (segment) {
            Segment.Top -> RoundedCornerShape(topStart = CardCorner, topEnd = CardCorner)
            Segment.Middle -> RectangleShape
            Segment.Bottom -> RoundedCornerShape(bottomStart = CardCorner, bottomEnd = CardCorner)
        }
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(
                start = MaterialTheme.padding.medium,
                end = MaterialTheme.padding.medium,
                top = if (segment == Segment.Top) CardGap / 2 else 0.dp,
                bottom = if (segment == Segment.Bottom) CardGap / 2 else 0.dp,
            ).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(
                start = SegmentPadding,
                end = SegmentPadding,
                top = if (segment == Segment.Top) SegmentPadding else 0.dp,
                bottom = if (segment == Segment.Bottom) SegmentPadding else 0.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        content = content,
    )
}

@Composable
private fun VerdictCard(verdict: VerdictUi, state: MomentumState, onAdjust: () -> Unit) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.MOMENTUM_VERDICT),
        title = stringResource(R.string.momentum_label),
        trailing = {
            TonePill(stringResource(verdictPill(verdict.verdict)), verdictTone(verdict))
        },
    ) {
        Text(text = stringResource(verdictHeadline(verdict.verdict)), style = MaterialTheme.typography.headlineSmall)
        if (verdict.verdict != MomentumVerdict.NotEnough) {
            VerdictRatio(verdict)
        } else {
            HintText(
                if (state.period.range == InsightsRange.All) {
                    pluralStringResource(
                        R.plurals.momentum_not_enough_body_all,
                        verdict.counted,
                        verdict.needed,
                        verdict.windowDays,
                        verdict.counted,
                    )
                } else {
                    pluralStringResource(
                        R.plurals.momentum_not_enough_body,
                        verdict.counted,
                        verdict.needed,
                        verdict.windowDays,
                        verdict.counted,
                        periodPhrase(state.period.range),
                    )
                },
            )
        }
        if (verdict.stillCounting > 0) {
            HintText(
                pluralStringResource(
                    R.plurals.momentum_still_counting,
                    verdict.stillCounting,
                    verdict.stillCounting,
                    verdict.windowDays,
                ),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ThresholdLine(verdict, onAdjust)
    }
}

@Composable
private fun VerdictRatio(verdict: VerdictUi) {
    FlowRow(
        verticalArrangement = Arrangement.Center,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        itemVerticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = stringResource(R.string.momentum_ratio, verdict.ratio),
            style = MaterialTheme.typography.displaySmall,
        )
        HintText(stringResource(R.string.momentum_ratio_caption))
    }
    Gauge(verdict)
    HintText(basedOnText(verdict))
}

@Composable
private fun ThresholdLine(verdict: VerdictUi, onAdjust: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            modifier = Modifier.weight(1f, fill = false),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.momentum_line, verdict.threshold),
                style = MaterialTheme.typography.bodyMedium,
            )
            HintText(howText(verdict))
        }
        TextButton(onClick = onAdjust, modifier = Modifier.testTag(TestTags.MOMENTUM_ADJUST_LINK)) {
            Text(text = stringResource(R.string.momentum_adjust))
        }
    }
}

private fun verdictTone(verdict: VerdictUi): RatioTone = when (verdict.verdict) {
    MomentumVerdict.Busier -> RatioTone.Warm
    MomentumVerdict.Quieter -> RatioTone.Cool
    else -> RatioTone.Neutral
}

@Composable
private fun EventsHeader(count: Int) {
    CardSegment(Segment.Top, Modifier.testTag(TestTags.MOMENTUM_EVENTS)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.momentum_purchases_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Pill(
                text = count.toString(),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        HintText(stringResource(R.string.momentum_purchases_hint))
    }
}

@Composable
internal fun RatioPill(purchase: PurchaseUi, exact: Boolean = false) {
    if (purchase.stillCounting) {
        TonePill(countingPillText(purchase), RatioTone.Neutral)
    } else {
        TonePill(ratioPillText(if (exact) purchase.ratioExact else purchase.ratio, purchase.tone), purchase.tone)
    }
}

@Composable
internal fun TonePill(text: String, tone: RatioTone, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(start = PillStart),
        shape = MaterialTheme.shapes.extraLarge,
        color = toneBackground(tone),
        contentColor = toneColor(tone),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = PillHorizontal, vertical = PillVertical),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun PurchaseAvatar(purchase: PurchaseUi) {
    val color = purchase.tag.color()
    TagAvatar(
        color = color,
        icon = purchase.tag.glyph(),
        size = AvatarSize,
        iconSize = AvatarGlyphSize,
        tint = pillTextColor(color).color(),
    )
}

@Composable
private fun EventRow(purchase: PurchaseUi, today: LocalDate?, onOpen: (Long) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(purchase.id) }
            .padding(vertical = RowVertical)
            .testTag(TestTags.MOMENTUM_EVENT_PREFIX + purchase.id),
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        PurchaseAvatar(purchase)
        Column(modifier = Modifier.weight(1f)) {
            NameEndRow(
                name = {
                    Text(
                        text = purchase.tag.name,
                        modifier = Modifier.padding(end = MaterialTheme.padding.small),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                end = { AmountText(text = purchase.amount) },
            )
            NameEndRow(
                name = {
                    HintText(purchaseMeta(purchase, today), Modifier.padding(end = MaterialTheme.padding.small))
                },
                end = { RatioPill(purchase) },
            )
            DayBars(
                purchase = purchase,
                chart = false,
                height = StripHeight,
                description = stripDescription(purchase),
                modifier = Modifier.padding(top = StripTop).testTag(TestTags.MOMENTUM_STRIP_PREFIX + purchase.id),
            )
        }
    }
}

@Composable
internal fun stripDescription(purchase: PurchaseUi): String = stringResource(
    R.string.momentum_strip_description,
    purchase.windowDays,
    purchase.beforeTotal,
    purchase.windowDays,
    purchase.afterTotal,
)

@Composable
private fun EventsLegend(windowDays: Int) {
    val colors = momentumColors()
    FlowRow(
        modifier = Modifier.padding(top = MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.spacedBy(LegendGap),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        LegendSwatch(colors.before, stringResource(R.string.momentum_legend_before, windowDays))
        LegendSwatch(colors.buy, stringResource(R.string.momentum_legend_purchase))
        LegendSwatch(colors.after, stringResource(R.string.momentum_legend_after, windowDays))
        LegendDiamond(colors.other, stringResource(R.string.momentum_legend_other))
        LegendDashed(colors.line, stringResource(R.string.momentum_legend_normal))
    }
}

@Composable
private fun BinsCard(bins: List<BinUi>, windowDays: Int) {
    val colors = momentumColors()
    InsightCard(
        modifier = Modifier.testTag(TestTags.MOMENTUM_BINS),
        title = stringResource(R.string.momentum_bins_title),
    ) {
        HintText(stringResource(R.string.momentum_bins_hint, windowDays))
        bins.forEach { bin ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                Text(
                    text = binLabel(bin),
                    modifier = Modifier.widthIn(min = BinLabelWidth),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FillTrack(bin.fraction, if (bin.cool) colors.cool else colors.warm, Modifier.weight(1f))
                Text(
                    text = bin.count.toString(),
                    modifier = Modifier.widthIn(min = CountWidth),
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CategoriesCard(categories: List<CategoryUi>) {
    val colors = momentumColors()
    InsightCard(
        modifier = Modifier.testTag(TestTags.MOMENTUM_CATEGORIES),
        title = stringResource(R.string.momentum_categories_title),
    ) {
        HintText(stringResource(R.string.momentum_categories_hint))
        categories.forEach { category ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                LegendDot(category.tag.color())
                Text(
                    text = stringResource(R.string.momentum_category_name, category.tag.name, category.count),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                RatioTrack(
                    category.start,
                    category.width,
                    if (category.warm) colors.warm else colors.cool,
                    Modifier.width(RatioTrackWidth),
                )
                Text(
                    text = stringResource(R.string.momentum_ratio, category.ratio),
                    modifier = Modifier.widthIn(min = NumberWidth),
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MomentumDialogs(state: MomentumState, actions: MomentumActions) {
    when (val dialog = state.dialog) {
        MomentumDialog.CustomRange -> PeriodRangeDialog(state.from, state.to, actions.onCustomRange, actions.onDismiss)
        is MomentumDialog.Event -> EventSheet(dialog.purchase, state.today, actions)
        MomentumDialog.Adjust -> state.adjust?.let { AdjustSheet(it, state.period.range, actions) }
        MomentumDialog.Picker -> PickerSheet(state, actions)
        null -> Unit
    }
}

@Composable
private fun NameEndRow(name: @Composable () -> Unit, end: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout(modifier = modifier, content = {
        Box { name() }
        Box { end() }
    }) { measurables, constraints ->
        val (nameMeasurable, endMeasurable) = measurables
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val endPlaceable = endMeasurable.measure(loose)
        val width = constraints.maxWidth
        val room = (width - endPlaceable.width).coerceAtLeast(0)
        if (nameMeasurable.maxIntrinsicWidth(constraints.maxHeight) <= room) {
            val namePlaceable = nameMeasurable.measure(loose.copy(maxWidth = room))
            val height = maxOf(namePlaceable.height, endPlaceable.height)
            layout(width, height) {
                namePlaceable.placeRelative(0, (height - namePlaceable.height) / 2)
                endPlaceable.placeRelative(room, (height - endPlaceable.height) / 2)
            }
        } else {
            val namePlaceable = nameMeasurable.measure(loose)
            layout(width, namePlaceable.height + endPlaceable.height) {
                namePlaceable.placeRelative(0, 0)
                endPlaceable.placeRelative(width - endPlaceable.width, namePlaceable.height)
            }
        }
    }
}
