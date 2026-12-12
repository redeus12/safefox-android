/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox.ui

import android.content.Context
import android.view.LayoutInflater
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.mozilla.fenix.R
import org.mozilla.fenix.safefox.BlocklistSource
import org.mozilla.fenix.safefox.ContentFilterEngine
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/**
 * Displays the read-only SafeFox Adult Content Protection information dialog
 * directly from Settings without relying on Fenix's internal NavGraph actions.
 *
 * Intentionally provides NO disable, pause, or bypass controls.
 */
object ProtectionInfoDialog {

    fun show(context: Context) {
        try {
            val view = LayoutInflater.from(context)
                .inflate(R.layout.fragment_safefox_protection_info, null, false)

            val status = ContentFilterEngine.getStatus()
            val numberFormat = NumberFormat.getIntegerInstance()

            view.findViewById<TextView>(R.id.safefox_status_value)?.text =
                if (status.isFailClosed) {
                    context.getString(R.string.safefox_status_fail_closed)
                } else {
                    context.getString(R.string.safefox_status_active)
                }

            view.findViewById<TextView>(R.id.safefox_domain_count_value)?.text =
                numberFormat.format(status.blockedDomainCount)

            view.findViewById<TextView>(R.id.safefox_version_value)?.text =
                status.blocklistVersion

            view.findViewById<TextView>(R.id.safefox_last_update_value)?.text =
                if (status.lastSuccessfulUpdateEpochMs > 0L) {
                    val formatted = DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM,
                        DateFormat.SHORT,
                    ).format(Date(status.lastSuccessfulUpdateEpochMs))
                    val sourceLabel = when (status.source) {
                        BlocklistSource.SIGNED_REMOTE_UPDATE ->
                            context.getString(R.string.safefox_source_remote)
                        BlocklistSource.BUNDLED_BASELINE ->
                            context.getString(R.string.safefox_source_baseline)
                        BlocklistSource.FAIL_CLOSED_UNINITIALIZED ->
                            context.getString(R.string.safefox_source_uninitialized)
                    }
                    "$formatted ($sourceLabel)"
                } else {
                    context.getString(R.string.safefox_last_update_never)
                }

            AlertDialog.Builder(context)
                .setView(view)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (_: Throwable) {
            // Never crash Settings UI
        }
    }
}
