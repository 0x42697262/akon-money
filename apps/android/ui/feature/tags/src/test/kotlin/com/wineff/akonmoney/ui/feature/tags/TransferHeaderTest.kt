package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private const val TRANSFERS = "Transfers"
private const val BANKING = "Banking"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class TransferHeaderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val tags =
        listOf(
            Tag(70, "Savings", "#5856D6", TRANSFERS, true),
            Tag(71, "Investments", "#5856D6", TRANSFERS, true),
            Tag(80, "ATM Fees", "#5856D6", BANKING, true),
            Tag(81, "Bank Fee", "#5856D6", "transfers ", true),
        )

    private fun headerTexts(category: String): List<String> = composeRule
        .onAllNodes(
            hasAnyAncestor(hasTestTag(TestTags.TAGS_HEADER_PREFIX + category)) and hasText("", substring = true),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty() }
        .map { it.text }

    @Test
    fun `a transfers-only category already named Transfers gets no second transfers label`() {
        val categories = listOf(TRANSFERS, BANKING, "transfers ")
        composeRule.setContent {
            AkonTheme {
                TagsContent(
                    state =
                    TagsState(
                        load = LoadState.Content,
                        sections = tagSections(tags, categories, emptyList(), emptyMap()),
                        tagCount = tags.size,
                    ),
                    actions = TagsActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }

        assertEquals(listOf(TRANSFERS), headerTexts(TRANSFERS))
        assertEquals(listOf("$BANKING · transfers"), headerTexts(BANKING))
        assertEquals(listOf("transfers "), headerTexts("transfers "))
    }
}
