package com.example.health

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

internal object HealthDateCompat {
    private const val ISO_DATE_PATTERN = "yyyy-MM-dd"
    private const val TIME_LABEL_PATTERN = "HH:mm"

    fun todayIso(): String =
        SimpleDateFormat(ISO_DATE_PATTERN, Locale.US).format(Date())

    fun nowTimeLabel(): String =
        SimpleDateFormat(TIME_LABEL_PATTERN, Locale.US).format(Date())

    fun minusDays(anchorIso: String, daysAgo: Int): String {
        val formatter = SimpleDateFormat(ISO_DATE_PATTERN, Locale.US).apply {
            isLenient = false
        }
        val parsed = runCatching { formatter.parse(anchorIso) }.getOrNull() ?: Date()
        val cal = Calendar.getInstance().apply {
            time = parsed
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -daysAgo)
        }
        return formatter.format(cal.time)
    }
}

enum class HealthMood(val score: Int, val label: String) {
    LOW(1, "Low"),
    TIRED(2, "Tired"),
    OKAY(3, "Steady"),
    GOOD(4, "Good"),
    GREAT(5, "Great");

    companion object {
        fun fromScore(score: Int): HealthMood =
            entries.firstOrNull { it.score == score } ?: OKAY
    }
}

data class HealthWorkoutEntry(
    val id: String = "wk_${UUID.randomUUID().toString().take(8)}",
    val type: String,
    val durationMinutes: Int,
    val estimatedCalories: Int,
    val timestampLabel: String
)

data class DailyHealthLog(
    val dateIso: String,
    val steps: Int = 0,
    val waterMl: Int = 0,
    val sleepHours: Float = 0f,
    val sleepQuality: Int = 0,
    val moodScore: Int = 0,
    val energyScore: Int = 0,
    val activeMinutes: Int = 0,
    val notes: String = "",
    val workouts: List<HealthWorkoutEntry> = emptyList()
)

data class HealthGoals(
    val dailySteps: Int = 8_000,
    val dailyWaterMl: Int = 2_000,
    val dailySleepHours: Float = 8f,
    val dailyActiveMinutes: Int = 30
)

data class HealthDashboardState(
    val todayDateIso: String = HealthDateCompat.todayIso(),
    val goals: HealthGoals = HealthGoals(),
    val logsByDate: Map<String, DailyHealthLog> = emptyMap()
) {
    val todayLog: DailyHealthLog
        get() = logsByDate[todayDateIso] ?: DailyHealthLog(dateIso = todayDateIso)

    fun lastSevenDays(): List<DailyHealthLog> {
        return (6 downTo 0).map { offset ->
            val dayIso = HealthDateCompat.minusDays(todayDateIso, offset)
            logsByDate[dayIso] ?: DailyHealthLog(dateIso = dayIso)
        }
    }

    fun loggingStreakDays(): Int {
        var streak = 0
        for (offset in 0..365) {
            val dayIso = HealthDateCompat.minusDays(todayDateIso, offset)
            val entry = logsByDate[dayIso]
            val hasActivity = entry != null && (
                entry.steps > 0 ||
                    entry.waterMl > 0 ||
                    entry.sleepHours > 0f ||
                    entry.moodScore > 0 ||
                    entry.workouts.isNotEmpty() ||
                    entry.notes.isNotBlank()
                )
            if (hasActivity) streak += 1 else break
        }
        return streak
    }
}
