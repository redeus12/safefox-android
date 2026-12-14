/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.content.Context

/**
 * Enforces SafeFox's clean, standalone, OLED Zen zero-bloat defaults using verified
 * Firefox 162 preference_keys.xml keys:
 * - Permanently disables Mozilla Telemetry, Glean, Marketing pings, Nimbus studies/experiments,
 *   Pocket recommendations/stories, Contile sponsored tiles, Onboarding promos, and Crash prompts.
 * - On first launch, configures OLED Dark Mode, compact bottom floating toolbar with swipe tab
 *   switching, and clean minimalist home screen. Vertical tabs remain optional in Settings.
 * - Preserves GeckoView, official Add-ons Manager, uBlock Origin, local encrypted passwords,
 *   bookmarks, history, downloads, and private browsing.
 */
object SafeFoxDebloat {

    private const val FENIX_PREFS = "fenix_preferences"
    private const val KEY_DEBLOAT_INIT = "safefox_oled_zen_v3_applied"

    /**
     * Boolean preferences enforced FALSE on every launch.
     */
    private val ALWAYS_OFF_PREFS = listOf(
        "pref_key_telemetry",
        "pref_key_marketing_telemetry",
        "pref_key_daily_usage_ping",
        "pref_key_experimentation_v2",
        "pref_key_nimbus_experiments",
        "pref_key_pocket_homescreen_recommendations",
        "pref_key_pocket_sponsored_stories",
        "pref_key_enable_contile",
        "pref_key_show_sponsored_suggestions",
        "pref_key_show_nonsponsored_suggestions",
        "pref_key_should_show_marketing_onboarding",
        "pref_key_continuous_onboarding_enabled",
        "pref_key_enable_persistent_onboarding",
        "pref_key_is_pairing_sign_in_prompt_enabled",
        "pref_key_show_collections_migration_card",
    )

    /**
     * Boolean preferences enforced TRUE on every launch.
     */
    private val ALWAYS_ON_PREFS = listOf(
        "pref_key_user_disabled_experimentation",
        "pref_key_suppress_sponsored_tiles",
        "pref_key_hide_collections",
        "pref_key_crash_pull_never_show_again",
    )

    /**
     * Minimalist home cleanup applied on first launch.
     */
    private val FIRST_LAUNCH_OFF_PREFS = listOf(
        "pref_key_recent_tabs",
        "pref_key_recent_bookmarks",
        "pref_key_show_recent_search_suggestions",
    )

    fun apply(context: Context) {
        if (!ContentFilterEngine.isMainAppProcess(context)) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(
                FENIX_PREFS,
                Context.MODE_PRIVATE,
            )
            val editor = prefs.edit()

            // Always enforce zero-telemetry, zero-sponsored & zero-onboarding bloat
            for (key in ALWAYS_OFF_PREFS) {
                editor.putBoolean(key, false)
            }
            for (key in ALWAYS_ON_PREFS) {
                editor.putBoolean(key, true)
            }

            // Apply OLED Zen UI defaults on first launch (vertical tabs remain optional)
            if (!prefs.getBoolean(KEY_DEBLOAT_INIT, false)) {
                for (key in FIRST_LAUNCH_OFF_PREFS) {
                    editor.putBoolean(key, false)
                }
                editor.putBoolean("pref_key_show_top_sites", true)
                editor.putLong("pref_key_onboarding_completed_timestamp", System.currentTimeMillis())

                // OLED Zen Dark Mode default
                editor.putBoolean("pref_key_dark_theme", true)
                editor.putBoolean("pref_key_light_theme", false)
                editor.putBoolean("pref_key_follow_device_theme", false)

                // Compact Bottom Floating Toolbar + Swipe Tab Switching
                editor.putBoolean("pref_key_toolbar_bottom", true)
                editor.putBoolean("pref_key_toolbar_top", false)
                editor.putBoolean("pref_key_toolbar_expanded", false)
                editor.putBoolean("pref_key_toolbar_focus_mode", true)
                editor.putBoolean("pref_key_dynamic_toolbar", true)
                editor.putBoolean("pref_key_swipe_toolbar_switch_tabs", true)
                editor.putBoolean("pref_key_use_minimal_bottom_toolbar_while_entering_text", true)

                editor.putBoolean(KEY_DEBLOAT_INIT, true)
            }

            editor.apply()
        } catch (_: Throwable) {
            // Never disrupt app startup
        }
    }
}
