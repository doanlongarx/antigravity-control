package com.antigravity.control

import com.antigravity.control.data.drive.DriveSyncManager
import com.antigravity.control.data.github.GitHubApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubAndConflictTest {

    @Test
    fun normalizeRepoSlugHandlesHttpsSshAndShortForms() {
        assertEquals(
            "doanlongarx/antigravity-control",
            GitHubApiClient.normalizeRepoSlug("https://github.com/doanlongarx/antigravity-control.git")
        )
        assertEquals(
            "doanlongarx/HiFiHubTV",
            GitHubApiClient.normalizeRepoSlug("git@github.com:doanlongarx/HiFiHubTV.git")
        )
        assertEquals(
            "doanlongarx/Medi-Safe",
            GitHubApiClient.normalizeRepoSlug("  doanlongarx/Medi-Safe/ ")
        )
    }

    @Test
    fun driveSyncManagerSkipsJunkAndConflictBackupFiles() {
        assertTrue(DriveSyncManager.shouldSkipRemotePath("profiles/a/EBWebView/Cache/data_0"))
        assertTrue(DriveSyncManager.shouldSkipRemotePath("android-app/.kotlin/sessions/x.salive"))
        assertTrue(DriveSyncManager.shouldSkipRemotePath("src/Main.conflict_1798560000000.kt"))
        assertFalse(DriveSyncManager.shouldSkipRemotePath("src/Main.kt"))
        assertFalse(DriveSyncManager.shouldSkipRemotePath("AGENTS.md"))
    }
}
