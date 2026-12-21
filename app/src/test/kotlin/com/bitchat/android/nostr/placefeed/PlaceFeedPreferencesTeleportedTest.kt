package com.bitchat.android.nostr.placefeed

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The teleported-marker opt-out must persist like every other Place Feed setting: on after the
 * user flips it, still on after a restart, and back to the default after a panic wipe.
 */
@RunWith(RobolectricTestRunner::class)
class PlaceFeedPreferencesTeleportedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PlaceFeedPreferences.clearAll()
        PlaceFeedPreferences.init(context)
    }

    @After
    fun tearDown() {
        PlaceFeedPreferences.clearAll()
        PlaceFeedPreferences.init(context)
    }

    @Test
    fun `teleported markers are shown by default`() {
        assertFalse(PlaceFeedPreferences.hideTeleported.value)
    }

    @Test
    fun `the opt-out survives a reload and clears on wipe`() {
        PlaceFeedPreferences.setHideTeleported(true)
        assertTrue(PlaceFeedPreferences.hideTeleported.value)

        // Simulate a restart: a fresh init reads the persisted value back.
        PlaceFeedPreferences.init(context)
        assertTrue(PlaceFeedPreferences.hideTeleported.value)

        PlaceFeedPreferences.clearAll()
        assertFalse(PlaceFeedPreferences.hideTeleported.value)
    }
}