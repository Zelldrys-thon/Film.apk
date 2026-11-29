package com.cinemahub.app

import com.cinemahub.app.core.updater.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun testExtractSemanticVersion() {
        assertEquals("1.0.6", AppUpdateManager.extractSemanticVersion("v1.0.6"))
        assertEquals("1.0.6", AppUpdateManager.extractSemanticVersion("V1.0.6"))
        assertEquals("1.0.6", AppUpdateManager.extractSemanticVersion("1.0.6"))
        assertEquals("1.0.6", AppUpdateManager.extractSemanticVersion("release-1.0.6"))
        assertEquals("1.0.6", AppUpdateManager.extractSemanticVersion("Film_v1.0.6.apk"))
    }

    @Test
    fun testVersionComparison_NewerVersion() {
        // Version 1.0.5 updating to 1.0.6 should be TRUE
        assertTrue(AppUpdateManager.isVersionNewer("1.0.6", "1.0.5"))
        assertTrue(AppUpdateManager.isVersionNewer("v1.0.6", "1.0.5"))
        assertTrue(AppUpdateManager.isVersionNewer("1.0.6", "v1.0.5"))
        assertTrue(AppUpdateManager.isVersionNewer("v1.10.0", "v1.9.0"))
        assertTrue(AppUpdateManager.isVersionNewer("2.0.0", "1.9.9"))
    }

    @Test
    fun testVersionComparison_SameVersion_UpToDate() {
        // Version 1.0.6 comparing to 1.0.6 should be FALSE (Up to date!)
        assertFalse(AppUpdateManager.isVersionNewer("1.0.6", "1.0.6"))
        assertFalse(AppUpdateManager.isVersionNewer("v1.0.6", "1.0.6"))
        assertFalse(AppUpdateManager.isVersionNewer("1.0.6", "v1.0.6"))
    }

    @Test
    fun testVersionComparison_OlderVersion() {
        // New version is smaller than installed should be FALSE
        assertFalse(AppUpdateManager.isVersionNewer("1.0.4", "1.0.5"))
        assertFalse(AppUpdateManager.isVersionNewer("1.0.0", "1.0.5"))
    }
}
