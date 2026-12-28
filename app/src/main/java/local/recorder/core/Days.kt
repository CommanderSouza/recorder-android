package local.recorder.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Under which title a recording stands in the list. */
sealed interface Period {
    data object Today : Period
    data object Yesterday : Period
    data class Month(val month: YearMonth) : Period

    companion object {
        /** [at] in ms. The future, which a changed clock can bring, counts as today. */
        fun of(at: Long, today: LocalDate, zone: ZoneId): Period {
            val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            return when {
                !day.isBefore(today) -> Today
                day == today.minusDays(1) -> Yesterday
                else -> Month(YearMonth.from(day))
            }
        }
    }
}
