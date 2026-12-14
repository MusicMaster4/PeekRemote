package com.peekremote.mobile

import com.peekremote.mobile.data.HostStore
import com.peekremote.mobile.data.LivePreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class HostStoreTest {
    @Test
    fun malformedPreferencesFallBackIndependently() {
        val prefs = HostStore.decodePrefs(
            mapOf(
                "live_fps" to "30",
                "live_resolution" to 720,
                "direct_tap" to 1,
                "auto_updates" to false,
            )
        )
        assertEquals(LivePreferences(autoCheckUpdates = false), prefs)
    }

    @Test
    fun validSettingsSurviveAnUnsupportedFrameRate() {
        val prefs = HostStore.decodePrefs(
            mapOf("live_resolution" to "1080", "live_fps" to -1, "direct_tap" to true)
        )
        assertEquals(LivePreferences(resolution = "1080", directTap = true), prefs)
    }
}
