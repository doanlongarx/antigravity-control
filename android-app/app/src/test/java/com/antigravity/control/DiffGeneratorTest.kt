package com.antigravity.control

import com.antigravity.control.data.ai.DiffGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffGeneratorTest {

    @Test
    fun generatesUnifiedDiffForModifiedFile() {
        val old = "line1\nval count = 1\nline3"
        val updated = "line1\nval count = 2\nval extra = true\nline3"

        val diff = DiffGenerator.generateFileDiff("src/App.kt", old, updated, "MODIFIED")
        assertEquals(2, diff.additions)
        assertEquals(1, diff.deletions)
        assertTrue(diff.diff.contains("-val count = 1"))
        assertTrue(diff.diff.contains("+val count = 2"))
        assertTrue(diff.diff.contains("+val extra = true"))
    }

    @Test
    fun generatesAddedFileDiff() {
        val diff = DiffGenerator.generateFileDiff("README.md", "", "# Hello\nWorld", "ADDED")
        assertEquals("ADDED", diff.status)
        assertEquals(2, diff.additions)
        assertEquals(0, diff.deletions)
        assertTrue(diff.diff.contains("+# Hello"))
    }
}
