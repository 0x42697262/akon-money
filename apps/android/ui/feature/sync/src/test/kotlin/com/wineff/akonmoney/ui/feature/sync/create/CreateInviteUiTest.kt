package com.wineff.akonmoney.ui.feature.sync.create

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.SERVER
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

private const val INVITE_INVALID = "This server needs a valid invite code."
private const val REGISTRATION_CLOSED = "This server isn’t taking new accounts."
private const val INVITE_OPTIONAL = "Only if the server’s owner gave you one"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CreateInviteUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var view: View

    private fun showForm(error: ErrorCode? = null) {
        composeRule.setContent {
            view = LocalView.current
            AkonTheme {
                CreateAccountContent(
                    CreateState("juan", CreateStage.Form(error = error)),
                    CreateFields(TextFieldState(), TextFieldState(), TextFieldState(), TextFieldState("ABCDE")),
                    SERVER,
                    CreateActions(),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun count(text: String, vararg insideTags: String): Int {
        val matcher =
            insideTags.fold(hasText(text, substring = true)) { found, tag -> found and hasAnyAncestor(hasTestTag(tag)) }
        return composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size
    }

    @Test
    fun `the invite field says it is optional`() {
        showForm()
        assertEquals(1, count(INVITE_OPTIONAL, TestTags.SYNC_INVITE_CODE))
    }

    @Test
    fun `a refused invite code says why at the invite field, and only there`() {
        showForm(ErrorCode.SyncInviteInvalid)
        assertEquals(1, count(INVITE_INVALID, TestTags.SYNC_INVITE_CODE))
        assertEquals(1, count(INVITE_INVALID))
        assertEquals(0, count(INVITE_OPTIONAL))
    }

    @Test
    fun `a server that takes no new accounts is said once above Create, at no field`() {
        showForm(ErrorCode.SyncRegistrationClosed)
        assertEquals(1, count(REGISTRATION_CLOSED))
        assertEquals(0, count(REGISTRATION_CLOSED, TestTags.SYNC_INVITE_CODE))
        assertEquals(0, count(REGISTRATION_CLOSED, TestTags.SYNC_ACCOUNT_NAME))
        assertEquals(1, count(INVITE_OPTIONAL, TestTags.SYNC_INVITE_CODE))
    }

    @Test
    fun `the invite field asks for capital ascii letters without autocorrect`() {
        showForm()
        composeRule.onNodeWithTag(TestTags.SYNC_INVITE_CODE, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        val info = EditorInfo()
        val focused = view.rootView.findFocus() ?: view
        assertNotNull(focused.onCreateInputConnection(info))
        assertEquals(InputType.TYPE_CLASS_TEXT, info.inputType and InputType.TYPE_MASK_CLASS)
        assertNotEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        assertEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertNotEquals(0, info.imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII)
        assertEquals(EditorInfo.IME_ACTION_NEXT, info.imeOptions and EditorInfo.IME_MASK_ACTION)
    }
}
