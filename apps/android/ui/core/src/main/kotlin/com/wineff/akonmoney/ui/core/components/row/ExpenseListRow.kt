package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.TagGlyph
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.tagGlyph
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SymbolIcon
import com.wineff.akonmoney.ui.core.theme.amount
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.rowClicks
import com.wineff.akonmoney.ui.core.util.selectedBackground

private val RowVerticalPadding = 9.dp
private val RowSpacing = 12.dp
private val NoteTopPadding = 3.dp
private val MetaTopPadding = 4.dp
private val PillShape = RoundedCornerShape(8.dp)
private val PillHorizontalPadding = 8.dp
private val PillVerticalPadding = 2.dp
private val PillSpacing = 4.dp
private val PillIconSize = 14.dp
private val PillIconGap = 4.dp
private val PillTextSize = 12.sp
private val FadeWidth = 24.dp
private const val MUTED_AMOUNT_ALPHA = 0.5f

@Composable
fun rowLabels(): RowLabels {
    val untagged = stringResource(R.string.row_untagged)
    val noNote = stringResource(R.string.row_no_note)
    val transfer = stringResource(R.string.row_transfer)
    val pending = stringResource(R.string.row_rate_pending)
    val idFormat = stringResource(R.string.row_id)
    return remember(untagged, noNote, transfer, pending, idFormat) {
        RowLabels(untagged, noNote, transfer, pending) { idFormat.format(it) }
    }
}

@Composable
fun ExpenseListRow(
    data: ExpenseRowData,
    modifier: Modifier = Modifier,
    showId: Boolean = false,
    selected: Boolean = false,
    selecting: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    appearance: RowAppearance = LocalRowAppearance.current,
) {
    val leading: (@Composable () -> Unit)? =
        if (selecting) {
            { Checkbox(checked = selected, onCheckedChange = null) }
        } else {
            null
        }
    when (val lines = rowLines(data, appearance, showId, rowLabels())) {
        is RowLines.NotesFirst ->
            ExpenseRow(
                title = lines.title,
                subtitle = lines.subtitle,
                amount = data.amount,
                avatarColor = lines.badge.tag?.color() ?: FallbackTagColor,
                icon = tagGlyph(lines.badge.tag),
                modifier = modifier,
                muted = lines.mutedAmount,
                selected = selected,
                onClick = onClick,
                onLongClick = onLongClick,
                leading = leading,
            )

        is RowLines.TagsFirst ->
            TagsFirstRow(data, lines, modifier, selected, onClick, onLongClick, leading)
    }
}

@Composable
private fun TagsFirstRow(
    data: ExpenseRowData,
    lines: RowLines.TagsFirst,
    modifier: Modifier,
    selected: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    leading: (@Composable () -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .selectedBackground(selected)
            .rowClicks(onClick, onLongClick)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowSpacing),
    ) {
        when {
            leading != null -> leading()

            lines.circle != null -> {
                val background = lines.circle.tag?.color() ?: FallbackTagColor
                TagAvatar(
                    color = background,
                    icon = badgeGlyph(lines.circle.tag),
                    tint = pillTextColor(background).color(),
                    modifier = Modifier.testTag(TestTags.ROW_CIRCLE),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            PillLine(lines.pills)
            lines.note?.let { note ->
                Text(
                    text = note.text,
                    modifier = Modifier.padding(top = NoteTopPadding).testTag(TestTags.ROW_NOTE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (note.placeholder) colors.outline else colors.onSurface,
                    fontStyle = if (note.placeholder) FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(modifier = Modifier.testTag(TestTags.ROW_AMOUNT), horizontalAlignment = Alignment.End) {
            AmountText(
                text = data.amount,
                style = MaterialTheme.typography.amount,
                color = if (lines.mutedAmount) colors.onSurface.copy(alpha = MUTED_AMOUNT_ALPHA) else colors.onSurface,
            )
            if (lines.meta.isNotEmpty()) {
                Text(
                    text = lines.meta,
                    modifier = Modifier.padding(top = MetaTopPadding),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

private val KeepPillDragInStrip =
    object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            Offset(available.x, 0f)

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = Velocity(available.x, 0f)
    }

@Composable
private fun PillLine(pills: List<RowPill>) {
    val scroll = rememberScrollState()
    val fade = with(LocalDensity.current) { FadeWidth.toPx() }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(TestTags.ROW_PILLS)
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                if (scroll.canScrollForward) {
                    drawRect(
                        brush =
                        Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Transparent),
                            startX = size.width - fade,
                            endX = size.width,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }.then(if (scroll.maxValue > 0) Modifier.nestedScroll(KeepPillDragInStrip) else Modifier)
            .horizontalScroll(scroll, enabled = scroll.maxValue > 0),
        horizontalArrangement = Arrangement.spacedBy(PillSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        pills.forEach { TagPill(it) }
    }
}

@Composable
private fun TagPill(pill: RowPill) {
    val background = pill.tag?.color() ?: FallbackTagColor
    val content = pillTextColor(background).color()
    Surface(shape = PillShape, color = background, contentColor = content) {
        Row(
            modifier = Modifier.padding(horizontal = PillHorizontalPadding, vertical = PillVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PillIconGap),
        ) {
            if (pill.withIcon) GlyphIcon(badgeGlyph(pill.tag), content)
            Text(
                text = pill.label,
                style = MaterialTheme.typography.labelMedium,
                fontSize = PillTextSize,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GlyphIcon(glyph: TagGlyph, tint: Color) {
    when (glyph) {
        is TagGlyph.Vector ->
            Icon(glyph.image, contentDescription = null, modifier = Modifier.size(PillIconSize), tint = tint)

        is TagGlyph.Symbol -> SymbolIcon(symbol = glyph.symbol, size = PillIconSize, tint = tint)
    }
}

@Composable
private fun badgeGlyph(tag: Tag?): TagGlyph = tag?.glyph() ?: TagGlyph.Vector(AkonIcons.LabelOff)
