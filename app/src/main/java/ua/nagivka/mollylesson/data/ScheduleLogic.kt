package ua.nagivka.mollylesson.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** Pure schedule operations shared by the app, widgets, and unit tests. */
object ScheduleLogic {
    fun lessonsOn(lessons: List<Lesson>, date: LocalDate): List<Lesson> = lessons
        .filter { lesson ->
            if (lesson.source == ScheduleStore.SOURCE_BILIMCLASS) lesson.date == date.toString()
            else lesson.dayOfWeek == date.dayOfWeek.value
        }
        .sortedWith(compareBy<Lesson>({ parseTime(it.start) ?: LocalTime.MAX }, { it.subject }))

    fun currentAndNext(lessons: List<Lesson>, now: LocalTime = LocalTime.now()): Pair<Lesson?, Lesson?> {
        val sorted = lessons.sortedWith(compareBy<Lesson>({ parseTime(it.start) ?: LocalTime.MAX }, { it.subject }))
        val current = sorted.firstOrNull { lesson ->
            val start = parseTime(lesson.start)
            val end = parseTime(lesson.end)
            start != null && end != null && !now.isBefore(start) && now.isBefore(end)
        }
        val next = if (current == null) sorted.firstOrNull { parseTime(it.start)?.isAfter(now) == true } else null
        return current to next
    }

    fun mergeBilimClassWeek(
        existing: List<Lesson>,
        incoming: List<Lesson>,
        dateInWeek: LocalDate,
    ): List<Lesson> {
        val monday = dateInWeek.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val sunday = monday.plusDays(6)
        val retained = existing.filterNot { lesson ->
            if (lesson.source != ScheduleStore.SOURCE_BILIMCLASS) return@filterNot false
            val lessonDate = runCatching { lesson.date?.let(LocalDate::parse) }.getOrNull()
            lessonDate != null && lessonDate in monday..sunday
        }
        return (retained + incoming.map { it.copy(source = ScheduleStore.SOURCE_BILIMCLASS) })
            .distinctBy(Lesson::id)
            .sortedWith(compareBy<Lesson>({ it.date.orEmpty() }, { parseTime(it.start) ?: LocalTime.MAX }, { it.subject }))
    }

    fun academicYear(date: LocalDate): Int = if (date.monthValue >= 9) date.year else date.year - 1

    private fun parseTime(value: String): LocalTime? {
        val trimmed = value.trim()
        val normalized = if (trimmed.length == 4 && trimmed[1] == ':') "0$trimmed" else trimmed
        return runCatching { LocalTime.parse(normalized) }.getOrNull()
    }
}
