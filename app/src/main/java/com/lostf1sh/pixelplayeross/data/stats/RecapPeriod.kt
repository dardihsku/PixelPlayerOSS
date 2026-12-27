package com.lostf1sh.pixelplayeross.data.stats

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Calendar periods use local dates, not fixed 24-hour durations (DST-safe). */
enum class RecapPeriodType { ALL_TIME, YEAR, MONTH, WEEK, DAY }

data class RecapPeriod(
    val type: RecapPeriodType,
    val date: LocalDate
) {
    /** Weeks run Monday through Sunday. */
    val startDate: LocalDate?
        get() = when (type) {
            RecapPeriodType.ALL_TIME -> null
            RecapPeriodType.YEAR -> date.withDayOfYear(1)
            RecapPeriodType.MONTH -> date.withDayOfMonth(1)
            RecapPeriodType.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            RecapPeriodType.DAY -> date
        }

    val endDateInclusive: LocalDate?
        get() = when (type) {
            RecapPeriodType.ALL_TIME -> null
            RecapPeriodType.YEAR -> date.withDayOfYear(date.lengthOfYear())
            RecapPeriodType.MONTH -> date.withDayOfMonth(date.lengthOfMonth())
            RecapPeriodType.WEEK -> startDate!!.plusDays(6)
            RecapPeriodType.DAY -> date
        }

    /** Exclusive upper bound, capped at now for an ongoing period. Future periods are unavailable. */
    fun bounds(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long?, Long>? {
        val start = startDate?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
        if (start != null && start > nowMillis) return null
        val end = endDateInclusive?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
        return start to minOf(end ?: nowMillis, nowMillis)
    }

    fun isOngoing(today: LocalDate): Boolean =
        type == RecapPeriodType.ALL_TIME ||
            (startDate!! <= today && endDateInclusive!! >= today)
}
