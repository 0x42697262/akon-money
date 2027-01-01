package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.dashedOutline
import com.wineff.akonmoney.ui.core.components.tagGlyph
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.amount
import com.wineff.akonmoney.ui.core.R as CoreR

private val GhostCorner = 14.dp
private val GhostShape = RoundedCornerShape(GhostCorner)
private val GhostOuterVertical = 4.dp
private val GhostOuterHorizontal = 8.dp
private val GhostInnerStart = 8.dp
private val GhostInnerVertical = 6.dp
private val GhostSpacing = 10.dp
private val ChipShape = RoundedCornerShape(6.dp)
private val ChipBorder = 1.dp
private val ChipHorizontal = 6.dp
private val ChipSpacing = 4.dp
private val LabelTopPadding = 2.dp
private val AddCircleSize = 34.dp
private val AddIconSize = 20.dp
private val TouchTarget = 48.dp
private const val DIMMED_ICON_ALPHA = 0.6f
private const val DIMMED_TEXT_ALPHA = 0.85f
private const val STACKED_FONT_SCALE = 1.5f

@Composable
internal fun UsuallyNextRow(row: UsualNextRow, actions: HistoryActions, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val note = row.note.ifBlank { stringResource(CoreR.string.row_no_note) }
    val openLabel = stringResource(R.string.history_usual_open)
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = GhostOuterHorizontal, vertical = GhostOuterVertical)
            .clip(GhostShape)
            .dashedOutline(colors.primary, GhostCorner)
            .clickable(onClickLabel = openLabel, role = Role.Button) { actions.onOpenUsual(row.member) }
            .padding(start = GhostInnerStart, top = GhostInnerVertical, bottom = GhostInnerVertical)
            .testTag(TestTags.HISTORY_USUAL_PREFIX + row.member),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(GhostSpacing),
        ) {
            val first = row.tags.firstOrNull()
            TagAvatar(
                color = first?.color() ?: FallbackTagColor,
                icon = tagGlyph(first),
                modifier = Modifier.alpha(DIMMED_ICON_ALPHA),
            )
            UsualText(row, note, Modifier.weight(1f).padding(end = if (stacked) GhostSpacing else 0.dp))
            if (!stacked) UsualActions(row, note, actions, Modifier)
        }
        if (stacked) UsualActions(row, note, actions, Modifier.fillMaxWidth())
    }
}

@Composable
private fun UsualText(row: UsualNextRow, note: String, modifier: Modifier) {
    val description =
        pluralStringResource(R.plurals.history_usual_description, row.count, note, row.amount, row.withNote, row.count)
    Column(modifier = modifier.alpha(DIMMED_TEXT_ALPHA).clearAndSetSemantics { contentDescription = description }) {
        Text(
            text = note,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        UsualLabel(row.tags)
    }
}

@Composable
private fun UsualActions(row: UsualNextRow, note: String, actions: HistoryActions, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GhostSpacing, Alignment.End),
    ) {
        AmountText(
            text = row.amount,
            style = MaterialTheme.typography.amount,
            color = colors.onSurface.copy(alpha = DIMMED_TEXT_ALPHA),
            modifier = Modifier.clearAndSetSemantics { },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { actions.onDismissUsual(row.member) },
                modifier = Modifier.size(TouchTarget).testTag(TestTags.HISTORY_USUAL_DISMISS_PREFIX + row.member),
            ) {
                Icon(
                    imageVector = AkonIcons.Close,
                    contentDescription = stringResource(R.string.history_usual_dismiss, note),
                    tint = colors.onSurfaceVariant,
                )
            }
            AddButton(row.member, note, actions)
        }
    }
}

@Composable
private fun AddButton(member: String, note: String, actions: HistoryActions) {
    val colors = MaterialTheme.colorScheme
    val addLabel = stringResource(R.string.history_usual_add, note)
    val editLabel = stringResource(R.string.history_usual_open)
    Box(
        modifier =
        Modifier
            .size(TouchTarget)
            .clip(CircleShape)
            .combinedClickable(
                onClickLabel = addLabel,
                role = Role.Button,
                onLongClickLabel = editLabel,
                onLongClick = { actions.onOpenUsual(member) },
                onClick = { actions.onAddUsual(member) },
            ).semantics { contentDescription = addLabel }
            .testTag(TestTags.HISTORY_USUAL_ADD_PREFIX + member),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(AddCircleSize).background(colors.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AkonIcons.Add,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(AddIconSize),
            )
        }
    }
}

@Composable
private fun UsualLabel(tags: List<Tag>) {
    val colors = MaterialTheme.colorScheme
    val label = if (tags.isEmpty()) R.string.history_usual_label else R.string.history_usual_label_tags
    FlowRow(
        modifier = Modifier.padding(top = LabelTopPadding),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
        verticalArrangement = Arrangement.spacedBy(ChipSpacing),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodySmall,
            color = colors.primary,
        )
        tags.forEach { tag ->
            Text(
                text = tag.name,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                modifier =
                Modifier
                    .border(ChipBorder, colors.outlineVariant, ChipShape)
                    .padding(horizontal = ChipHorizontal),
            )
        }
    }
}
