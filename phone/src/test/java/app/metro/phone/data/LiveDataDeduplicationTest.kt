package app.metro.phone.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveDataDeduplicationTest {
    @Test
    fun `deduplicateEvents collapses synced calendar duplicates and preserves location`() {
        val t1 = 1_764_923_400_000L // 04:30 today
        val t2 = t1 + 3_600_000L * 4 // 08:30 today
        val t3 = t1 + 86_400_000L // 04:30 tomorrow
        val raw = listOf(
            CalendarAgendaSource.RawCalendarEvent("TAKE YOUR MULTIVITAMIN BABY", t1, "04:30", "", false),
            CalendarAgendaSource.RawCalendarEvent("take your multivitamin baby", t1 + 5_000L, "04:30", "Kitchen", false),
            CalendarAgendaSource.RawCalendarEvent("MATH 1142 Lecture", t2, "08:30", "FST C3", false),
            CalendarAgendaSource.RawCalendarEvent("TAKE YOUR MULTIVITAMIN BABY", t3, "Sun 6 04:30", "", false),
        )
        val deduped = CalendarAgendaSource.deduplicateEvents(raw, limit = 8)
        assertEquals(3, deduped.size)
        assertEquals("TAKE YOUR MULTIVITAMIN BABY", deduped[0].title)
        assertEquals("Kitchen", deduped[0].location)
        assertEquals("MATH 1142 Lecture", deduped[1].title)
        assertEquals("Sun 6 04:30", deduped[2].timeLabel)
    }

    @Test
    fun `formatCityDisplay avoids repeating city name as admin1`() {
        assertEquals("Port of Spain, TT", WeatherSource.formatCityDisplay("Port of Spain", "Port of Spain", "TT"))
        assertEquals("Tokyo, JP", WeatherSource.formatCityDisplay("Tokyo", "Tokyo", "JP"))
        assertEquals("Austin, Texas", WeatherSource.formatCityDisplay("Austin", "Texas", "US"))
        assertEquals("Singapore", WeatherSource.formatCityDisplay("Singapore", "Singapore", ""))
    }

    @Test
    fun `sanitizeDisplayCity cleans legacy saved duplicate strings`() {
        assertEquals("Port of Spain", WeatherSource.sanitizeDisplayCity("Port of Spain, Port of Spain"))
        assertEquals("New York, NY", WeatherSource.sanitizeDisplayCity("New York, NY"))
        assertEquals("London", WeatherSource.sanitizeDisplayCity("London, london"))
    }
}
