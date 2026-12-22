package com.wineff.akonmoney

import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class SystemZoneClockTest {
    @Test
    fun `the clock follows a change of the device time zone`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Manila"))
            val clock = SystemZoneClock()
            assertEquals(ZoneId.of("Asia/Manila"), clock.zone)

            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))

            assertEquals(ZoneId.of("Europe/Berlin"), clock.zone)
            assertEquals(ZoneId.of("Europe/Berlin"), clock.withZone(ZoneId.of("Europe/Berlin")).zone)
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
