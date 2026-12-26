package com.wineff.akonmoney.ui.feature.sync.common

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.breakableFileName
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R

private val RingSize = 112.dp
private val RingStroke = 8.dp
private val CheckSize = 96.dp
private val CheckIconSize = 48.dp
private val ChipShape = RoundedCornerShape(8.dp)
private val ChipIconSize = 14.dp
private const val CHECK_START = 0.5f
private const val ENTER_SCALE = 0.92f
private val CardShape = RoundedCornerShape(16.dp)
private val ChipVerticalPadding = 6.dp
private val ChipHorizontalPadding = 12.dp

@Composable
fun FirstSyncPage(sync: FirstSync, onRetry: () -> Unit, onDone: () -> Unit) {
    BackHandler(enabled = sync is FirstSync.Running) {}
    SyncPage(title = stringResource(R.string.sync_title), onBack = null, listTag = TestTags.SYNC_FIRST_SYNC) {
        AnimatedContent(
            targetState = sync,
            contentKey = { it.javaClass },
            transitionSpec = { (fadeIn() + scaleIn(initialScale = ENTER_SCALE)).togetherWith(fadeOut()) },
        ) { current ->
            when (current) {
                is FirstSync.Running -> FirstSyncRunning(current)
                is FirstSync.Done -> FirstSyncDone(current, onDone)
                is FirstSync.Failed -> FirstSyncFailed(current, onRetry, onDone)
            }
        }
    }
}

@Composable
private fun FirstSyncRunning(sync: FirstSync.Running) {
    val upload = sync.direction == FirstSyncDirection.Upload
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Box(
            modifier = Modifier.padding(top = MaterialTheme.padding.large).size(RingSize),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(RingSize), strokeWidth = RingStroke)
            Icon(
                imageVector = if (upload) SyncIcons.CloudUpload else SyncIcons.CloudDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        val title = if (upload) R.string.sync_first_upload_title else R.string.sync_first_download_title
        Headline(text = stringResource(title))
        Body(text = stringResource(R.string.sync_first_keep_open), center = true)
        Steps(upload)
    }
}

@Composable
private fun Steps(upload: Boolean) {
    val steps =
        if (upload) {
            listOf(
                SyncIcons.Lock to R.string.sync_first_step_encrypt,
                SyncIcons.CloudUpload to R.string.sync_first_step_upload,
                SyncIcons.CheckCircle to R.string.sync_first_step_check,
            )
        } else {
            listOf(
                SyncIcons.CloudDownload to R.string.sync_first_step_download,
                SyncIcons.Lock to R.string.sync_first_step_decrypt,
                SyncIcons.Sync to R.string.sync_first_step_merge,
            )
        }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        steps.forEachIndexed { index, (icon, step) ->
            Box(modifier = Modifier.revealInTurn(index)) { Bullet(icon = icon, text = stringResource(step)) }
        }
    }
}

@Composable
private fun BigCheck() {
    val scale = remember { Animatable(CHECK_START) }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.large),
        contentAlignment = Alignment.Center,
    ) {
        val (container, content) = toneColors(NoteTone.Good)
        Surface(shape = CircleShape, color = container, modifier = Modifier.scale(scale.value)) {
            Box(modifier = Modifier.size(CheckSize), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AkonIcons.Check,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(CheckIconSize),
                )
            }
        }
    }
}

@Composable
private fun FirstSyncDone(sync: FirstSync.Done, onDone: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        BigCheck()
        Headline(text = stringResource(doneTitle(sync)))
        Body(text = stringResource(R.string.sync_first_done_body), center = true)
        ArrivalNote(sync.arrival)
        PrivacyCards()
        PrimaryButton(text = stringResource(R.string.sync_done), onClick = onDone, testTag = TestTags.SYNC_DONE)
    }
}

private fun doneTitle(sync: FirstSync.Done): Int = when {
    sync.arrival is Arrival.Recovered -> R.string.sync_first_done_recovered
    sync.direction == FirstSyncDirection.Upload -> R.string.sync_first_done_upload
    else -> R.string.sync_first_done_download
}

@Composable
private fun FirstSyncFailed(sync: FirstSync.Failed, onRetry: () -> Unit, onDone: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Hero(icon = SyncIcons.SyncProblem, tone = NoteTone.Danger)
        Headline(text = stringResource(R.string.sync_first_failed_title))
        Body(text = errorMessage(sync.code), center = true)
        Body(text = stringResource(R.string.sync_first_failed_body), center = true)
        ArrivalNote(sync.arrival)
        PrimaryButton(text = stringResource(R.string.sync_try_again), onClick = onRetry, testTag = TestTags.SYNC_RETRY)
        SecondaryButton(text = stringResource(R.string.sync_done), onClick = onDone, testTag = TestTags.SYNC_DONE)
    }
}

@Composable
fun ArrivalNote(arrival: Arrival) {
    when (arrival) {
        is Arrival.Joined ->
            NoteCard(
                text =
                arrival.backupFileName?.let {
                    stringResource(R.string.sync_arrival_joined_backup, breakableFileName(it))
                }
                    ?: stringResource(R.string.sync_arrival_joined),
                tone = NoteTone.Info,
                icon = SyncIcons.Backup,
            )

        is Arrival.Rejoined -> RejoinSummary(arrival)

        Arrival.CompletedEmptyAccount ->
            NoteCard(
                text = stringResource(R.string.sync_arrival_completed),
                tone = NoteTone.Info,
                icon = AkonIcons.Info,
            )

        is Arrival.Recovered -> arrival.then?.let { ArrivalNote(it) }

        Arrival.Created -> Unit
    }
}

@Composable
fun RejoinSummary(arrival: Arrival.Rejoined) {
    val lines =
        listOfNotNull(
            arrival.kept.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.sync_rejoin_kept, it.toCount(), it)
            },
            arrival.replaced.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.sync_rejoin_replaced, it.toCount(), it)
            },
            arrival.clamped.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.sync_rejoin_clamped, it.toCount(), it)
            },
        )
    NoteCard(
        title = stringResource(R.string.sync_rejoin_title),
        text = lines.ifEmpty { listOf(stringResource(R.string.sync_rejoin_nothing)) }
            .joinToString(separator = stringResource(R.string.sync_line_break)),
        tone = NoteTone.Good,
        icon = SyncIcons.Sync,
        modifier = Modifier.testTag(TestTags.SYNC_REJOIN_SUMMARY),
    )
}

private fun Long.toCount(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

@Composable
fun PrivacyCards() {
    Column(
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        modifier = Modifier.fillMaxWidth(),
    ) {
        PrivacyCard(
            title = stringResource(R.string.sync_privacy_sees),
            chips = listOf(R.string.sync_privacy_when, R.string.sync_privacy_size, R.string.sync_privacy_devices),
            locked = false,
        )
        PrivacyCard(
            title = stringResource(R.string.sync_privacy_never),
            chips =
            listOf(
                R.string.sync_privacy_amounts,
                R.string.sync_privacy_notes,
                R.string.sync_privacy_tags,
                R.string.sync_privacy_passphrase,
            ),
            locked = true,
        )
    }
}

@Composable
private fun PrivacyCard(title: String, chips: List<Int>, locked: Boolean) {
    Surface(
        shape = CardShape,
        color = cardColor(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (locked) SyncIcons.Lock else SyncIcons.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(text = title, style = MaterialTheme.typography.titleSmall)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                chips.forEach { chip -> PrivacyChip(stringResource(chip), locked) }
            }
        }
    }
}

@Composable
private fun PrivacyChip(label: String, locked: Boolean) {
    Surface(
        shape = ChipShape,
        color =
        if (locked) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            cardColor()
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = ChipHorizontalPadding, vertical = ChipVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (locked) {
                Icon(imageVector = SyncIcons.Lock, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            }
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
