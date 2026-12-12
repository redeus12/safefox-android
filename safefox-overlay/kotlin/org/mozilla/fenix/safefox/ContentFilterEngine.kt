/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.app.Application
import android.content.Context
import android.os.Build
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Core thread-safe, fail-closed adult-content filtering engine for SafeFox.
 *
 * Security invariants:
 * - Always active; exposes NO disable, pause, or bypass API.
 * - Fail-closed: if uninitialized or if blocklist loading fails, all external
 *   network requests are blocked until a valid list is loaded.
 * - Blocks internal browser escape hatches (about:config, chrome://geckoview/content/config.xhtml,
 *   about:debugging, about:networking).
 */
object ContentFilterEngine {

    /**
     * Automatic motivational redirect URL opened whenever an adult site or explicit
     * search query is blocked.
     */
    const val REDIRECT_VIDEO_URL = "https://www.youtube.com/shorts/WAcII_bdoHI"
    private const val REDIRECT_VIDEO_ID = "WAcII_bdoHI"

    private data class Snapshot(
        val initialized: Boolean,
        val domains: Set<String>,
        val version: String,
        val lastUpdatedEpochMs: Long,
        val source: BlocklistSource,
    )

    private val state = AtomicReference(
        Snapshot(
            initialized = false,
            domains = emptySet(),
            version = "uninitialized",
            lastUpdatedEpochMs = 0L,
            source = BlocklistSource.FAIL_CLOSED_UNINITIALIZED,
        ),
    )

    private val initStarted = AtomicBoolean(false)
    private val loaderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SafeFox-BlocklistLoader").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    private val listeners = CopyOnWriteArrayList<(Set<String>, String) -> Unit>()

    /**
     * Returns true only in the main browser UI process, never in GeckoView child processes
     * (:tab0, :gpu, :utility, crash handler).
     */
    fun isMainAppProcess(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Application.getProcessName() == context.packageName
            } else {
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Starts idempotent asynchronous initialization on a background thread so Fenix
     * never freezes or hits OOM on the main UI thread. While loading (<1s), the engine
     * remains fail-closed.
     */
    fun initialize(context: Context) {
        if (!isMainAppProcess(context)) return
        if (!initStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        loaderExecutor.execute {
            try {
                val loaded = BlocklistStorage.loadBestAvailable(appContext)
                if (loaded != null && loaded.domains.isNotEmpty()) {
                    applySnapshot(
                        domains = loaded.domains,
                        version = loaded.version,
                        lastUpdatedEpochMs = loaded.lastUpdatedEpochMs,
                        source = loaded.source,
                    )
                }
            } catch (_: Throwable) {
                // Keep fail-closed state if loading fails
            }
        }
    }

    /**
     * Atomically swaps in a verified domain set (called by BlocklistUpdateWorker or tests).
     */
    fun applyVerifiedBlocklist(
        domains: Set<String>,
        version: String,
        lastUpdatedEpochMs: Long,
        source: BlocklistSource = BlocklistSource.SIGNED_REMOTE_UPDATE,
    ) {
        if (domains.isEmpty()) return // Never degrade to empty list
        applySnapshot(domains, version, lastUpdatedEpochMs, source)
    }

    /**
     * Primary synchronous Layer 1 check called by Fenix's AppRequestInterceptor.onLoadRequest().
     * Returns true if the request MUST be blocked.
     */
    fun shouldBlockUrl(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false

        // 0. Never block or loop the SafeFox motivational redirect video itself
        if (rawUri.contains(REDIRECT_VIDEO_ID)) {
            return false
        }

        // 1. Unconditionally block internal browser configuration/debug escape hatches
        if (DomainNormalizer.isBlockedInternalUri(rawUri)) {
            return true
        }

        // 2. Allow safe non-network internal schemes (about:blank, moz-extension://, etc.)
        if (DomainNormalizer.isSafeInternalUri(rawUri)) {
            return false
        }

        val snapshot = state.get()
        // 3. Fail-closed: if blocklist is not initialized, deny external network loads
        if (!snapshot.initialized || snapshot.domains.isEmpty()) {
            return true
        }

        // 4. Multilingual explicit search-query, path, and hostname pattern filter (Arabic + English)
        if (KeywordFilter.shouldBlockUri(rawUri)) {
            return true
        }

        // 5. Normalize host and perform domain/subdomain blocklist lookup
        val host = DomainNormalizer.extractNormalizedHost(rawUri) ?: return false
        return DomainNormalizer.isDomainBlocked(host, snapshot.domains)
    }

    /**
     * Returns read-only protection status for the Settings -> Adult Content Protection screen.
     */
    fun getStatus(): ProtectionStatus {
        val s = state.get()
        return ProtectionStatus(
            isActive = true,
            isFailClosed = !s.initialized || s.domains.isEmpty(),
            blockedDomainCount = s.domains.size,
            blocklistVersion = s.version,
            lastSuccessfulUpdateEpochMs = s.lastUpdatedEpochMs,
            source = s.source,
        )
    }

    /**
     * Returns current domain set for syncing to the Layer 2 Built-in WebExtension.
     */
    fun getActiveDomainsSnapshot(): Pair<Set<String>, String> {
        val s = state.get()
        return Pair(s.domains, s.version)
    }

    fun addUpdateListener(listener: (Set<String>, String) -> Unit) {
        listeners.add(listener)
    }

    private fun applySnapshot(
        domains: Set<String>,
        version: String,
        lastUpdatedEpochMs: Long,
        source: BlocklistSource,
    ) {
        state.set(
            Snapshot(
                initialized = true,
                domains = domains,
                version = version,
                lastUpdatedEpochMs = lastUpdatedEpochMs,
                source = source,
            ),
        )
        listeners.forEach { listener ->
            try {
                listener(domains, version)
            } catch (_: Throwable) {
                // Keep listeners isolated
            }
        }
    }
}
