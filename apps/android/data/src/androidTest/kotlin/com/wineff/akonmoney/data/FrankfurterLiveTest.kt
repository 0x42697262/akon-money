package com.wineff.akonmoney.data

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.data.rates.FrankfurterRateSource
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val LIVE_DB_NAME = "frankfurter-live-test.db"
private const val LOG_TAG = "FrankfurterLiveTest"
private val TAX_DAY: LocalDate = LocalDate.parse("2025-04-15")
private val EASTER_SATURDAY: LocalDate = LocalDate.parse("2025-04-19")
private val MAUNDY_THURSDAY: LocalDate = LocalDate.parse("2025-04-17")
private const val ECB_USD_PHP_ON_TAX_DAY = "56.991"

@RunWith(AndroidJUnit4::class)
class FrankfurterLiveTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-15T04:00:00Z"), ZoneId.of("Asia/Manila"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var layer: DataLayer? = null

    @Before
    fun freshDatabase() {
        context.deleteDatabase(LIVE_DB_NAME)
    }

    @After
    fun cleanUp() {
        layer?.close()
        scope.cancel()
        context.deleteDatabase(LIVE_DB_NAME)
    }

    @Test
    fun theRealFrankfurterReturnsTheOfficialUsdToPhpRateOfThatDay() = runTest {
        val fetched = FrankfurterRateSource().fetch("USD", "PHP", TAX_DAY)
        Log.i(LOG_TAG, "source USD->PHP $TAX_DAY rate=${fetched.rate} published=${fetched.publishedOn}")

        assertTrue(BigDecimal(fetched.rate) > BigDecimal.ZERO)
        assertEquals(ECB_USD_PHP_ON_TAX_DAY, fetched.rate)
        assertEquals(TAX_DAY, fetched.publishedOn)
    }

    @Test
    fun theRealFrankfurterAnswersAHolidayWithTheLastEarlierFix() = runTest {
        val fetched = FrankfurterRateSource().fetch("USD", "PHP", EASTER_SATURDAY)
        Log.i(LOG_TAG, "source USD->PHP $EASTER_SATURDAY rate=${fetched.rate} published=${fetched.publishedOn}")

        assertTrue(BigDecimal(fetched.rate) > BigDecimal.ZERO)
        assertEquals(MAUNDY_THURSDAY, fetched.publishedOn)
    }

    @Test
    fun theCurrencyRepositoryResolvesAnOfficialRateThroughTheRealSource() = runTest {
        val data =
            DataLayer(context, scope, FrankfurterRateSource(), Dispatchers.IO, clock, LIVE_DB_NAME).also { layer = it }

        val resolution = data.currency.rateFor("USD", TAX_DAY)
        Log.i(LOG_TAG, "repository USD->PHP $TAX_DAY $resolution")

        val resolved = assertIs<RateResolution.Resolved>(resolution)
        assertTrue(BigDecimal(resolved.rate.rate) > BigDecimal.ZERO)
        assertEquals(RateOrigin.Ecb, resolved.rate.source)
        assertEquals(TAX_DAY, resolved.rate.date)
    }
}
