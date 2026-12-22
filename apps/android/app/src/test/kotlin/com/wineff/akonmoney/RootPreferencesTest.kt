package com.wineff.akonmoney

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.shell.RootPreferencesConstants
import com.wineff.akonmoney.shell.rootPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val SYNTHETIC_FAILURE = "synthetic app_state read failure"
private const val BACKOFF_STEPS = 8

private val STORED = Preferences(pureBlack = true)
private val STORED_LATER = Preferences(pureBlack = true, themeMode = ThemeMode.Dark)

@OptIn(ExperimentalCoroutinesApi::class)
class RootPreferencesTest {
    @Test
    fun `a read that fails once shows the defaults, then picks up the stored preferences`() = runTest {
        var reads = 0
        val source =
            flow {
                reads += 1
                if (reads == 1) throw DomainError.Storage(SYNTHETIC_FAILURE)
                emit(STORED)
            }

        val shown = rootPreferences(source).take(2).toList()

        assertEquals(listOf(Preferences(), STORED), shown)
        assertEquals(RootPreferencesConstants.FIRST_RETRY_DELAY_MILLIS, currentTime)
    }

    @Test
    fun `a failure after stored preferences were shown keeps them instead of the defaults`() = runTest {
        var reads = 0
        val source =
            flow {
                reads += 1
                if (reads == 1) {
                    emit(STORED)
                    throw DomainError.Storage(SYNTHETIC_FAILURE)
                }
                emit(STORED_LATER)
            }

        val shown = rootPreferences(source).take(2).toList()

        assertEquals(listOf(STORED, STORED_LATER), shown)
    }

    @Test
    fun `collecting again after stored preferences were shown never shows the defaults`() = runTest {
        var reads = 0
        val source =
            flow {
                reads += 1
                if (reads == 2) throw DomainError.Storage(SYNTHETIC_FAILURE)
                emit(if (reads == 1) STORED else STORED_LATER)
            }
        val root = rootPreferences(source)

        val first = root.first()
        val second = root.first()

        assertEquals(STORED to STORED_LATER, first to second)
    }

    @Test
    fun `retries back off by doubling up to the cap`() = runTest {
        val readTimes = mutableListOf<Long>()
        val source =
            flow<Preferences> {
                readTimes += currentTime
                if (readTimes.size <= BACKOFF_STEPS) throw DomainError.Storage(SYNTHETIC_FAILURE)
                emit(STORED)
            }

        rootPreferences(source).take(2).toList()

        val first = RootPreferencesConstants.FIRST_RETRY_DELAY_MILLIS
        val cap = RootPreferencesConstants.MAX_RETRY_DELAY_MILLIS
        val expected = (0 until BACKOFF_STEPS).map { step -> minOf(first shl step, cap) }
        assertEquals(expected, readTimes.zipWithNext { earlier, later -> later - earlier })
    }

    @Test
    fun `a failure that is not a domain error still crashes`() = runTest {
        val source = flow<Preferences> { error(SYNTHETIC_FAILURE) }

        assertFailsWith<IllegalStateException> { rootPreferences(source).toList() }
    }
}
