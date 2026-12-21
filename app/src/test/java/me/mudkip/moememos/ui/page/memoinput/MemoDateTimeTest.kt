package me.mudkip.moememos.ui.page.memoinput

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class MemoDateTimeTest {
    @Test fun instantToUtcDateMillisUsesLocalCalendarDateAcrossTimeZones() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val instant = Instant.parse("2025-05-09T16:30:45Z") // 2025-05-10 01:30:45 +09:00

        val utcDateMillis = instantToUtcDateMillis(instant, tokyo)
        val expectedMillis = LocalDate.of(2025, 5, 10).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        assertEquals(expectedMillis, utcDateMillis)
    }

    @Test fun combineDateAndTimePreservesSecondsWhenTimeUnchangedAndZerosWhenChanged() {
        val losAngeles = ZoneId.of("America/Los_Angeles") // UTC-7 in May
        val initial = Instant.parse("2025-05-10T02:15:42Z") // 2025-05-09 19:15:42 -07:00
        val newDateMillis = LocalDate.of(2025, 5, 12).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        val dateOnlyChanged = combineDateAndTime(newDateMillis, hour = 19, minute = 15, initialInstant = initial, zoneId = losAngeles)
        assertEquals(Instant.parse("2025-05-13T02:15:42Z"), dateOnlyChanged)

        val timeChanged = combineDateAndTime(newDateMillis, hour = 8, minute = 30, initialInstant = initial, zoneId = losAngeles)
        assertEquals(Instant.parse("2025-05-12T15:30:00Z"), timeChanged)
    }
}
