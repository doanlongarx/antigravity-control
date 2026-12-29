package com.antigravity.control.data.ai

import com.antigravity.control.data.model.DiffFile

object DiffGenerator {

    fun generateFileDiff(
        path: String,
        oldText: String,
        newText: String,
        status: String = "MODIFIED"
    ): DiffFile {
        val oldLines = if (oldText.isEmpty()) emptyList() else oldText.replace("\r\n", "\n").split("\n")
        val newLines = if (newText.isEmpty()) emptyList() else newText.replace("\r\n", "\n").split("\n")

        if (status == "ADDED") {
            val sb = StringBuilder()
            sb.append("@@ -0,0 +1,${newLines.size} @@\n")
            newLines.forEach { sb.append("+").append(it).append("\n") }
            return DiffFile(path, "ADDED", newLines.size, 0, sb.toString().trimEnd())
        }

        if (status == "DELETED") {
            val sb = StringBuilder()
            sb.append("@@ -1,${oldLines.size} +0,0 @@\n")
            oldLines.forEach { sb.append("-").append(it).append("\n") }
            return DiffFile(path, "DELETED", 0, oldLines.size, sb.toString().trimEnd())
        }

        val ops = computeLineOps(oldLines, newLines)
        var additions = 0
        var deletions = 0
        val out = mutableListOf<String>()

        // Build unified hunks with 3 lines of context
        val changedIndices = ops.indices.filter { ops[it].first != ' ' }
        if (changedIndices.isEmpty()) {
            return DiffFile(path, status, 0, 0, "")
        }

        val ranges = mutableListOf<IntRange>()
        var start = (changedIndices.first() - 3).coerceAtLeast(0)
        var end = (changedIndices.first() + 3).coerceAtMost(ops.lastIndex)
        for (idx in changedIndices.drop(1)) {
            val nextStart = (idx - 3).coerceAtLeast(0)
            val nextEnd = (idx + 3).coerceAtMost(ops.lastIndex)
            if (nextStart <= end + 1) {
                end = nextEnd
            } else {
                ranges.add(start..end)
                start = nextStart
                end = nextEnd
            }
        }
        ranges.add(start..end)

        for (range in ranges) {
            val slice = ops.subList(range.first, range.last + 1)
            val oldStart = slice.firstOrNull { it.second > 0 }?.second ?: 1
            val newStart = slice.firstOrNull { it.third > 0 }?.third ?: 1
            val oldCount = slice.count { it.first == ' ' || it.first == '-' }
            val newCount = slice.count { it.first == ' ' || it.first == '+' }
            out.add("@@ -$oldStart,$oldCount +$newStart,$newCount @@")
            for (op in slice) {
                if (op.first == '+') additions++
                if (op.first == '-') deletions++
                out.add("${op.first}${op.fourth}")
            }
        }

        return DiffFile(path, status, additions, deletions, out.joinToString("\n"))
    }

    private data class DiffOp(val first: Char, val second: Int, val third: Int, val fourth: String)

    private fun computeLineOps(a: List<String>, b: List<String>): List<DiffOp> {
        // Guard against huge files for O(n*m) LCS
        if (a.size * b.size > 1_200_000) {
            val fallback = mutableListOf<DiffOp>()
            a.forEachIndexed { idx, line -> fallback.add(DiffOp('-', idx + 1, 0, line)) }
            b.forEachIndexed { idx, line -> fallback.add(DiffOp('+', 0, idx + 1, line)) }
            return fallback
        }

        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val result = mutableListOf<DiffOp>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> {
                    result.add(DiffOp(' ', i + 1, j + 1, a[i]))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    result.add(DiffOp('-', i + 1, 0, a[i]))
                    i++
                }
                else -> {
                    result.add(DiffOp('+', 0, j + 1, b[j]))
                    j++
                }
            }
        }
        while (i < n) {
            result.add(DiffOp('-', i + 1, 0, a[i]))
            i++
        }
        while (j < m) {
            result.add(DiffOp('+', 0, j + 1, b[j]))
            j++
        }
        return result
    }
}
