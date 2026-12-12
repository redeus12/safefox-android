/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job that automatically checks for signed SafeFox blocklist updates
 * over any active internet connection (NetworkType.CONNECTED).
 *
 * Bandwidth-efficient: fetches the tiny (<1 KB) manifest.json first and only downloads
 * blocklist.gz when a newer version is available.
 * Safe: verifies Ed25519 signature + SHA-256 + minimum domain count before atomic swap.
 */
class BlocklistUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val manifestBytes = httpGetBytes(MANIFEST_URL) ?: return Result.retry()
            val manifest = BlocklistStorage.parseManifestJson(manifestBytes) ?: return Result.failure()

            val currentStatus = ContentFilterEngine.getStatus()
            if (currentStatus.source == BlocklistSource.SIGNED_REMOTE_UPDATE &&
                currentStatus.blocklistVersion == manifest.version
            ) {
                return Result.success()
            }

            val sigBytes = httpGetBytes(MANIFEST_SIG_URL) ?: return Result.retry()
            val signatureBase64 = String(sigBytes, StandardCharsets.UTF_8).trim()
            if (!BlocklistVerifier.verifyManifestSignature(manifestBytes, signatureBase64)) {
                return Result.failure()
            }

            val payloadUrl = manifest.downloadUrl.takeIf { it.startsWith("https://") }
                ?: BLOCKLIST_URL
            val gzipBytes = httpGetBytes(payloadUrl) ?: return Result.retry()

            val parsedDomains = BlocklistStorage.parseGzipDomains(gzipBytes)
            if (!BlocklistVerifier.verifyPayloadIntegrity(
                    gzipBytes = gzipBytes,
                    expectedSha256Hex = manifest.sha256Hex,
                    parsedDomainCount = parsedDomains.size,
                )
            ) {
                return Result.failure()
            }

            BlocklistStorage.saveVerifiedUpdate(
                context = applicationContext,
                manifestBytes = manifestBytes,
                signatureBase64 = signatureBase64,
                gzipBytes = gzipBytes,
            )
            ContentFilterEngine.applyVerifiedBlocklist(
                domains = parsedDomains,
                version = manifest.version,
                lastUpdatedEpochMs = manifest.generatedAtEpochMs,
                source = BlocklistSource.SIGNED_REMOTE_UPDATE,
            )
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun httpGetBytes(urlString: String): ByteArray? {
        if (!urlString.startsWith("https://")) return null
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SafeFox-BlocklistUpdater/1.0")
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "safefox_blocklist_periodic_update"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        /**
         * Base URL for signed GitHub Release blocklist assets.
         * Automatically replaced by scripts/apply_patches.py using SAFEFOX_UPDATE_BASE_URL.
         */
        @Volatile
        var updateBaseUrl: String =
            "https://github.com/OWNER/REPO/releases/download/blocklist-latest"

        private val MANIFEST_URL: String get() = "$updateBaseUrl/manifest.json"
        private val MANIFEST_SIG_URL: String get() = "$updateBaseUrl/manifest.sig"
        private val BLOCKLIST_URL: String get() = "$updateBaseUrl/blocklist.gz"

        fun schedule(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val request = PeriodicWorkRequestBuilder<BlocklistUpdateWorker>(12, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            } catch (_: Throwable) {
                // Never crash app startup if WorkManager is unavailable in a non-main process
            }
        }
    }
}
