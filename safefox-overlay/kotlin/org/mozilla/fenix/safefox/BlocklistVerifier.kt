/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale

/**
 * Cryptographic & structural verifier for downloaded SafeFox blocklist updates.
 * Prevents corrupted, truncated, or forged updates from weakening protection.
 */
object BlocklistVerifier {

    /**
     * Minimum domain count required for a remote update to be accepted.
     * Prevents an attacker or broken upstream feed from pushing an empty list.
     */
    const val MIN_VALID_REMOTE_DOMAINS = 100

    /**
     * Base64-encoded X.509/SPKI Ed25519 public key used to verify manifest.json signatures.
     * Replace via scripts/generate_keys.py or CI build variable SAFEFOX_BLOCKLIST_PUBKEY_B64.
     */
    @Volatile
    var pinnedPublicKeySpkiBase64: String =
        "MCowBQYDK2VwAyEAPlaceholderReplaceWithGeneratedEd25519PublicKey="

    /**
     * Verifies the Ed25519 signature over [manifestBytes].
     */
    fun verifyManifestSignature(
        manifestBytes: ByteArray,
        signatureBase64: String,
        publicKeySpkiBase64: String = pinnedPublicKeySpkiBase64,
    ): Boolean {
        if (manifestBytes.isEmpty() || signatureBase64.isBlank()) return false
        return try {
            val pubKeyBytes = Base64.getDecoder().decode(publicKeySpkiBase64.trim())
            val sigBytes = Base64.getDecoder().decode(signatureBase64.trim())
            val keySpec = X509EncodedKeySpec(pubKeyBytes)
            val keyFactory = KeyFactory.getInstance("Ed25519")
            val publicKey = keyFactory.generatePublic(keySpec)

            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(publicKey)
            verifier.update(manifestBytes)
            verifier.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Computes lowercase hexadecimal SHA-256 of [bytes].
     */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }

    /**
     * Constant-time verification of SHA-256 digest and sanity checks on parsed domain count.
     */
    fun verifyPayloadIntegrity(
        gzipBytes: ByteArray,
        expectedSha256Hex: String,
        parsedDomainCount: Int,
        minDomainsRequired: Int = MIN_VALID_REMOTE_DOMAINS,
    ): Boolean {
        if (gzipBytes.isEmpty()) return false
        if (parsedDomainCount < minDomainsRequired) return false
        val actual = sha256Hex(gzipBytes)
        val expected = expectedSha256Hex.trim().lowercase(Locale.US)
        if (actual.length != expected.length) return false
        var diff = 0
        for (i in actual.indices) {
            diff = diff or (actual[i].code xor expected[i].code)
        }
        return diff == 0
    }
}
