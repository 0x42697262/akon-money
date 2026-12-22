package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.DISABLED_ALPHA
import com.wineff.akonmoney.ui.feature.editor.EditorConstants
import com.wineff.akonmoney.ui.feature.editor.KeypadKey
import com.wineff.akonmoney.ui.feature.editor.R

private val KeyHeight = 52.dp
private val SaveMinFontSize = 10.sp
private val SaveLabelPadding = 6.dp
private val KeySpacing = 8.dp
private const val DISABLED_CONTAINER_ALPHA = 0.12f

private enum class KeyStyle { Digit, Operator, Function, Save }

private sealed interface Pad {
    data class Input(val key: KeypadKey, val label: String, val tag: String, val style: KeyStyle) : Pad

    data object Note : Pad

    data object Save : Pad
}

private fun digit(char: Char) = Pad.Input(KeypadKey.Digit(char), char.toString(), char.toString(), KeyStyle.Digit)

private fun operator(symbol: Char, tag: String) =
    Pad.Input(KeypadKey.Operator(symbol), symbol.toString(), tag, KeyStyle.Operator)

private val rows: List<List<Pad>> =
    listOf(
        listOf(
            digit('7'),
            digit('8'),
            digit('9'),
            operator(EditorConstants.DIVIDE, TestTags.ADD_KEY_DIVIDE_SUFFIX),
            Pad.Input(KeypadKey.Backspace, "", TestTags.ADD_KEY_BACKSPACE_SUFFIX, KeyStyle.Function),
        ),
        listOf(
            digit('4'),
            digit('5'),
            digit('6'),
            operator(EditorConstants.TIMES, TestTags.ADD_KEY_TIMES_SUFFIX),
            Pad.Input(KeypadKey.Parenthesis, "", TestTags.ADD_KEY_PAREN_SUFFIX, KeyStyle.Function),
        ),
        listOf(
            digit('1'),
            digit('2'),
            digit('3'),
            operator(EditorConstants.MINUS, TestTags.ADD_KEY_MINUS_SUFFIX),
            Pad.Note,
        ),
        listOf(
            Pad.Input(
                KeypadKey.Point,
                EditorConstants.DECIMAL_POINT.toString(),
                TestTags.ADD_KEY_POINT_SUFFIX,
                KeyStyle.Digit,
            ),
            digit('0'),
            Pad.Input(
                KeypadKey.DoubleZero,
                EditorConstants.DOUBLE_ZERO,
                TestTags.ADD_KEY_DOUBLE_ZERO_SUFFIX,
                KeyStyle.Digit,
            ),
            operator(EditorConstants.PLUS, TestTags.ADD_KEY_PLUS_SUFFIX),
            Pad.Save,
        ),
    )

@Composable
internal fun Keypad(
    canSave: Boolean,
    onKey: (KeypadKey) -> Unit,
    onNote: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KeySpacing)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KeySpacing)) {
                row.forEach { pad ->
                    when (pad) {
                        is Pad.Input -> InputKey(pad, onKey)

                        Pad.Note ->
                            Key(
                                style = KeyStyle.Function,
                                tag = TestTags.ADD_KEY_NOTE_SUFFIX,
                                onClick = onNote,
                            ) { KeyIcon(AkonIcons.Notes, stringResource(R.string.editor_note_key)) }

                        Pad.Save ->
                            Key(
                                style = KeyStyle.Save,
                                tag = null,
                                onClick = onSave,
                                enabled = canSave,
                                modifier = Modifier.testTag(TestTags.ADD_SAVE),
                            ) {
                                SaveLabel(stringResource(R.string.editor_save))
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.InputKey(pad: Pad.Input, onKey: (KeypadKey) -> Unit) {
    Key(style = pad.style, tag = pad.tag, onClick = { onKey(pad.key) }) {
        when (pad.key) {
            KeypadKey.Backspace -> KeyIcon(AkonIcons.Backspace, stringResource(R.string.editor_backspace))
            KeypadKey.Parenthesis -> KeyLabel(stringResource(R.string.editor_parentheses))
            else -> KeyLabel(pad.label)
        }
    }
}

@Composable
private fun RowScope.Key(
    style: KeyStyle,
    tag: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val (container, contentColor) = keyColors(style)
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier =
        modifier
            .weight(1f)
            .heightIn(min = KeyHeight)
            .then(if (tag != null) Modifier.testTag(TestTags.ADD_KEY_PREFIX + tag) else Modifier),
        shape = CircleShape,
        color = if (enabled) container else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTAINER_ALPHA),
        contentColor = if (enabled) contentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA),
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun keyColors(style: KeyStyle): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (style) {
        KeyStyle.Digit -> scheme.surfaceContainerHighest to scheme.onSurface
        KeyStyle.Operator -> scheme.surfaceContainerHighest to scheme.primary
        KeyStyle.Function -> scheme.secondaryContainer to scheme.onSecondaryContainer
        KeyStyle.Save -> scheme.primary to scheme.onPrimary
    }
}

@Composable
private fun SaveLabel(text: String) {
    val style = MaterialTheme.typography.titleMedium
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = SaveLabelPadding),
        style = style,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = SaveMinFontSize, maxFontSize = style.fontSize),
    )
}

@Composable
private fun KeyLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun KeyIcon(icon: ImageVector, description: String) {
    Icon(imageVector = icon, contentDescription = description)
}
