package com.example.preferences

import com.example.model.NeonMemoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class NeonMemoryContextTest {
    @Test
    fun travelContextDoesNotShareUnrelatedDisabledOrSensitiveEntries() {
        val memories = listOf(
            NeonMemoryItem("1", "Prefer a window seat"),
            NeonMemoryItem("2", "Working on weak foot passing"),
            NeonMemoryItem("3", "Home airport is AUS", enabled = false),
            NeonMemoryItem("4", "Travel passport number is TEST-1234")
        )
        assertEquals(listOf("Prefer a window seat"), NeonMemoryContext.select("Find flights to Paris", memories))
        assertEquals(listOf("Working on weak foot passing"), NeonMemoryContext.select("Football drills", memories))
        assertEquals(emptyList<String>(), NeonMemoryContext.select("Explain rainbows", memories))
        assertNotNull(NeonMemoryContext.validationError(memories.last().text))
    }

    @Test
    fun codingAndDocumentMemorySelection_matchesOnlyRelevantDomains() {
        val memories = listOf(
            NeonMemoryItem("1", "Prefer Kotlin coroutines and concise unit tests"),
            NeonMemoryItem("2", "Format executive report briefs as bullet lists"),
            NeonMemoryItem("3", "Prefer aisle seats on long flights")
        )
        assertEquals(
            listOf("Prefer Kotlin coroutines and concise unit tests"),
            NeonMemoryContext.select("Refactor my Android backend api", memories)
        )
        assertEquals(
            listOf("Format executive report briefs as bullet lists"),
            NeonMemoryContext.select("Draft a summary memo document", memories)
        )
    }

    @Test
    fun stemMatchingPlanningDomainAndNewestFirstTieBreakingWork() {
        val memories = listOf(
            NeonMemoryItem("newest", "Keep morning routine habits under 30 minutes"),
            NeonMemoryItem("older", "Keep evening routine habits lightweight"),
            NeonMemoryItem("planning", "Review subscription budget every Sunday")
        )
        val selected = NeonMemoryContext.select("Plan my daily routines and goals", memories)
        assertEquals("Keep morning routine habits under 30 minutes", selected[0])
        assertEquals("Keep evening routine habits lightweight", selected[1])
        assertEquals("Review subscription budget every Sunday", selected[2])
    }
}
