package com.openfinance360.admin

import com.openfinance360.asset.missesWeekday
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class PriceCatchUpTest {
    private val paris = ZoneId.of("Europe/Paris")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = ZonedDateTime.of(y, m, d, h, min, 0, 0, paris)

    @Test
    fun `previous slot of a weekday cron skips the weekend`() {
        // Monday 14/12/2026 12:50: the last slot is Friday 11/12 18:30 (missed if the PC was off).
        assertEquals(at(2026, 12, 11, 18, 30), Scheduler.previousSlot(Scheduler.DEFAULT_PRICE_CRON, at(2026, 12, 14, 12, 50)))
        // Monday after 18:30: today's slot.
        assertEquals(at(2026, 12, 14, 18, 30), Scheduler.previousSlot(Scheduler.DEFAULT_PRICE_CRON, at(2026, 12, 14, 19, 0)))
    }

    @Test
    fun `a gap counts only missed weekdays`() {
        assertFalse(missesWeekday(LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 14))) // Fri -> Mon
        assertFalse(missesWeekday(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10)))  // consecutive
        assertTrue(missesWeekday(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 14)))  // Thu -> Mon, Fri missing
    }
}
