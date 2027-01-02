package com.wineff.akonmoney.ui.core.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagReasonPart
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.util.currentLocale

private val ChipCorner = 8.dp
private val ChipShape = RoundedCornerShape(ChipCorner)
private val ChipMinHeight = 32.dp
private val ChipIconStart = 4.dp
private val ChipTextStart = 10.dp
private val ChipEnd = 12.dp
private val ChipGap = 6.dp
private val DashWidth = 1.dp
private val DashOn = 4.dp
private val DashOff = 3.dp
private val NewIconSize = 18.dp
private const val HALF = 2f

fun Modifier.dashedOutline(color: Color, corner: Dp): Modifier = drawBehind {
    val inset = DashWidth.toPx() / HALF
    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - DashWidth.toPx(), size.height - DashWidth.toPx()),
        cornerRadius = CornerRadius(corner.toPx()),
        style =
        Stroke(
            width = DashWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx())),
        ),
    )
}

@Composable
private fun DashedChip(
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier,
    startPadding: Dp,
    content: @Composable () -> Unit,
) {
    Row(
        modifier =
        modifier
            .clip(ChipShape)
            .dashedOutline(color, ChipCorner)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = ChipMinHeight)
            .padding(start = startPadding, end = ChipEnd),
        horizontalArrangement = Arrangement.spacedBy(ChipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun SuggestedTagChip(tag: Tag, onClick: () -> Unit, modifier: Modifier = Modifier) {
    DashedChip(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = onClick,
        modifier = modifier.testTag(TestTags.SUGGESTED_TAG_PREFIX + tag.id),
        startPadding = ChipIconStart,
    ) {
        TagChipIcon(tag)
        Text(
            text = tag.name,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun NewTagChip(name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    DashedChip(color = color, onClick = onClick, modifier = modifier, startPadding = ChipTextStart) {
        Icon(AkonIcons.Add, contentDescription = null, tint = color, modifier = Modifier.size(NewIconSize))
        Text(text = stringResource(R.string.tag_new, name), style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
fun tagReasonText(reason: TagReason): String = when (reason) {
    TagReason.TagName -> stringResource(R.string.tag_reason_tag_name)

    is TagReason.LearnedPayee ->
        pluralStringResource(
            if (reason.set) R.plurals.tag_reason_learned_payee_set else R.plurals.tag_reason_learned_payee,
            reason.count,
            reason.payee,
            reason.count,
        )

    is TagReason.LearnedPayeeFee ->
        pluralStringResource(
            if (reason.set) R.plurals.tag_reason_learned_payee_fee_set else R.plurals.tag_reason_learned_payee_fee,
            reason.count,
            reason.payee,
            reason.count,
        )

    is TagReason.SameItem ->
        stringResource(
            R.string.tag_reason_same_item,
            DateFormats.format(reason.date, DateSkeleton.Day, currentLocale()),
        )

    is TagReason.Similar -> stringResource(R.string.tag_reason_similar, reason.note)

    TagReason.Store -> stringResource(R.string.tag_reason_store)

    is TagReason.Merged -> reason.parts.map { tagReasonPartText(it) }.joinedWith(R.string.tag_reason_joined)
}

@Composable
private fun tagReasonPartText(part: TagReasonPart): String = when (part) {
    TagReasonPart.TagName -> stringResource(R.string.tag_reason_tag_name)

    is TagReasonPart.Companions ->
        stringResource(R.string.tag_reason_usually_with, part.tags.joinedWith(R.string.tag_reason_name_list))

    is TagReasonPart.LearnedPayee ->
        pluralStringResource(
            if (part.set) R.plurals.tag_reason_learned_payee_set else R.plurals.tag_reason_learned_payee,
            part.count,
            part.payee,
            part.count,
        )
}

@Composable
private fun List<String>.joinedWith(@StringRes pair: Int): String =
    drop(1).fold(firstOrNull().orEmpty()) { joined, next -> stringResource(pair, joined, next) }

@Composable
fun suggestedReasonText(reason: TagReason): String =
    stringResource(R.string.tag_suggested_reason, tagReasonText(reason))
