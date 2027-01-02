package com.wineff.akonmoney.ui.core.screenshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagReasonPart
import com.wineff.akonmoney.ui.core.components.SuggestedTagChip
import com.wineff.akonmoney.ui.core.components.suggestedReasonText
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val ZED = Tag(1, "Zed", "#AF52DE", "Other", false)
private val CC_PAYMENT = Tag(2, "CC Payment", "#5856D6", "Banking", false)
private val GAMES = Tag(3, "Games", "#FF9500", "Other", false)
private const val SET_COUNT = 8
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h900dp-xhdpi"
private val Gap = 8.dp
private val Edge = 16.dp

private val NAMED =
    TagReason.Merged(listOf(TagReasonPart.TagName, TagReasonPart.Companions(listOf(CC_PAYMENT.name))))
private val NAMED_AND_LEARNED =
    TagReason.Merged(
        listOf(
            TagReasonPart.TagName,
            TagReasonPart.Companions(listOf(CC_PAYMENT.name)),
            TagReasonPart.LearnedPayee("ZED", SET_COUNT, set = true),
        ),
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h400dp-xhdpi")
class SuggestedReasonScreenshotTest {
    @Test
    fun mergedLight() = capture("suggested-merged-light", ThemeMode.Light)

    @Test
    fun mergedDark() = capture("suggested-merged-dark", ThemeMode.Dark)

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun mergedLargeText() = capture("suggested-merged-200", ThemeMode.Light)

    private fun capture(name: String, theme: ThemeMode) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(Edge),
                        verticalArrangement = Arrangement.spacedBy(Gap),
                    ) {
                        Group(listOf(ZED, CC_PAYMENT), NAMED)
                        Group(listOf(ZED, CC_PAYMENT, GAMES), NAMED_AND_LEARNED)
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(tags: List<Tag>, reason: TagReason) {
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
            tags.forEach { SuggestedTagChip(tag = it, onClick = {}) }
        }
        Text(
            text = suggestedReasonText(reason),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
