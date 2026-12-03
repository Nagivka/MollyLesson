package ua.nagivka.mollylesson.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ScheduleLogicTest {
    @Test
    fun lessonsOnUsesExactDateForBilimClassAndWeekdayForManualLessons() {
        val date = LocalDate.parse("2026-12-03")
        val lessons = listOf(
            lesson("remote-today", date = date.toString(), source = ScheduleStore.SOURCE_BILIMCLASS),
            lesson("remote-other-day", date = "2026-12-04", source = ScheduleStore.SOURCE_BILIMCLASS),
            lesson("manual-weekly", day = date.dayOfWeek.value),
        )

        assertEquals(listOf("manual-weekly", "remote-today"), ScheduleLogic.lessonsOn(lessons, date).map { it.id })
    }

    @Test
    fun lessonsOnSortsValidTimesBeforeUnknownTimes() {
        val date = LocalDate.parse("2026-12-03")
        val lessons = listOf(
            lesson("late", day = date.dayOfWeek.value, start = "10:00"),
            lesson("unknown", day = date.dayOfWeek.value, start = ""),
            lesson("early", day = date.dayOfWeek.value, start = "8:00"),
        )

        assertEquals(listOf("early", "late", "unknown"), ScheduleLogic.lessonsOn(lessons, date).map { it.id })
    }

    @Test
    fun currentLessonEndIsExclusiveAndNextLessonStartsInclusivelyAfterNow() {
        val current = lesson("current", start = "08:00", end = "08:45")
        val next = lesson("next", start = "09:00", end = "09:45")

        assertEquals(current to null, ScheduleLogic.currentAndNext(listOf(current, next), LocalTime.parse("08:44")))
        assertEquals(null to next, ScheduleLogic.currentAndNext(listOf(current, next), LocalTime.parse("08:45")))
        assertEquals(current to null, ScheduleLogic.currentAndNext(listOf(current), LocalTime.parse("08:00")))
    }

    @Test
    fun singleDigitHoursAreParsedAndSortedCorrectly() {
        val date = LocalDate.parse("2026-12-03")
        val lessons = listOf(
            lesson("late", day = date.dayOfWeek.value, start = "10:00"),
            lesson("early", day = date.dayOfWeek.value, start = "8:00", end = "8:45"),
        )

        assertEquals(listOf("early", "late"), ScheduleLogic.lessonsOn(lessons, date).map { it.id })
        assertEquals("early", ScheduleLogic.currentAndNext(lessons, LocalTime.parse("08:15")).first?.id)
    }

    @Test
    fun mergeReplacesOnlyRequestedWeekAndKeepsManualLessons() {
        val monday = LocalDate.parse("2026-11-30")
        val oldThisWeek = lesson("old-this-week", date = "2026-12-01", source = ScheduleStore.SOURCE_BILIMCLASS)
        val otherWeek = lesson("other-week", date = "2026-12-08", source = ScheduleStore.SOURCE_BILIMCLASS)
        val manual = lesson("manual", day = 4)
        val incoming = lesson("new-this-week", date = "2026-12-03", source = "network")

        val merged = ScheduleLogic.mergeBilimClassWeek(
            listOf(oldThisWeek, otherWeek, manual),
            listOf(incoming),
            monday.plusDays(3),
        )

        assertEquals(setOf("new-this-week", "other-week", "manual"), merged.map { it.id }.toSet())
        assertEquals(ScheduleStore.SOURCE_BILIMCLASS, merged.first { it.id == "new-this-week" }.source)
        assertEquals("manual", merged.first { it.id == "manual" }.source)
    }

    @Test
    fun academicYearChangesAtSeptemberBoundary() {
        assertEquals(2025, ScheduleLogic.academicYear(LocalDate.parse("2026-08-31")))
        assertEquals(2026, ScheduleLogic.academicYear(LocalDate.parse("2026-09-01")))
    }

    private fun lesson(
        id: String,
        date: String? = null,
        day: Int = 4,
        start: String = "08:00",
        end: String = "08:45",
        source: String = "manual",
    ) = Lesson(
        id = id,
        subject = id,
        dayOfWeek = day,
        start = start,
        end = end,
        source = source,
        date = date,
    )
}
