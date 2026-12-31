package com.example.health

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HealthTrackerStoreTest {

    @Test
    fun logsPersistAcrossStoreReloadAndUpdateStreak() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("health_tracker_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        var currentDate = "2026-12-29"
        val store = HealthTrackerStore(prefs = prefs, todayProvider = { currentDate })

        store.addSteps(2_500)
        store.addWaterMl(500)
        store.setSleep(hours = 7.5f, quality = 4)
        store.setMoodAndEnergy(moodScore = 5, energyScore = 4)
        store.logWorkout(type = "Run", durationMinutes = 30, estimatedCalories = 320)
        store.updateNotes("Felt strong after interval session")
        store.updateGoals(HealthGoals(dailySteps = 10_000, dailyWaterMl = 2_500, dailySleepHours = 8f, dailyActiveMinutes = 45))

        // Next day log keeps streak at 2 days
        currentDate = "2026-12-30"
        store.refreshTodayDate()
        store.addSteps(1_200)

        val reloaded = HealthTrackerStore(prefs = prefs, todayProvider = { "2026-12-30" })
        val state = reloaded.state.value

        assertEquals(1_200, state.todayLog.steps)
        assertEquals(10_000, state.goals.dailySteps)
        assertEquals(2, state.loggingStreakDays())
        assertEquals(7, state.lastSevenDays().size)

        val yesterday = state.logsByDate["2026-12-29"]!!
        assertEquals(2_500, yesterday.steps)
        assertEquals(500, yesterday.waterMl)
        assertEquals(7.5f, yesterday.sleepHours, 0.01f)
        assertEquals(4, yesterday.sleepQuality)
        assertEquals(5, yesterday.moodScore)
        assertEquals(30, yesterday.activeMinutes)
        assertEquals("Felt strong after interval session", yesterday.notes)
        assertEquals(1, yesterday.workouts.size)

        // Removing workout updates active minutes
        val workoutId = yesterday.workouts.first().id
        val backToYesterday = HealthTrackerStore(prefs = prefs, todayProvider = { "2026-12-29" })
        backToYesterday.removeWorkout(workoutId)
        assertEquals(0, backToYesterday.state.value.todayLog.activeMinutes)
        assertTrue(backToYesterday.state.value.todayLog.workouts.isEmpty())

        // Reset today clears only current date
        backToYesterday.resetToday()
        assertEquals(0, backToYesterday.state.value.todayLog.steps)
        assertEquals(1_200, backToYesterday.state.value.logsByDate["2026-12-30"]?.steps)
    }
}
