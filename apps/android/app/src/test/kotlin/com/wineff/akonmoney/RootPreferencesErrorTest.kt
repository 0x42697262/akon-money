package com.wineff.akonmoney

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.shell.AkonApp
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val SYNTHETIC_FAILURE = "synthetic app_state read failure"
private const val WAIT_MILLIS = 5_000L
private const val HOME_TAB = "home"

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class RootPreferencesErrorTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a failing preferences read at the app root still shows the app with Home's error screen`() {
        val fake = FakeContainer()
        val refusing =
            object : PreferencesRepository by fake.preferences {
                override fun preferences(): Flow<Preferences> = flow { throw DomainError.Storage(SYNTHETIC_FAILURE) }
            }
        val container =
            object : AppContainer by fake {
                override val preferences: PreferencesRepository = refusing
            }

        compose.setContent { AkonApp(container) }

        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.NAV_PREFIX + HOME_TAB).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ERROR_SCREEN).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
