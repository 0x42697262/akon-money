package com.wineff.akonmoney.ui.feature.scan.processing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.OcrModel
import com.wineff.akonmoney.domain.model.OcrStats
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanStage
import com.wineff.akonmoney.domain.scan.ScanTimings
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.scan.R
import com.wineff.akonmoney.ui.feature.scan.ScanThumbnail
import com.wineff.akonmoney.ui.feature.scan.ThumbnailSizes
import java.util.Locale

private val TechShape = RoundedCornerShape(8.dp)
private val RemoveIconSize = 20.dp
private val StepMarkWidth = 16.dp
private val StepGap = 4.dp
private val StepSpinner = 10.dp
private val StepStroke = 1.5.dp
private const val MILLIS_PER_SECOND = 1000.0
private const val SECONDS_FORMAT = "%.1f"
private const val CONFIDENCE_FORMAT = "%.2f"
private const val STEP_DONE = "✓"
private const val STEP_LATER = "·"
private const val LINE_BREAK = "\n"
private const val JOIN = " · "

@Composable
internal fun BatchReading(state: ProcessingState, actions: ProcessingActions) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
    ) {
        Text(text = headline(state), style = MaterialTheme.typography.headlineSmall)
        LinearProgressIndicator(
            progress = { if (state.done) 1f else state.fraction },
            modifier = Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.medium),
        )
        Text(
            text = summary(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = MaterialTheme.padding.small)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (state.detail != ScanDetail.Minimal) {
            state.photos.forEach { photo ->
                HorizontalDivider(modifier = Modifier.padding(top = MaterialTheme.padding.medium))
                PhotoRow(photo, state.detail, actions)
            }
        }
        BatchButton(state, actions)
        Text(
            text = pluralStringResource(R.plurals.processing_hint, state.photos.size, state.photos.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.medium),
        )
    }
}

@Composable
private fun BatchButton(state: ProcessingState, actions: ProcessingActions) {
    if (state.done) {
        Button(
            onClick = actions.onReview,
            modifier =
            Modifier.fillMaxWidth().padding(
                top = MaterialTheme.padding.large,
            ).testTag(TestTags.SCAN_PROCESSING_REVIEW),
        ) {
            Text(
                text =
                if (state.rowCount > 0) {
                    pluralStringResource(R.plurals.processing_review, state.rowCount, state.rowCount)
                } else {
                    stringResource(R.string.processing_review_photos)
                },
            )
        }
    } else {
        OutlinedButton(
            onClick = actions.onBackground,
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = MaterialTheme.padding.large)
                .testTag(TestTags.SCAN_PROCESSING_BACKGROUND),
        ) { Text(text = stringResource(R.string.processing_background), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun headline(state: ProcessingState): String = when {
    state.done && state.several -> stringResource(R.string.processing_done)
    state.several -> pluralStringResource(R.plurals.processing_headline_several, state.photos.size, state.photos.size)
    else -> stringResource(R.string.processing_headline)
}

@Composable
private fun summary(state: ProcessingState): String {
    val total = state.photos.size
    val left = state.secondsLeft
    return when {
        state.detail == ScanDetail.Minimal && state.done -> stringResource(
            R.string.processing_read_of,
            state.readCount,
            total,
        )

        state.detail == ScanDetail.Minimal -> stringResource(R.string.processing_wait)

        state.done -> doneSummary(state)

        total <= 1 && left != null -> stringResource(R.string.processing_seconds_left, left)

        total <= 1 -> stringResource(R.string.processing_wait)

        left != null -> stringResource(R.string.processing_photo_of, state.current, total, left)

        else -> stringResource(R.string.processing_photo_of_no_time, state.current, total)
    }
}

@Composable
private fun doneSummary(state: ProcessingState): String = listOfNotNull(
    stringResource(R.string.processing_read_count, state.readCount),
    state.failedCount.takeIf { it > 0 }?.let { stringResource(R.string.processing_failed_count, it) },
    pluralStringResource(R.plurals.processing_expense_count, state.rowCount, state.rowCount),
).joinToString(JOIN)

@Composable
private fun PhotoRow(photo: ProcessingPhotoUi, detail: ScanDetail, actions: ProcessingActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.padding.medium)
            .testTag(TestTags.SCAN_PROCESSING_PHOTO_PREFIX + photo.number),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        ScanThumbnail(photo.thumbnail, photo.number, ThumbnailSizes.Large)
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.processing_photo, photo.number),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                photo.date?.takeIf { photo.status == PhotoStatus.Done }?.let { date ->
                    Text(
                        text = DateFormats.format(date, DateSkeleton.Day, currentLocale()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (photo.removable) {
                    IconButton(
                        onClick = { actions.onRemove(photo.id) },
                        modifier = Modifier.testTag(TestTags.SCAN_PROCESSING_REMOVE_PREFIX + photo.number),
                    ) {
                        Icon(
                            AkonIcons.Close,
                            contentDescription = stringResource(R.string.processing_remove_photo, photo.number),
                            modifier = Modifier.size(RemoveIconSize),
                        )
                    }
                }
            }
            StatusLine(photo, detail)
            if (detail == ScanDetail.Detailed || detail == ScanDetail.Technical) Steps(photo, detail)
            if (detail == ScanDetail.Technical) Technical(photo)
        }
    }
}

@Composable
private fun StatusLine(photo: ProcessingPhotoUi, detail: ScanDetail) {
    val style = MaterialTheme.typography.bodyMedium
    when (photo.status) {
        PhotoStatus.Done -> {
            val done = pluralStringResource(R.plurals.processing_photo_done, photo.rows, photo.rows)
            val label = photo.label?.let { labelText(it) }?.takeIf { detail != ScanDetail.Standard }
            val good = MaterialTheme.akonColors.good
            val text =
                buildAnnotatedString {
                    withStyle(SpanStyle(color = good)) { append(done) }
                    label?.let { append(JOIN + it) }
                }
            Text(text = text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        PhotoStatus.Failed -> {
            Text(text = failureLine(photo.failure), style = style, color = MaterialTheme.colorScheme.error)
            (photo.failure as? ScanFailure.Error)?.let {
                Text(
                    text = errorMessage(it.code),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        PhotoStatus.Reading ->
            Text(
                text = stringResource(R.string.processing_photo_reading),
                style = style,
                color = MaterialTheme.colorScheme.primary,
            )

        PhotoStatus.Waiting ->
            Text(
                text = stringResource(R.string.processing_photo_waiting),
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
    }
}

@Composable
internal fun labelText(label: PhotoLabel): String? {
    val name = label.name?.trim()?.takeIf { it.isNotEmpty() }
    return when (label.confirmation) {
        ScanConfirmation.Transfer ->
            name?.let { stringResource(R.string.processing_label_transfer, it) }
                ?: stringResource(R.string.processing_label_transfer_alone)

        ScanConfirmation.Payment ->
            name?.let { stringResource(R.string.processing_label_payment, it) }
                ?: stringResource(R.string.processing_label_payment_alone)

        null -> name
    }
}

@Composable
private fun failureLine(failure: ScanFailure?): String = when (failure) {
    ScanFailure.Unreadable -> stringResource(R.string.processing_photo_blurry)
    ScanFailure.NoRows -> stringResource(R.string.processing_photo_no_rows)
    else -> stringResource(R.string.processing_photo_failed)
}

@Composable
private fun Steps(photo: ProcessingPhotoUi, detail: ScanDetail) {
    when {
        photo.status == PhotoStatus.Reading -> ReadingSteps(photo)

        photo.status == PhotoStatus.Done && detail == ScanDetail.Detailed -> {
            val lines = photo.lines ?: 0
            val read =
                if (photo.tagsFromHistory) {
                    R.plurals.processing_photo_read_in_tags
                } else {
                    R.plurals.processing_photo_read_in
                }
            Text(
                text = pluralStringResource(
                    read,
                    lines,
                    seconds(photo.readMillis ?: 0L),
                    lines,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = MaterialTheme.padding.extraSmall),
            )
        }

        else -> Unit
    }
}

@Composable
private fun ReadingSteps(photo: ProcessingPhotoUi) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodySmall
    val stage = photo.stage ?: ScanStage.Preparing
    Column(modifier = Modifier.padding(top = MaterialTheme.padding.extraSmall)) {
        ScanStage.entries.forEach { step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.widthIn(min = StepMarkWidth).padding(end = StepGap),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    StepMark(step, stage)
                }
                Text(text = stepText(step, stage, photo.lines), style = style, color = muted)
            }
        }
        photo.secondsLeft?.let {
            Text(text = stringResource(R.string.processing_photo_seconds_left, it), style = style, color = muted)
        }
    }
}

@Composable
private fun StepMark(step: ScanStage, stage: ScanStage) {
    val style = MaterialTheme.typography.bodySmall
    when {
        step < stage -> Text(text = STEP_DONE, style = style, color = MaterialTheme.akonColors.good)
        step == stage -> CircularProgressIndicator(modifier = Modifier.size(StepSpinner), strokeWidth = StepStroke)
        else -> Text(text = STEP_LATER, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun stepText(step: ScanStage, stage: ScanStage, lines: Int?): String = when (step) {
    ScanStage.Preparing -> stringResource(R.string.processing_step_preparing)

    ScanStage.FindingText ->
        if (lines != null && stage > step) {
            pluralStringResource(R.plurals.processing_step_found_lines, lines, lines)
        } else {
            stringResource(R.string.processing_step_finding)
        }

    ScanStage.UnderstandingRows -> stringResource(R.string.processing_step_understanding)

    ScanStage.MatchingTags -> stringResource(R.string.processing_step_matching)
}

@Composable
private fun Technical(photo: ProcessingPhotoUi) {
    val timings = photo.timings
    val lines =
        when (photo.status) {
            PhotoStatus.Done -> timings?.let { doneLines(it) }
            PhotoStatus.Failed -> timings?.let { failedLines(it) }
            PhotoStatus.Reading -> readingLines(photo)
            PhotoStatus.Waiting -> null
        } ?: return
    Surface(
        shape = TechShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.padding.small)
            .testTag(TestTags.SCAN_PROCESSING_TECH_PREFIX + photo.number),
    ) {
        Text(
            text = lines.joinToString(LINE_BREAK),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(MaterialTheme.padding.small),
        )
    }
}

@Composable
private fun doneLines(timings: ScanTimings): List<String> {
    val ocr = timings.ocr
    val times =
        stringResource(
            R.string.processing_tech_times,
            ocr?.let { seconds(it.prepMillis) } ?: stringResource(R.string.processing_tech_unknown),
            ocr?.let { seconds(it.detectMillis) } ?: stringResource(R.string.processing_tech_unknown),
            ocr?.let { seconds(it.recognizeMillis) } ?: stringResource(R.string.processing_tech_unknown),
            timings.parseMillis?.let(::seconds) ?: stringResource(R.string.processing_tech_unknown),
            timings.tagsMillis?.let(::seconds) ?: stringResource(R.string.processing_tech_unknown),
        )
    return listOfNotNull(times, ocr?.let { sizeLine(it, timings) }, ocr?.let { modelLine(it.model, it.threads) })
}

@Composable
private fun failedLines(timings: ScanTimings): List<String> {
    val ocr = timings.ocr
    val median = timings.median
    val below = timings.unreadableBelow
    val reading =
        if (median != null && below != null) {
            stringResource(
                R.string.processing_tech_blurry,
                ocr?.let { seconds(it.detectMillis) } ?: stringResource(R.string.processing_tech_unknown),
                timings.lines,
                confidence(median),
                confidence(below),
            )
        } else {
            stringResource(R.string.processing_tech_failed, timings.lines, confidence(timings.meanConfidence))
        }
    return listOfNotNull(reading, ocr?.let { sizeModelLine(it) })
}

@Composable
private fun readingLines(photo: ProcessingPhotoUi): List<String>? {
    val ocr = photo.timings?.ocr ?: return null
    return listOf(
        stringResource(
            R.string.processing_tech_times_reading,
            seconds(ocr.prepMillis),
            seconds(ocr.detectMillis),
            seconds(ocr.recognizeMillis),
        ),
        sizeModelLine(ocr),
    )
}

@Composable
private fun sizeModelLine(ocr: OcrStats): String = stringResource(
    R.string.processing_tech_size_model,
    ocr.sourceWidth,
    ocr.sourceHeight,
    ocr.detectorSide,
    stringResource(
        if (ocr.model ==
            OcrModel.Small
        ) {
            R.string.processing_model_small
        } else {
            R.string.processing_model_tiny
        },
    ),
    ocr.threads,
)

@Composable
private fun sizeLine(ocr: OcrStats, timings: ScanTimings): String = stringResource(
    R.string.processing_tech_size,
    ocr.sourceWidth,
    ocr.sourceHeight,
    ocr.detectorSide,
    timings.lines,
    confidence(timings.meanConfidence),
)

@Composable
private fun modelLine(model: OcrModel, threads: Int): String = stringResource(
    R.string.processing_tech_model,
    stringResource(if (model == OcrModel.Small) R.string.processing_model_small else R.string.processing_model_tiny),
    threads,
)

private fun seconds(millis: Long): String = String.format(Locale.US, SECONDS_FORMAT, millis / MILLIS_PER_SECOND)

private fun confidence(value: Double?): String =
    value?.let { String.format(Locale.US, CONFIDENCE_FORMAT, it) } ?: STEP_LATER
