package com.bitchat.android.panic

import android.content.Context
import android.util.Log
import com.bitchat.android.identity.SecureIdentityStateManager

/**
 * Regenerates the device identity on every cold start while [EphemeralIdentityPreferences] is on.
 *
 * This is a routine, non-fail-closed operation: unlike a panic wipe it records no pending marker
 * and never shows the recovery screen. If the process is killed mid-wipe, the next cold start
 * simply wipes again, so the device converges to a clean state.
 *
 * It reuses [SandboxWipe] with an extended keep list so user settings survive. On top of the panic
 * [KeepList], the Place Feed, spam shield, translation, and mesh bridge preferences are preserved.
 * Everything else is deleted - identity keys, the Nostr key and geohash derivation seed, verified
 * fingerprints, favorites/contacts, message history and group databases, geohash registries and
 * bookmarks, and the Arti Tor state - so the next start generates a fresh, unlinkable identity.
 *
 * Called from `BitchatApplication.onCreate()` before Hilt injection, Tor, Nostr, or SQLite
 * initialize, so no identity handle is open while the sandbox is torn down.
 */
object EphemeralIdentityWipe {
    private const val TAG = "EphemeralIdentityWipe"

    /** Settings preserved across the ephemeral wipe, in addition to the panic [KeepList]. */
    private val EXTRA_KEPT_PREFERENCE_FILES = setOf(
        "place_feed_preferences",
        "spam_shield_v1",
        "translation_v1",
        "bitchat_bridge"
    )

    /**
     * Wipes identity and conversation data when the ephemeral-identity toggle is on. No-op while a
     * panic wipe is pending or incomplete, which keeps the fail-closed recovery path in charge.
     */
    fun wipeIfEnabled(context: Context) {
        if (!EphemeralIdentityPreferences.isEnabled(context)) return
        if (StartupWipe.isIncompleteOnLaunch) return

        Log.i(TAG, "Ephemeral identity enabled; resetting identity and conversation data")
        val result = SecureIdentityStateManager.excludingOtherThreads {
            SandboxWipe.wipe(context, extraKeptPreferenceFiles = EXTRA_KEPT_PREFERENCE_FILES)
        }
        if (!result.confirmed) {
            // Routine operation: a partial wipe converges on the next cold start, so surface the
            // leftovers but do not enter the panic fail-closed path.
            Log.w(TAG, "Ephemeral identity wipe reported leftovers: ${result.leftoverPaths}")
        }
    }
}