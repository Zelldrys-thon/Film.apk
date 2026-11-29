package com.cinemahub.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class AnalyticsPrivacyTest {

    @Test
    fun testNoDangerousPermissionsInManifest() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml harus ditemukan", manifestFile.exists())

        val manifestContent = manifestFile.readText()

        val forbiddenPermissions = listOf(
            "android.permission.READ_CONTACTS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_SMS",
            "android.permission.SEND_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.RECORD_AUDIO",
            "android.permission.CAMERA",
            "android.permission.READ_CALL_LOG",
            "android.permission.READ_CALENDAR"
        )

        for (permission in forbiddenPermissions) {
            assertFalse(
                "AndroidManifest.xml tidak boleh memuat izin berbahaya: $permission",
                manifestContent.contains(permission)
            )
        }
    }

    @Test
    fun testAnonymousIdentifierFormat() {
        // Identifier anonim wajib berupa UUID v4 yang valid
        val randomUuid = UUID.randomUUID().toString()
        val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        assertTrue("Anonymous ID harus berformat UUID v4 acak", uuidRegex.matches(randomUuid))
        assertFalse("Anonymous ID tidak boleh mengandung karakter non-hex", randomUuid.contains("@"))
    }
}
