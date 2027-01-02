package com.wineff.akonmoney.ui.core.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagReasonPart
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private const val SET_COUNT = 8
private const val ONE_COUNT = 3

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SuggestedReasonTextTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(reason: TagReason): String {
        var shown = ""
        compose.setContent { shown = suggestedReasonText(reason) }
        compose.waitForIdle()
        return shown
    }

    @Test
    fun `a merged reason names the tag name and what usually goes with it`() {
        val merged = TagReason.Merged(listOf(TagReasonPart.TagName, TagReasonPart.Companions(listOf("CC Payment"))))
        assertEquals("Suggested · your tag name · usually with CC Payment", text(merged))
    }

    @Test
    fun `every part of a merged reason is said in order`() {
        val merged =
            TagReason.Merged(
                listOf(
                    TagReasonPart.TagName,
                    TagReasonPart.Companions(listOf("CC Payment", "Games")),
                    TagReasonPart.LearnedPayee("ZED", SET_COUNT, set = true),
                ),
            )
        assertEquals(
            "Suggested · your tag name · usually with CC Payment, Games · you used these for ZED (8 times)",
            text(merged),
        )
    }

    @Test
    fun `a merged reason without companions names the payee's one tag`() {
        val merged =
            TagReason.Merged(listOf(TagReasonPart.TagName, TagReasonPart.LearnedPayee("ZED", ONE_COUNT)))
        assertEquals("Suggested · your tag name · you used this for ZED (3 times)", text(merged))
    }
}
