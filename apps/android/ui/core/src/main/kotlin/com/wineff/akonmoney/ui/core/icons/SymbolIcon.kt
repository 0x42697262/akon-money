package com.wineff.akonmoney.ui.core.icons

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.wineff.akonmoney.ui.core.R

val MaterialSymbolsFamily: FontFamily = FontFamily(Font(R.font.material_symbols_outlined))

@Composable
fun SymbolIcon(
    symbol: MaterialSymbol,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    contentDescription: String? = null,
) {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Box(
        modifier =
        modifier.size(size).clearAndSetSemantics {
            testTag?.let { this.testTag = it }
            contentDescription?.let { this.contentDescription = it }
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol.glyph,
            color = tint,
            style =
            TextStyle(
                fontFamily = MaterialSymbolsFamily,
                fontSize = fontSize,
                lineHeight = fontSize,
                textAlign = TextAlign.Center,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            ),
        )
    }
}
