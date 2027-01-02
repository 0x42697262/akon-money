package com.wineff.akonmoney.ui.feature.scan.capture

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R

private val HandleTouch = 48.dp
private val HandleDot = 22.dp
private val OutlineWidth = 2.dp
private val CropBackground = Color(0xFF111111)
private val OutlineColor = Color(0xFF8AB4F8)
private const val NUDGE = 0.01f
private const val SHADE_ALPHA = 0.25f

@Stable
class CropActions(
    val onMove: (Int, Float, Float) -> Unit = { _, _, _ -> },
    val onRotate: () -> Unit = {},
    val onRetake: () -> Unit = {},
    val onUse: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onTakeAnother: () -> Unit = {},
)

@Immutable
data class CropPlace(val position: Int = 1, val total: Int = 1, val canTakeAnother: Boolean = false) {
    val hasNext: Boolean get() = position < total
}

@Composable
fun CropContent(crop: CaptureStep.Crop, source: ScanSource, actions: CropActions, place: CropPlace = CropPlace()) {
    Column(modifier = Modifier.fillMaxSize().background(CropBackground).statusBarsPadding().navigationBarsPadding()) {
        CropTopBar(actions, place)
        CropArea(crop, actions.onMove, Modifier.weight(1f).fillMaxWidth().padding(MaterialTheme.padding.large))
        Text(
            text = stringResource(R.string.crop_hint),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        )
        CropButtons(source, crop.usable, actions, place)
    }
}

@Composable
private fun CropTopBar(actions: CropActions, place: CropPlace) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = actions.onClose) {
            Icon(AkonIcons.ArrowBack, contentDescription = stringResource(R.string.scan_back), tint = Color.White)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.crop_title),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
            )
            val where =
                when {
                    place.total > 1 -> stringResource(R.string.crop_position, place.position, place.total)
                    place.position > 1 -> stringResource(R.string.crop_photo_number, place.position)
                    else -> null
                }
            where?.let {
                Text(
                    text = it,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(TestTags.SCAN_CROP_POSITION),
                )
            }
        }
        IconButton(onClick = actions.onRotate, modifier = Modifier.testTag(TestTags.SCAN_CROP_ROTATE)) {
            Icon(ScanIcons.RotateRight, contentDescription = stringResource(R.string.crop_rotate), tint = Color.White)
        }
    }
}

@Composable
private fun CropArea(crop: CaptureStep.Crop, onMove: (Int, Float, Float) -> Unit, modifier: Modifier) {
    val bitmap =
        remember(crop.preview) {
            Bitmap.createBitmap(crop.preview.pixels, crop.preview.width, crop.preview.height, Bitmap.Config.ARGB_8888)
                .asImageBitmap()
        }
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val boxWidth = with(density) { maxWidth.toPx() }
        val boxHeight = with(density) { maxHeight.toPx() }
        val scale = minOf(boxWidth / crop.preview.width, boxHeight / crop.preview.height)
        val shownWidth = crop.preview.width * scale
        val shownHeight = crop.preview.height * scale
        val left = (boxWidth - shownWidth) / 2
        val top = (boxHeight - shownHeight) / 2
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        val points = crop.corners.map { Offset(left + it.x * shownWidth, top + it.y * shownHeight) }
        Outline(points)
        val touch = with(density) { HandleTouch.toPx() }
        points.forEachIndexed { index, point -> Handle(index, point, touch, shownWidth, shownHeight, onMove) }
    }
}

@Composable
private fun Outline(points: List<Offset>) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val path =
            Path().apply {
                moveTo(points[0].x, points[0].y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
        val stroke = Stroke(width = OutlineWidth.toPx())
        drawPath(path, OutlineColor.copy(alpha = SHADE_ALPHA))
        drawPath(path, OutlineColor, style = stroke)
        points.forEach { point ->
            drawCircle(Color.White, radius = HandleDot.toPx() / 2, center = point)
            drawCircle(OutlineColor, radius = HandleDot.toPx() / 2, center = point, style = stroke)
        }
    }
}

@Composable
private fun CropButtons(source: ScanSource, usable: Boolean, actions: CropActions, place: CropPlace) {
    if (place.canTakeAnother) {
        OutlinedButton(
            onClick = actions.onTakeAnother,
            enabled = usable,
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.padding.medium)
                .padding(top = MaterialTheme.padding.medium)
                .testTag(TestTags.SCAN_CROP_TAKE_ANOTHER),
        ) {
            Icon(AkonIcons.Add, contentDescription = null, tint = Color.White)
            Text(text = stringResource(R.string.crop_take_another), color = Color.White)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        OutlinedButton(onClick = actions.onRetake, modifier = Modifier.weight(1f).testTag(TestTags.SCAN_CROP_RETAKE)) {
            Text(
                text = stringResource(
                    if (source ==
                        ScanSource.Gallery
                    ) {
                        R.string.crop_choose_again
                    } else {
                        R.string.crop_retake
                    },
                ),
                color = Color.White,
            )
        }
        Button(
            onClick = actions.onUse,
            enabled = usable,
            modifier = Modifier.weight(1f).testTag(TestTags.SCAN_CROP_USE),
        ) {
            Text(
                text =
                stringResource(
                    when {
                        place.hasNext -> R.string.crop_next
                        place.canTakeAnother || place.position > 1 -> R.string.crop_done
                        else -> R.string.crop_use
                    },
                ),
            )
        }
    }
}

@Composable
private fun Handle(
    index: Int,
    point: Offset,
    touch: Float,
    shownWidth: Float,
    shownHeight: Float,
    onMove: (Int, Float, Float) -> Unit,
) {
    val label = stringResource(R.string.crop_handle, index + 1)
    val moves =
        listOf(
            stringResource(R.string.crop_handle_left) to (-NUDGE to 0f),
            stringResource(R.string.crop_handle_right) to (NUDGE to 0f),
            stringResource(R.string.crop_handle_up) to (0f to -NUDGE),
            stringResource(R.string.crop_handle_down) to (0f to NUDGE),
        )
    Box(
        modifier =
        Modifier
            .offset { IntOffset((point.x - touch / 2).toInt(), (point.y - touch / 2).toInt()) }
            .size(HandleTouch)
            .testTag(TestTags.SCAN_CROP_HANDLE_PREFIX + index)
            .semantics {
                contentDescription = label
                customActions =
                    moves.map { (name, delta) ->
                        CustomAccessibilityAction(name) {
                            onMove(index, delta.first, delta.second)
                            true
                        }
                    }
            }.pointerInput(index, shownWidth, shownHeight) {
                detectDragGestures { change, drag ->
                    change.consume()
                    onMove(index, drag.x / shownWidth, drag.y / shownHeight)
                }
            },
    )
}
