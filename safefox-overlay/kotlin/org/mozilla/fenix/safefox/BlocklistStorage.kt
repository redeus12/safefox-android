/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

/**
 * Manages persistence of SafeFox blocklists:
 * 1. Verified signed remote updates stored atomically in internal app storage.
 * 2. Read-only APK-bundled baseline in assets/safefox/ (survives Clear App Data & offline boots).
 */
object BlocklistStorage {

    private const val STORAGE_DIR = "safefox"
    private const val ACTIVE_LIST_FILE = "blocklist.gz"
    private const val ACTIVE_MANIFEST_FILE = "manifest.json"
    private const val ACTIVE_SIG_FILE = "manifest.sig"

    private const val ASSET_BASELINE_LIST = "safefox/baseline.dat"
    private const val ASSET_BASELINE_MANIFEST = "safefox/baseline_manifest.json"

    data class LoadedBlocklist(
        val domains: Set<String>,
        val version: String,
        val lastUpdatedEpochMs: Long,
        val source: BlocklistSource,
    )

    /**
     * Loads the latest verified remote update if present and valid; otherwise falls back
     * to the read-only APK-bundled baseline. Returns null only if both are unreadable.
     */
    fun loadBestAvailable(context: Context): LoadedBlocklist? {
        loadVerifiedLocalUpdate(context)?.let { return it }
        return loadBundledBaseline(context)
    }

    /**
     * Atomically saves a newly verified remote update (manifest, signature, and gzipped payload).
     */
    fun saveVerifiedUpdate(
        context: Context,
        manifestBytes: ByteArray,
        signatureBase64: String,
        gzipBytes: ByteArray,
    ) {
        val dir = File(context.filesDir, STORAGE_DIR).apply { mkdirs() }
        writeAtomic(File(dir, ACTIVE_LIST_FILE), gzipBytes)
        writeAtomic(File(dir, ACTIVE_MANIFEST_FILE), manifestBytes)
        writeAtomic(
            File(dir, ACTIVE_SIG_FILE),
            signatureBase64.trim().toByteArray(StandardCharsets.UTF_8),
        )
    }

    /**
     * Parses a gzipped newline-delimited list of domains into a normalized Set.
     */
    fun parseGzipDomains(gzipBytes: ByteArray): Set<String> {
        return parseGzipDomains(ByteArrayInputStream(gzipBytes))
    }

    fun parseGzipDomains(input: InputStream): Set<String> {
        val result = HashSet<String>(131072)
        GZIPInputStream(input, 32768).use { gzip ->
            BufferedReader(InputStreamReader(gzip, StandardCharsets.UTF_8), 32768).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty() && trimmed[0] != '#') {
                        // Fast path: build_blocklist.py already outputs lowercase ASCII Punycode.
                        // Avoid calling IDN.toASCII() 500k+ times on startup.
                        if (isCleanAsciiDomain(trimmed)) {
                            result.add(trimmed)
                        } else {
                            DomainNormalizer.normalizeDomain(trimmed)?.let { result.add(it) }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return result
    }

    private fun isCleanAsciiDomain(s: String): Boolean {
        if (s.isEmpty() || s[0] == '.' || s[s.length - 1] == '.') return false
        for (i in s.indices) {
            val c = s[i]
            val ok = (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '.'
            if (!ok) return false
        }
        return true
    }

    fun parseManifestJson(bytes: ByteArray): BlocklistManifest? {
        return try {
            val json = JSONObject(String(bytes, StandardCharsets.UTF_8))
            BlocklistManifest(
                version = json.getString("version"),
                generatedAtEpochMs = json.getLong("generated_at_epoch_ms"),
                domainCount = json.getInt("domain_count"),
                sha256Hex = json.getString("sha256"),
                downloadUrl = json.optString("download_url", ""),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun loadVerifiedLocalUpdate(context: Context): LoadedBlocklist? {
        return try {
            val dir = File(context.filesDir, STORAGE_DIR)
            val listFile = File(dir, ACTIVE_LIST_FILE)
            val manifestFile = File(dir, ACTIVE_MANIFEST_FILE)
            val sigFile = File(dir, ACTIVE_SIG_FILE)
            if (!listFile.exists() || !manifestFile.exists() || !sigFile.exists()) return null

            val manifestBytes = AtomicFile(manifestFile).readFully()
            val sigText = String(AtomicFile(sigFile).readFully(), StandardCharsets.UTF_8)
            if (!BlocklistVerifier.verifyManifestSignature(manifestBytes, sigText)) {
                return null
            }
            val manifest = parseManifestJson(manifestBytes) ?: return null
            val gzipBytes = AtomicFile(listFile).readFully()
            val domains = parseGzipDomains(gzipBytes)
            if (!BlocklistVerifier.verifyPayloadIntegrity(gzipBytes, manifest.sha256Hex, domains.size)) {
                return null
            }

            LoadedBlocklist(
                domains = domains,
                version = manifest.version,
                lastUpdatedEpochMs = manifest.generatedAtEpochMs,
                source = BlocklistSource.SIGNED_REMOTE_UPDATE,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun loadBundledBaseline(context: Context): LoadedBlocklist? {
        return try {
            val manifestBytes = context.assets.open(ASSET_BASELINE_MANIFEST).use { it.readBytes() }
            val manifest = parseManifestJson(manifestBytes) ?: return null
            val domains = context.assets.open(ASSET_BASELINE_LIST).use { parseGzipDomains(it) }
            if (domains.isEmpty()) return null
            LoadedBlocklist(
                domains = domains,
                version = manifest.version,
                lastUpdatedEpochMs = manifest.generatedAtEpochMs,
                source = BlocklistSource.BUNDLED_BASELINE,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val atomicFile = AtomicFile(target)
        val out = atomicFile.startWrite()
        try {
            out.write(bytes)
            atomicFile.finishWrite(out)
        } catch (e: Exception) {
            atomicFile.failWrite(out)
            throw e
        }
    }
}
