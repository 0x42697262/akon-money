package com.wineff.akonmoney.ui.feature.scan

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.ScanPreview

private val ThumbShape = RoundedCornerShape(6.dp)
private val NumberPadding = 2.dp

object ThumbnailSizes {
    val Large = DpSize(44.dp, 58.dp)
    val Medium = DpSize(34.dp, 44.dp)
    val Small = DpSize(22.dp, 28.dp)
}

@Composable
fun ScanThumbnail(preview: ScanPreview?, number: Int, size: DpSize, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.processing_thumbnail, number)
    Box(
        modifier =
        modifier
            .size(size)
            .clip(ThumbShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (preview != null) {
            val bitmap =
                remember(preview) {
                    Bitmap.createBitmap(preview.pixels, preview.width, preview.height, Bitmap.Config.ARGB_8888)
                        .asImageBitmap()
                }
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
        } else {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = NumberPadding),
            )
        }
    }
}
