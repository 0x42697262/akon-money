package com.wineff.akonmoney.ui.feature.editor

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse

private const val LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class LargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `the Save key label stays on one line at 200 percent text`() {
        composeRule.setContent { AkonTheme { AddContent(state = s3State(), actions = AddActions()) } }

        val save = composeRule.onNodeWithText(resources.getString(R.string.editor_save), useUnmergedTree = true)
        assertFalse(save.textOverflows(singleLine = true), "the Save label wraps or is clipped")
    }
}
