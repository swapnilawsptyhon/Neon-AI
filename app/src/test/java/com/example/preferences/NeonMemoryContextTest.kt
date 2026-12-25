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
}
