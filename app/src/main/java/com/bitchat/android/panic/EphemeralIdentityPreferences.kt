package com.bitchat.android.panic

import android.content.Context

/**
 * User setting that controls [EphemeralIdentityWipe].
 *
 * Stored in the shared, unencrypted `bitchat_settings` preferences so the toggle survives both a
 * panic wipe (it is on the [KeepList]) and the ephemeral wipe itself (`bitchat_settings` is kept).
 * It is read synchronously at process start, before Hilt injection runs, so it must not depend on
 * any injected component or encrypted storage.
 */
object EphemeralIdentityPreferences {
    private const val PREFS_NAME = "bitchat_settings"
    private const val KEY_ENABLED = "ephemeral_identity_enabled"

    /** True when the app should regenerate its identity on the next cold start. Defaults to off. */
    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}