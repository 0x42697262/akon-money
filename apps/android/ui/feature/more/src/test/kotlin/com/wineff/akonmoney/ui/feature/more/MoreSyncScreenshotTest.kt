package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.more.about.AboutContent
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val NOTICES =
    listOf(
        ThirdPartyNotice(
            "curve25519-dalek",
            "BSD-3-Clause",
            "Copyright (c) 2016-2021 isis agora lovecruft.\nRedistribution and use in source and binary forms, " +
                "with or without modification, are permitted.",
        ),
        ThirdPartyNotice("subtle", "BSD-3-Clause", "Copyright (c) 2016-2017 Isis Agora Lovecruft, Henry de Valence."),
        ThirdPartyNotice("SecLists passwords blocklist", "MIT", "Copyright (c) 2018 Daniel Miessler"),
    )

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class MoreSyncScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun More(sync: SyncSummary) = MoreContent(
        state = MoreState(
            load = LoadState.Content,
            expenseCount = 2_814,
            tagCount = 48,
            categoryCount = 9,
            sync = sync,
        ),
        actions = MoreActions(),
        versionName = "1.0.0",
        showGallery = false,
    )

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/sync-more-$name.png") { AkonTheme(themeMode = theme) { content() } }
    }

    @Test
    fun syncOff() = capture("off") { More(SyncSummary.Off) }

    @Test
    fun syncWaiting() = capture("waiting") { More(SyncSummary.Waiting(3)) }

    @Test
    fun syncPausedLight() = capture("paused-light", ThemeMode.Light) { More(SyncSummary.Paused) }

    @Test
    @Config(fontScale = 2f)
    fun syncUpToDateLargeText() = capture("up-to-date-font-200") { More(SyncSummary.UpToDate) }

    @Test
    fun aboutWithNotices() =
        capture("about-notices") { AboutContent(AboutVersion("1.0.0-next", 1_000_000), onBack = {}, notices = NOTICES) }

    @Test
    fun aboutNoticeText() {
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                AboutContent(AboutVersion("1.0.0-next", 1_000_000), onBack = {}, notices = NOTICES)
            }
        }
        composeRule.onNodeWithTag(TestTags.ABOUT_LIST)
            .performScrollToNode(hasTestTag(TestTags.ABOUT_NOTICE_PREFIX + "curve25519-dalek"))
        composeRule.onNodeWithTag(TestTags.ABOUT_NOTICE_PREFIX + "curve25519-dalek").performClick()
        composeRule.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/sync-more-about-notice-text.png")
    }
}
