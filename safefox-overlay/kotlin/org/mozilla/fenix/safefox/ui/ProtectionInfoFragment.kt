/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import org.mozilla.fenix.R
import org.mozilla.fenix.safefox.BlocklistSource
import org.mozilla.fenix.safefox.ContentFilterEngine
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/**
 * Read-only Protection Information screen accessible from Fenix Settings.
 * Displays adult protection status, blocked domain count, blocklist version,
 * last successful update date, and an explanation of the protection system.
 *
 * Intentionally provides NO disable, pause, or bypass controls.
 */
class ProtectionInfoFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return inflater.inflate(R.layout.fragment_safefox_protection_info, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.title = getString(R.string.safefox_protection_title)

        val status = ContentFilterEngine.getStatus()
        val numberFormat = NumberFormat.getIntegerInstance()

        view.findViewById<TextView>(R.id.safefox_status_value).text =
            if (status.isFailClosed) {
                getString(R.string.safefox_status_fail_closed)
            } else {
                getString(R.string.safefox_status_active)
            }

        view.findViewById<TextView>(R.id.safefox_domain_count_value).text =
            numberFormat.format(status.blockedDomainCount)

        view.findViewById<TextView>(R.id.safefox_version_value).text =
            status.blocklistVersion

        view.findViewById<TextView>(R.id.safefox_last_update_value).text =
            if (status.lastSuccessfulUpdateEpochMs > 0L) {
                val formatted = DateFormat.getDateTimeInstance(
                    DateFormat.MEDIUM,
                    DateFormat.SHORT,
                ).format(Date(status.lastSuccessfulUpdateEpochMs))
                val sourceLabel = when (status.source) {
                    BlocklistSource.SIGNED_REMOTE_UPDATE -> getString(R.string.safefox_source_remote)
                    BlocklistSource.BUNDLED_BASELINE -> getString(R.string.safefox_source_baseline)
                    BlocklistSource.FAIL_CLOSED_UNINITIALIZED -> getString(R.string.safefox_source_uninitialized)
                }
                "$formatted ($sourceLabel)"
            } else {
                getString(R.string.safefox_last_update_never)
            }
    }
}
