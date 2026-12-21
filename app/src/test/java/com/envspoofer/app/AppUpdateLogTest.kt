package com.envspoofer.app

import com.envspoofer.app.ui.util.AppUpdateLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogTest {

    @Test
    fun returnsAtMostFiveMostRecentVersions() {
        val updates = AppUpdateLog.recent(
            limit = 5,
            currentVersionCode = 5,
            currentVersionName = "1.0.4",
        )
        assertEquals(5, updates.size)
        assertEquals(listOf(5, 4, 3, 2, 1), updates.map { it.versionCode })
        assertEquals("1.0.4", updates.first().versionName)
    }

    @Test
    fun hidesVersionsNewerThanInstalledVersion() {
        val updates = AppUpdateLog.recent(
            limit = 5,
            currentVersionCode = 3,
            currentVersionName = "1.0.2",
        )
        assertEquals(listOf(3, 2, 1), updates.map { it.versionCode })
    }

    @Test
    fun bumpsAutomaticallyInsertCurrentVersionPlaceholder() {
        val updates = AppUpdateLog.recent(
            limit = 5,
            currentVersionCode = 6,
            currentVersionName = "1.0.5",
        )
        assertEquals(6, updates.first().versionCode)
        assertEquals("1.0.5", updates.first().versionName)
        assertTrue(updates.first().notes.isNotEmpty())
        assertEquals(5, updates.size)
        assertEquals(listOf(6, 5, 4, 3, 2), updates.map { it.versionCode })
    }
}
