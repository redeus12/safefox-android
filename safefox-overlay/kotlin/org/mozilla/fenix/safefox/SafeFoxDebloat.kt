/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.content.Context

/**
 * Enforces SafeFox's clean, standalone, zero-bloat defaults (Zen / Helium style):
 * - Permanently disables Mozilla Telemetry, Glean, Marketing pings, Nimbus studies,
 *   Pocket stories, Sponsored shortcuts/suggestions, and Crash upload prompts.
 * - On first launch, configures a clean minimalist home screen (Top Sites + Search only)
 *   without heavy onboarding tours or cluttered home cards.
 * - Preserves GeckoView, official Add-ons Manager, uBlock Origin, local encrypted passwords,
 *   bookmarks, history, downloads, and private browsing.
 */
object SafeFoxDebloat {

    private const val FENIX_PREFS = "fenix_preferences"
    private const val KEY_DEBLOAT_INIT = "safefox_debloat_v1_applied"

    /**
     * Preferences enforced on EVERY launch so telemetry/sponsored bloat stays permanently off.
     */
    private val ALWAYS_OFF_PREFS = listOf(
        "pref_key_telemetry",
        "pref_key_marketing_telemetry",
        "pref_key_daily_usage_ping",
        "pref_key_experimentation_v2",
        "pref_key_rollouts_v2",
        "pref_key_studies",
        "pref_key_pocket_homescreen_recommendations",
        "pref_key_contile",
        "pref_key_show_sponsored_suggestions",
        "pref_key_show_nonsponsored_suggestions",
        "pref_key_enable_task_continuity",
    )

    /**
     * Minimalist Zen/Helium home screen defaults applied on first launch
     * (users can still customize their own home layout later if desired).
     */
    private val FIRST_LAUNCH_OFF_PREFS = listOf(
        "pref_key_recent_tabs",
        "pref_key_history_metadata_feature",
        "pref_key_recent_bookmarks",
        "pref_key_show_collections",
        "pref_key_should_show_onboarding",
    )

    fun apply(context: Context) {
        if (!ContentFilterEngine.isMainAppProcess(context)) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(
                FENIX_PREFS,
                Context.MODE_PRIVATE,
            )
            val editor = prefs.edit()

            // Always enforce zero-telemetry & zero-sponsored defaults
            for (key in ALWAYS_OFF_PREFS) {
                editor.putBoolean(key, false)
            }
            editor.putBoolean("pref_key_crash_pull_never_show_again", true)

            // Apply clean minimalist home defaults on first run
            if (!prefs.getBoolean(KEY_DEBLOAT_INIT, false)) {
                for (key in FIRST_LAUNCH_OFF_PREFS) {
                    editor.putBoolean(key, false)
                }
                editor.putBoolean("pref_key_show_top_sites", true)
                editor.putBoolean(KEY_DEBLOAT_INIT, true)
            }

            editor.apply()
        } catch (_: Throwable) {
            // Never disrupt app startup
        }
    }
}
