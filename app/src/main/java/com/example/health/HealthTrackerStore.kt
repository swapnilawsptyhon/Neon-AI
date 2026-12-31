package com.example.health

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * On-device, zero-sensitive-permission Health & Wellness Tracker persistence store.
 * Never requests android.permission.health.* or sends personal wellness logs to external servers.
 */
class HealthTrackerStore(
    private val prefs: SharedPreferences? = null,
    private val todayProvider: () -> String = { HealthDateCompat.todayIso() }
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val _state = MutableStateFlow(loadInitial())
    val state: StateFlow<HealthDashboardState> = _state.asStateFlow()

    fun refreshTodayDate() {
        val today = todayProvider()
        if (_state.value.todayDateIso != today) {
            _state.value = _state.value.copy(todayDateIso = today)
        }
    }

    fun addSteps(delta: Int) {
        updateToday { log ->
            log.copy(steps = (log.steps + delta).coerceIn(0, 200_000))
        }
    }

    fun setSteps(steps: Int) {
        updateToday { log ->
            log.copy(steps = steps.coerceIn(0, 200_000))
        }
    }

    fun addWaterMl(deltaMl: Int) {
        updateToday { log ->
            log.copy(waterMl = (log.waterMl + deltaMl).coerceIn(0, 15_000))
        }
    }

    fun setSleep(hours: Float, quality: Int) {
        updateToday { log ->
            log.copy(
                sleepHours = hours.coerceIn(0f, 24f),
                sleepQuality = quality.coerceIn(0, 5)
            )
        }
    }

    fun setMoodAndEnergy(moodScore: Int, energyScore: Int) {
        updateToday { log ->
            log.copy(
                moodScore = moodScore.coerceIn(0, 5),
                energyScore = energyScore.coerceIn(0, 5)
            )
        }
    }

    fun logWorkout(type: String, durationMinutes: Int, estimatedCalories: Int) {
        val cleanType = type.trim().ifEmpty { "Workout" }.take(40)
        val mins = durationMinutes.coerceIn(1, 600)
        val cals = estimatedCalories.coerceIn(0, 10_000)
        val nowLabel = HealthDateCompat.nowTimeLabel()
        updateToday { log ->
            val entry = HealthWorkoutEntry(
                type = cleanType,
                durationMinutes = mins,
                estimatedCalories = cals,
                timestampLabel = nowLabel
            )
            log.copy(
                activeMinutes = (log.activeMinutes + mins).coerceIn(0, 1_440),
                workouts = (listOf(entry) + log.workouts).take(MAX_WORKOUTS_PER_DAY)
            )
        }
    }

    fun removeWorkout(workoutId: String) {
        updateToday { log ->
            val target = log.workouts.firstOrNull { it.id == workoutId } ?: return@updateToday log
            log.copy(
                activeMinutes = (log.activeMinutes - target.durationMinutes).coerceAtLeast(0),
                workouts = log.workouts.filterNot { it.id == workoutId }
            )
        }
    }

    fun updateNotes(text: String) {
        updateToday { log ->
            log.copy(notes = text.take(500))
        }
    }

    fun updateGoals(goals: HealthGoals) {
        val safeGoals = HealthGoals(
            dailySteps = goals.dailySteps.coerceIn(1_000, 100_000),
            dailyWaterMl = goals.dailyWaterMl.coerceIn(500, 10_000),
            dailySleepHours = goals.dailySleepHours.coerceIn(4f, 12f),
            dailyActiveMinutes = goals.dailyActiveMinutes.coerceIn(10, 300)
        )
        val updated = _state.value.copy(goals = safeGoals)
        _state.value = updated
        persist(updated)
    }

    fun resetToday() {
        val today = todayProvider()
        val updatedLogs = _state.value.logsByDate.toMutableMap().apply { remove(today) }
        val updated = _state.value.copy(todayDateIso = today, logsByDate = updatedLogs)
        _state.value = updated
        persist(updated)
    }

    fun clearAll() {
        val updated = HealthDashboardState(todayDateIso = todayProvider())
        _state.value = updated
        prefs?.edit()?.remove(KEY_DATA_JSON)?.apply()
    }

    private fun updateToday(transform: (DailyHealthLog) -> DailyHealthLog) {
        val today = todayProvider()
        val currentMap = _state.value.logsByDate.toMutableMap()
        val current = currentMap[today] ?: DailyHealthLog(dateIso = today)
        currentMap[today] = transform(current)

        // Retain last 90 days max to keep local prefs compact
        val prunedKeys = currentMap.keys.sortedDescending().take(MAX_DAYS_STORED).toSet()
        val prunedMap = currentMap.filterKeys { it in prunedKeys }
        val updated = _state.value.copy(todayDateIso = today, logsByDate = prunedMap)
        _state.value = updated
        persist(updated)
    }

    private fun loadInitial(): HealthDashboardState {
        val today = todayProvider()
        val raw = prefs?.getString(KEY_DATA_JSON, null)
            ?: return HealthDashboardState(todayDateIso = today)
        return runCatching {
            val root = JSONObject(raw)
            val goalsObj = root.optJSONObject("goals")
            val goals = if (goalsObj != null) {
                HealthGoals(
                    dailySteps = goalsObj.optInt("dailySteps", 8_000),
                    dailyWaterMl = goalsObj.optInt("dailyWaterMl", 2_000),
                    dailySleepHours = goalsObj.optDouble("dailySleepHours", 8.0).toFloat(),
                    dailyActiveMinutes = goalsObj.optInt("dailyActiveMinutes", 30)
                )
            } else {
                HealthGoals()
            }
            val logsObj = root.optJSONObject("logs") ?: JSONObject()
            val logsMap = linkedMapOf<String, DailyHealthLog>()
            val keys = logsObj.keys()
            while (keys.hasNext()) {
                val dateKey = keys.next()
                val obj = logsObj.optJSONObject(dateKey) ?: continue
                val workoutsArr = obj.optJSONArray("workouts") ?: JSONArray()
                val workouts = buildList {
                    for (i in 0 until workoutsArr.length()) {
                        val w = workoutsArr.optJSONObject(i) ?: continue
                        add(
                            HealthWorkoutEntry(
                                id = w.optString("id"),
                                type = w.optString("type", "Workout"),
                                durationMinutes = w.optInt("durationMinutes", 0),
                                estimatedCalories = w.optInt("estimatedCalories", 0),
                                timestampLabel = w.optString("timestampLabel", "")
                            )
                        )
                    }
                }
                logsMap[dateKey] = DailyHealthLog(
                    dateIso = dateKey,
                    steps = obj.optInt("steps", 0),
                    waterMl = obj.optInt("waterMl", 0),
                    sleepHours = obj.optDouble("sleepHours", 0.0).toFloat(),
                    sleepQuality = obj.optInt("sleepQuality", 0),
                    moodScore = obj.optInt("moodScore", 0),
                    energyScore = obj.optInt("energyScore", 0),
                    activeMinutes = obj.optInt("activeMinutes", 0),
                    notes = obj.optString("notes", ""),
                    workouts = workouts
                )
            }
            HealthDashboardState(todayDateIso = today, goals = goals, logsByDate = logsMap)
        }.getOrDefault(HealthDashboardState(todayDateIso = today))
    }

    private fun persist(snapshot: HealthDashboardState) {
        val targetPrefs = prefs ?: return
        val root = JSONObject().apply {
            put("goals", JSONObject().apply {
                put("dailySteps", snapshot.goals.dailySteps)
                put("dailyWaterMl", snapshot.goals.dailyWaterMl)
                put("dailySleepHours", snapshot.goals.dailySleepHours.toDouble())
                put("dailyActiveMinutes", snapshot.goals.dailyActiveMinutes)
            })
            val logsObj = JSONObject()
            snapshot.logsByDate.forEach { (dateKey, log) ->
                val workoutsArr = JSONArray()
                log.workouts.forEach { w ->
                    workoutsArr.put(JSONObject().apply {
                        put("id", w.id)
                        put("type", w.type)
                        put("durationMinutes", w.durationMinutes)
                        put("estimatedCalories", w.estimatedCalories)
                        put("timestampLabel", w.timestampLabel)
                    })
                }
                logsObj.put(dateKey, JSONObject().apply {
                    put("steps", log.steps)
                    put("waterMl", log.waterMl)
                    put("sleepHours", log.sleepHours.toDouble())
                    put("sleepQuality", log.sleepQuality)
                    put("moodScore", log.moodScore)
                    put("energyScore", log.energyScore)
                    put("activeMinutes", log.activeMinutes)
                    put("notes", log.notes)
                    put("workouts", workoutsArr)
                })
            }
            put("logs", logsObj)
        }
        targetPrefs.edit().putString(KEY_DATA_JSON, root.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "neon_health_tracker_prefs"
        private const val KEY_DATA_JSON = "health_dashboard_v1"
        private const val MAX_DAYS_STORED = 90
        private const val MAX_WORKOUTS_PER_DAY = 25
    }
}
