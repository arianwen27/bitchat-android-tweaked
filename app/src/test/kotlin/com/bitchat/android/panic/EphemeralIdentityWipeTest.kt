package com.bitchat.android.panic

import android.app.Application
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Verifies the ephemeral-identity wipe: with the toggle off nothing is touched; with it on the
 * identity, message data, and geohash stores are deleted while settings (including the fork's
 * Place Feed / spam shield / translation / bridge preferences and the toggle itself) survive.
 *
 * Uses a plain [Application] so the real `BitchatApplication` startup path (Hilt, Tor, Nostr) is
 * not involved - this test exercises the wipe primitives directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EphemeralIdentityWipeTest {

    private lateinit var context: Context
    private lateinit var dataDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        dataDir = File(context.applicationInfo.dataDir)
        StartupWipe.resetForTest()
    }

    @Test
    fun `toggle round-trips through settings storage`() {
        assertFalse(EphemeralIdentityPreferences.isEnabled(context))
        EphemeralIdentityPreferences.setEnabled(context, true)
        assertTrue(EphemeralIdentityPreferences.isEnabled(context))
        EphemeralIdentityPreferences.setEnabled(context, false)
        assertFalse(EphemeralIdentityPreferences.isEnabled(context))
    }

    @Test
    fun `wipe leaves identity untouched when the toggle is off`() {
        EphemeralIdentityPreferences.setEnabled(context, false)
        seedStores()

        EphemeralIdentityWipe.wipeIfEnabled(context)

        assertTrue(
            "identity must survive when ephemeral mode is off",
            File(dataDir, "shared_prefs/bitchat_identity.xml").exists()
        )
        assertTrue(
            "message data must survive when ephemeral mode is off",
            File(dataDir, "shared_prefs/bitchat_prefs.xml").exists()
        )
    }

    @Test
    fun `wipe clears identity and data but keeps settings when enabled`() {
        EphemeralIdentityPreferences.setEnabled(context, true)
        seedStores()

        EphemeralIdentityWipe.wipeIfEnabled(context)

        // Identity, message data, and geohash stores are gone.
        assertFalse(File(dataDir, "shared_prefs/bitchat_identity.xml").exists())
        assertFalse(File(dataDir, "shared_prefs/bitchat_prefs.xml").exists())
        assertFalse(File(dataDir, "shared_prefs/geohash_prefs.xml").exists())
        assertFalse(File(dataDir, "databases/bitchat_conversations.db").exists())

        // Settings and the extra-kept fork settings survive.
        assertTrue(File(dataDir, "shared_prefs/bitchat_settings.xml").exists())
        assertTrue(File(dataDir, "shared_prefs/place_feed_preferences.xml").exists())
        assertTrue(File(dataDir, "shared_prefs/spam_shield_v1.xml").exists())
        assertTrue(File(dataDir, "shared_prefs/translation_v1.xml").exists())
        assertTrue(File(dataDir, "shared_prefs/bitchat_bridge.xml").exists())

        // The toggle lives in kept settings, so it survives its own wipe.
        assertTrue("the toggle must survive the wipe", EphemeralIdentityPreferences.isEnabled(context))
    }

    @Test
    fun `wipe keeps extra-kept preference files and confirms cleanly`() {
        context.getSharedPreferences("my_extra_prefs", Context.MODE_PRIVATE)
            .edit().putString("k", "v").commit()
        context.getSharedPreferences("bitchat_identity", Context.MODE_PRIVATE)
            .edit().putString("static_private_key", "deadbeef").commit()

        val result = SandboxWipe.wipe(
            context,
            extraKeptPreferenceFiles = setOf("my_extra_prefs")
        ) { true }

        assertTrue(
            "extra-kept files must not be flagged as leftovers; leftovers=${result.leftoverPaths}",
            result.confirmed
        )
        assertTrue(File(dataDir, "shared_prefs/my_extra_prefs.xml").exists())
        assertFalse(File(dataDir, "shared_prefs/bitchat_identity.xml").exists())
    }

    private fun seedStores() {
        context.getSharedPreferences("bitchat_identity", Context.MODE_PRIVATE)
            .edit().putString("static_private_key", "deadbeef").commit()
        context.getSharedPreferences("bitchat_prefs", Context.MODE_PRIVATE)
            .edit().putString("nickname", "alice").commit()
        context.getSharedPreferences("geohash_prefs", Context.MODE_PRIVATE)
            .edit().putString("bookmarks", "9q8yy").commit()
        context.getSharedPreferences("bitchat_settings", Context.MODE_PRIVATE)
            .edit().putString("theme", "dark").commit()
        context.getSharedPreferences("place_feed_preferences", Context.MODE_PRIVATE)
            .edit().putBoolean("hide_teleported", true).commit()
        context.getSharedPreferences("spam_shield_v1", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", true).commit()
        context.getSharedPreferences("translation_v1", Context.MODE_PRIVATE)
            .edit().putString("target", "es").commit()
        context.getSharedPreferences("bitchat_bridge", Context.MODE_PRIVATE)
            .edit().putBoolean("bridge_enabled_v1", false).commit()
        File(dataDir, "databases").mkdirs()
        File(dataDir, "databases/bitchat_conversations.db").writeText("messages")
    }
}