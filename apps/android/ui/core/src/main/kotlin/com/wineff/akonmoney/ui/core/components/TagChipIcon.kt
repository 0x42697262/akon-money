package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.ui.core.components.row.LocalRowAppearance
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor

private val TagDotSize = 8.dp
private val ChipIconSize = 20.dp
private val ChipGlyphSize = 13.dp

@Composable
fun TagChipIcon(tag: Tag) {
    val color = tag.color()
    if (LocalRowAppearance.current.tagIcons == TagIconsMode.Off) {
        Box(modifier = Modifier.size(TagDotSize).background(color, CircleShape))
    } else {
        TagAvatar(
            color = color,
            icon = tag.glyph(),
            size = ChipIconSize,
            iconSize = ChipGlyphSize,
            tint = pillTextColor(color).color(),
        )
    }
}
