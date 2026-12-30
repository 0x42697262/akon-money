package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.ui.core.components.AdaptiveSheetContent
import com.wineff.akonmoney.ui.core.components.addbutton.TabFrame
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddChooserContent
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import com.wineff.akonmoney.ui.feature.editor.add.ScanSourceContent
import com.wineff.akonmoney.ui.feature.editor.edit.EditActions
import com.wineff.akonmoney.ui.feature.editor.edit.EditContent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val DRAFT_LARGE_TEXT_SCALE = 2f
private const val DRAFT_LARGE_TEXT_QUALIFIERS = "w360dp-h1600dp-xhdpi"
private val ROW = DraftTarget("scan-1", rowId = 3, position = 2, count = 10)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class DraftScreenshotTest {
    @Test
    fun editRowDraft() = capture("draft-edit-row") {
        EditContent(
            state = s4State(showIds = true).copy(target = ROW, info = null),
            actions = EditActions(),
            snackbarHostState = remember { SnackbarHostState() },
        )
    }

    @Test
    fun editRowDraftMenu() = capture("draft-edit-row-menu") {
        EditContent(
            state = s4State(showIds = false).copy(target = ROW, info = null),
            actions = EditActions(),
            snackbarHostState = remember { SnackbarHostState() },
            menuExpanded = true,
        )
    }

    @Test
    @Config(fontScale = DRAFT_LARGE_TEXT_SCALE, qualifiers = DRAFT_LARGE_TEXT_QUALIFIERS)
    fun newRowDraftLargeText() = capture("draft-new-row-200") {
        EditContent(
            state = s4State(showIds = false).copy(isNew = true, target = DraftTarget("scan-1"), info = null),
            actions = EditActions(),
            snackbarHostState = remember { SnackbarHostState() },
        )
    }

    @Test
    fun quickAddDraft() = capture("draft-quick-add") {
        Sheet { AddContent(state = s3State().copy(draftMode = true), actions = AddActions()) }
    }

    @Test
    fun addChooser() = capture("add-chooser") { Sheet { AddChooserContent(onScan = {}, onAddExpense = {}) } }

    @Test
    @Config(fontScale = DRAFT_LARGE_TEXT_SCALE, qualifiers = DRAFT_LARGE_TEXT_QUALIFIERS)
    fun addChooserLargeText() = capture("add-chooser-200") {
        Sheet { AddChooserContent(onScan = {}, onAddExpense = {}) }
    }

    @Test
    fun addChooserOverTheBarLight() = capture("add-button-sheet-open-light") { ChooserOverTheBar() }

    @Test
    fun addChooserOverTheBarDark() = capture("add-button-sheet-open-dark", ThemeMode.Dark) { ChooserOverTheBar() }

    @Composable
    private fun ChooserOverTheBar() {
        Box(modifier = Modifier.fillMaxSize()) {
            TabFrame(
                selected = Route.Home,
                onSelect = {},
                barVisible = true,
                dialOpen = false,
                onAdd = {},
                onDismissDial = {},
                onOption = {},
                modifier = Modifier.fillMaxSize(),
            ) { Box(modifier = Modifier.fillMaxSize()) }
            Sheet { AddChooserContent(onScan = {}, onAddExpense = {}) }
        }
    }

    @Test
    fun scanSource() = capture("scan-source") { Sheet { ScanSourceContent(onSource = {}, onBack = {}) } }

    @Test
    @Config(fontScale = DRAFT_LARGE_TEXT_SCALE, qualifiers = DRAFT_LARGE_TEXT_QUALIFIERS)
    fun scanSourceLargeText() = capture("scan-source-200") { Sheet { ScanSourceContent(onSource = {}, onBack = {}) } }

    @Composable
    private fun Sheet(content: @Composable () -> Unit) {
        AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) { content() }
    }

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }
}
