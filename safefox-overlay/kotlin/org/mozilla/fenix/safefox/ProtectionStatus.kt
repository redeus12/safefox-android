/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

/**
 * Immutable snapshot of SafeFox's adult-content protection status,
 * displayed on the read-only Protection Information screen in Settings.
 */
data class ProtectionStatus(
    val isActive: Boolean,
    val isFailClosed: Boolean,
    val blockedDomainCount: Int,
    val blocklistVersion: String,
    val lastSuccessfulUpdateEpochMs: Long,
    val source: BlocklistSource,
)

enum class BlocklistSource {
    BUNDLED_BASELINE,
    SIGNED_REMOTE_UPDATE,
    FAIL_CLOSED_UNINITIALIZED,
}

data class BlocklistManifest(
    val version: String,
    val generatedAtEpochMs: Long,
    val domainCount: Int,
    val sha256Hex: String,
    val downloadUrl: String,
)
