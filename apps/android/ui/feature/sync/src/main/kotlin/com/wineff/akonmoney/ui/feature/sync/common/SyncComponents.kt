package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R

private const val LIGHT_SURFACE_LUMINANCE = 0.5f
private val HeroSize = 88.dp
private val HeroIconSize = 44.dp
private val HeroShape = RoundedCornerShape(28.dp)
private val NoteShape = RoundedCornerShape(12.dp)
private val ButtonMinHeight = 48.dp
private val ProgressSize = 18.dp
private val ProgressStroke = 2.dp
private const val POP_START = 0.6f
private const val TINT_ALPHA = 0.18f

@Composable
fun SyncPage(
    title: String,
    onBack: (() -> Unit)?,
    snackbarHost: (@Composable () -> Unit)? = null,
    listTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = { scrollBehavior -> AppBar(title = title, navigateUp = onBack, scrollBehavior = scrollBehavior) },
        snackbarHost = { snackbarHost?.invoke() },
        keyboardAware = true,
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.medium)
                    .then(if (listTag != null) Modifier.testTag(listTag) else Modifier)
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(bottom = MaterialTheme.padding.large),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                content = content,
            )
        }
    }
}

@Composable
fun Hero(icon: ImageVector, modifier: Modifier = Modifier, tone: NoteTone = NoteTone.Info) {
    val (container, content) = toneColors(tone)
    val scale = remember { Animatable(POP_START) }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    Box(modifier = modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.medium), Alignment.Center) {
        Surface(shape = HeroShape, color = container, contentColor = content, modifier = Modifier.scale(scale.value)) {
            Box(modifier = Modifier.size(HeroSize), contentAlignment = Alignment.Center) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(HeroIconSize))
            }
        }
    }
}

@Composable
fun Headline(text: String, modifier: Modifier = Modifier, center: Boolean = true) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.headlineSmall,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
    )
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, center: Boolean = false, color: Color? = null) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium,
        color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
    )
}

@Composable
fun Bullet(icon: ImageVector, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.extraSmall),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

enum class NoteTone { Info, Warning, Danger, Good, Neutral }

@Composable
fun cardColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.surface.luminance() >
        LIGHT_SURFACE_LUMINANCE
    ) {
        colors.surfaceContainer
    } else {
        colors.surfaceContainerHighest
    }
}

@Composable
fun toneColors(tone: NoteTone): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (tone) {
        NoteTone.Info -> colors.primaryContainer to colors.onPrimaryContainer
        NoteTone.Warning -> MaterialTheme.akonColors.warn.copy(alpha = TINT_ALPHA) to MaterialTheme.akonColors.warn
        NoteTone.Danger -> colors.errorContainer to colors.onErrorContainer
        NoteTone.Good -> MaterialTheme.akonColors.good.copy(alpha = TINT_ALPHA) to MaterialTheme.akonColors.good
        NoteTone.Neutral -> cardColor() to colors.onSurfaceVariant
    }
}

@Composable
fun NoteCard(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    tone: NoteTone = NoteTone.Warning,
    icon: ImageVector = SyncIcons.Warning,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val (container, accent) =
        when (tone) {
            NoteTone.Info -> cardColor() to colors.primary
            NoteTone.Warning -> cardColor() to MaterialTheme.akonColors.warn
            NoteTone.Danger -> colors.errorContainer to colors.onErrorContainer
            NoteTone.Good -> colors.secondaryContainer to colors.onSecondaryContainer
            NoteTone.Neutral -> cardColor() to colors.onSurfaceVariant
        }
    Surface(shape = NoteShape, color = container, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = accent)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                title?.let {
                    Text(text = it, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                }
                Text(text = text, style = MaterialTheme.typography.bodyMedium, color = contentColorOf(tone))
                content()
            }
        }
    }
}

@Composable
private fun contentColorOf(tone: NoteTone): Color = when (tone) {
    NoteTone.Danger -> MaterialTheme.colorScheme.onErrorContainer
    NoteTone.Good -> MaterialTheme.colorScheme.onSecondaryContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    busyText: String? = null,
    testTag: String? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = ButtonMinHeight).tagged(testTag),
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = ProgressStroke)
            Text(text = busyText ?: text, modifier = Modifier.padding(start = MaterialTheme.padding.small))
        } else {
            Text(text = text, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = ButtonMinHeight).tagged(testTag),
    ) {
        Text(text = text, textAlign = TextAlign.Center)
    }
}

fun Modifier.tagged(tag: String?): Modifier = if (tag == null) this else this.testTag(tag)

@Composable
fun ErrorLine(code: ErrorCode?, modifier: Modifier = Modifier) {
    if (code == null) return
    Text(
        text = errorMessage(code),
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
fun NameField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(text = label) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { { Text(text = it) } },
        keyboardOptions =
        KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
        ),
        modifier = modifier.fillMaxWidth().tagged(testTag),
    )
}

@Composable
fun SecretField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
    testTag: String? = null,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = state,
        label = { Text(text = label) },
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { { Text(text = it) } },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = secretKeyboard(imeAction),
        onKeyboardAction = onDone?.let { done -> KeyboardActionHandler { done() } },
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) SyncIcons.VisibilityOff else SyncIcons.Visibility,
                    contentDescription =
                    stringResource(if (visible) R.string.sync_hide_passphrase else R.string.sync_show_passphrase),
                )
            }
        },
        modifier = modifier.fillMaxWidth().shakeOn(error).tagged(testTag),
    )
}

fun secretKeyboard(imeAction: ImeAction): KeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
    imeAction = imeAction,
)

@Composable
fun FormColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().padding(top = MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}
