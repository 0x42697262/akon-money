package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.color.ColorMath
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.PillTone
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.row.RowConstants
import com.wineff.akonmoney.ui.core.theme.padding
import kotlin.math.roundToInt
import com.wineff.akonmoney.ui.core.R as CoreR

private const val CHANNEL_MAX = 255f
private const val FULL_TURN = 360f
private const val LAST_HUE = 359f
private const val HUE_STOPS = 6
private const val CELL_OVERLAP_PX = 1f
private val SectionSpacing = 16.dp
private val PreviewSize = 56.dp
private val PreviewBorder = 1.dp
private val PreviewTextSpacing = 4.dp
private val AreaShape = RoundedCornerShape(12.dp)
private val SpectrumHeight = 200.dp
private val ThumbRadius = 12.dp
private val ThumbStroke = 3.dp
private val CellRingWidth = 3.dp
private val ChannelLabelWidth = 56.dp
private val BrightnessLabelWidth = 96.dp
private val ChannelValueWidth = 40.dp
private val SheetBottomPadding = 16.dp
private val RedTint = Color(0xFFFF3B30)
private val GreenTint = Color(0xFF34C759)
private val BlueTint = Color(0xFF2B6FF0)

@Composable
internal fun ColorPickerSheet(dialog: TagsDialog.ColorPicker, actions: TagsActions) {
    AdaptiveSheet(onDismissRequest = actions.onCancelColor) {
        ColorPickerContent(form = dialog.form, picker = dialog.picker, actions = actions)
    }
}

@Composable
fun ColorPickerContent(form: TagForm, picker: ColorPickerState, actions: TagsActions, modifier: Modifier = Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.COLOR_PICKER)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = SheetBottomPadding),
        verticalArrangement = Arrangement.spacedBy(SectionSpacing),
    ) {
        PickerBar(picker, actions)
        ColorPreview(form, picker)
        SegmentRow(picker.segment, actions.onColorSegment)
        when (picker.segment) {
            ColorSegment.Grid -> ColorGrid(picker, actions.onPickColor)

            ColorSegment.Spectrum -> {
                Spectrum(picker, actions.onSpectrum)
                BrightnessSlider(picker, actions.onSpectrum)
            }

            ColorSegment.Sliders -> ChannelSliders(picker, actions)
        }
    }
}

@Composable
private fun PickerBar(picker: ColorPickerState, actions: TagsActions) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = actions.onCancelColor, modifier = Modifier.testTag(TestTags.COLOR_PICKER_CANCEL)) {
            Text(text = stringResource(CoreR.string.action_cancel))
        }
        Text(
            text = stringResource(R.string.tag_editor_custom_color),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        TextButton(
            onClick = actions.onApplyColor,
            enabled = picker.hexValid,
            modifier = Modifier.testTag(TestTags.COLOR_PICKER_DONE),
        ) {
            Text(text = stringResource(R.string.color_picker_done))
        }
    }
}

@Composable
private fun ColorPreview(form: TagForm, picker: ColorPickerState) {
    val color = picker.rgb.toColor()
    val description = rgbDescription(picker.rgb)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Box(
            modifier =
            Modifier
                .size(PreviewSize)
                .background(color, CircleShape)
                .border(PreviewBorder, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .semantics { contentDescription = description }
                .testTag(TestTags.COLOR_PICKER_PREVIEW),
        )
        Column(verticalArrangement = Arrangement.spacedBy(PreviewTextSpacing)) {
            Pill(
                text = form.name.trim().ifEmpty { stringResource(R.string.color_preview_tag) },
                color = color,
                contentColor = pillText(ColorMath.pillTone(picker.rgb)),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = picker.hex,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SegmentRow(selected: ColorSegment, onSelect: (ColorSegment) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        val segments = ColorSegment.entries
        segments.forEachIndexed { index, segment ->
            SegmentedButton(
                selected = segment == selected,
                onClick = { onSelect(segment) },
                shape = SegmentedButtonDefaults.itemShape(index, segments.size),
                modifier = Modifier.testTag(TestTags.COLOR_PICKER_SEGMENT_PREFIX + segment.name.lowercase()),
            ) {
                Text(text = stringResource(segment.labelRes()))
            }
        }
    }
}

@Composable
private fun ColorGrid(picker: ColorPickerState, onPick: (Rgb) -> Unit) {
    val grid = remember { ColorMath.grid() }
    val rows = grid.size
    val columns = ColorMath.GRID_COLUMNS
    val pick by rememberUpdatedState(onPick)
    val label = stringResource(R.string.color_grid)
    val description = rgbDescription(picker.rgb)
    val ring = MaterialTheme.colorScheme.onSurface
    Canvas(
        modifier =
        Modifier
            .fillMaxWidth()
            .aspectRatio(columns.toFloat() / rows)
            .clip(AreaShape)
            .semantics {
                contentDescription = label
                stateDescription = description
            }.testTag(TestTags.COLOR_PICKER_GRID)
            .picking { point, size ->
                val column = slot(point.x, size.width.toFloat(), columns)
                val row = slot(point.y, size.height.toFloat(), rows)
                pick(grid[row][column])
            },
    ) {
        val cell = Size(size.width / columns, size.height / rows)
        val overlap = Size(cell.width + CELL_OVERLAP_PX, cell.height + CELL_OVERLAP_PX)
        grid.forEachIndexed { row, colors ->
            colors.forEachIndexed { column, rgb ->
                drawRect(rgb.toColor(), Offset(column * cell.width, row * cell.height), overlap)
            }
        }
        grid.withIndex().firstNotNullOfOrNull { (row, colors) ->
            colors.indexOf(picker.rgb).takeIf { it >= 0 }?.let { row to it }
        }?.let { (row, column) ->
            drawRect(
                color = ring,
                topLeft = Offset(column * cell.width, row * cell.height),
                size = cell,
                style = Stroke(CellRingWidth.toPx()),
            )
        }
    }
}

@Composable
private fun Spectrum(picker: ColorPickerState, onSpectrum: (Hsv) -> Unit) {
    val current by rememberUpdatedState(picker.hsv)
    val pick by rememberUpdatedState(onSpectrum)
    val hues = remember { (0..HUE_STOPS).map { ColorMath.rgb(Hsv(it * FULL_TURN / HUE_STOPS, 1f, 1f)).toColor() } }
    val label = stringResource(R.string.color_spectrum)
    val description = rgbDescription(picker.rgb)
    Canvas(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(SpectrumHeight)
            .clip(AreaShape)
            .semantics {
                contentDescription = label
                stateDescription = description
            }.testTag(TestTags.COLOR_PICKER_SPECTRUM)
            .picking { point, size ->
                val hue = (point.x / size.width).coerceIn(0f, 1f) * LAST_HUE
                val saturation = 1f - (point.y / size.height).coerceIn(0f, 1f)
                pick(Hsv(hue, saturation, current.value))
            },
    ) {
        drawRect(Brush.horizontalGradient(hues))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White)))
        drawRect(Color.Black.copy(alpha = 1f - picker.hsv.value))
        val center = Offset(picker.hsv.hue / FULL_TURN * size.width, (1f - picker.hsv.saturation) * size.height)
        drawCircle(picker.rgb.toColor(), ThumbRadius.toPx(), center)
        drawCircle(Color.White, ThumbRadius.toPx(), center, style = Stroke(ThumbStroke.toPx()))
    }
}

@Composable
private fun BrightnessSlider(picker: ColorPickerState, onSpectrum: (Hsv) -> Unit) {
    val label = stringResource(R.string.color_brightness)
    LabeledSlider(
        label = label,
        value = picker.hsv.value,
        range = 0f..1f,
        shown = (picker.hsv.value * CHANNEL_MAX).roundToInt().toString(),
        tint = picker.rgb.toColor(),
        tag = TestTags.COLOR_PICKER_BRIGHTNESS,
        labelWidth = BrightnessLabelWidth,
        onChange = { onSpectrum(picker.hsv.copy(value = it)) },
    )
}

@Composable
private fun ChannelSliders(picker: ColorPickerState, actions: TagsActions) {
    val rgb = picker.rgb
    Column(verticalArrangement = Arrangement.spacedBy(PreviewTextSpacing)) {
        ChannelSlider(R.string.color_red, rgb.red, RedTint, TestTags.COLOR_PICKER_RED) {
            actions.onPickColor(rgb.copy(red = it))
        }
        ChannelSlider(R.string.color_green, rgb.green, GreenTint, TestTags.COLOR_PICKER_GREEN) {
            actions.onPickColor(rgb.copy(green = it))
        }
        ChannelSlider(R.string.color_blue, rgb.blue, BlueTint, TestTags.COLOR_PICKER_BLUE) {
            actions.onPickColor(rgb.copy(blue = it))
        }
    }
    HexField(picker, actions)
}

@Composable
private fun ChannelSlider(labelRes: Int, value: Int, tint: Color, tag: String, onChange: (Int) -> Unit) {
    LabeledSlider(
        label = stringResource(labelRes),
        value = value.toFloat(),
        range = 0f..CHANNEL_MAX,
        shown = value.toString(),
        tint = tint,
        tag = tag,
        onChange = { onChange(it.roundToInt()) },
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    shown: String,
    tint: Color,
    tag: String,
    labelWidth: Dp = ChannelLabelWidth,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, modifier = Modifier.width(labelWidth), style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier =
            Modifier
                .weight(1f)
                .semantics { contentDescription = label }
                .testTag(tag),
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint),
        )
        Text(
            text = shown,
            modifier = Modifier.width(ChannelValueWidth),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun HexField(picker: ColorPickerState, actions: TagsActions) {
    OutlinedTextField(
        value = picker.hexText,
        onValueChange = actions.onHexChange,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.COLOR_PICKER_HEX),
        label = { Text(text = stringResource(R.string.tag_editor_hex)) },
        isError = !picker.hexValid,
        supportingText =
        if (picker.hexValid) {
            null
        } else {
            { Text(text = stringResource(R.string.tag_error_color_invalid)) }
        },
        singleLine = true,
        keyboardOptions =
        KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
    )
}

@Composable
internal fun rgbDescription(rgb: Rgb): String =
    stringResource(R.string.color_rgb_description, rgb.red, rgb.green, rgb.blue)

internal fun Rgb.toColor(): Color = Color(red, green, blue)

private fun pillText(tone: PillTone): Color = when (tone) {
    PillTone.Light -> RowConstants.LightPillText
    PillTone.Dark -> RowConstants.DarkPillText
}

private fun ColorSegment.labelRes(): Int = when (this) {
    ColorSegment.Grid -> R.string.color_segment_grid
    ColorSegment.Spectrum -> R.string.color_segment_spectrum
    ColorSegment.Sliders -> R.string.color_segment_sliders
}

private fun slot(position: Float, length: Float, count: Int): Int =
    if (length <= 0f) 0 else (position / length * count).toInt().coerceIn(0, count - 1)

private fun Modifier.picking(onPoint: (Offset, IntSize) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onPoint(down.position, size)
        drag(down.id) { change ->
            change.consume()
            onPoint(change.position, size)
        }
    }
}
