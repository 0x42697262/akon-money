package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.SymbolIcon
import com.wineff.akonmoney.ui.core.theme.akonColors

private val DefaultAvatarSize = 38.dp
private val DefaultAvatarIconSize = 20.dp

@Composable
fun TagAvatar(
    color: Color,
    icon: TagGlyph?,
    modifier: Modifier = Modifier,
    size: Dp = DefaultAvatarSize,
    iconSize: Dp = DefaultAvatarIconSize,
    tint: Color = MaterialTheme.akonColors.avatarContent,
) {
    Box(
        modifier = modifier.size(size).background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when (icon) {
            is TagGlyph.Vector ->
                Icon(
                    imageVector = icon.image,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = tint,
                )

            is TagGlyph.Symbol ->
                SymbolIcon(
                    symbol = icon.symbol,
                    size = iconSize,
                    tint = tint,
                    testTag = TestTags.TAG_AVATAR_SYMBOL_PREFIX + icon.symbol.name,
                )

            null -> Unit
        }
    }
}
