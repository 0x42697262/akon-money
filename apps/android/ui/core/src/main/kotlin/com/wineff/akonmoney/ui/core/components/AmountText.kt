package com.wineff.akonmoney.ui.core.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.theme.amount

@Composable
fun AmountText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.amount,
    color: Color = LocalContentColor.current,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = 1,
        textAlign = TextAlign.End,
    )
}

@Composable
fun AmountText(
    minor: Long,
    currency: CurrencyFormat,
    modifier: Modifier = Modifier,
    fractionMode: FractionMode = FractionMode.Auto,
    style: TextStyle = MaterialTheme.typography.amount,
    color: Color = LocalContentColor.current,
) {
    AmountText(
        text = formatMoney(minor, currency, fractionMode),
        modifier = modifier,
        style = style,
        color = color,
    )
}
