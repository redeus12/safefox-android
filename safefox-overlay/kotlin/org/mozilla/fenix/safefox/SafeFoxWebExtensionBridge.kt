/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Installs and synchronizes SafeFox's Layer 2 hidden Built-in WebExtension.
 *
 * - Installed via WebExtensionController.ensureBuiltIn() -> marked isBuiltIn = true,
 *   hidden from Fenix's Add-ons Manager, impossible to disable/uninstall by users or extensions.
 * - Forced active in Private Browsing via setAllowedInPrivateBrowsing(ext, true).
 * - Syncs active domains in chunks on a background thread over GeckoView Native Messaging
 *   so subresources (images, video, iframes, XHR/fetch, WebSockets, redirects) are blocked synchronously.
 */
object SafeFoxWebExtensionBridge {

    private const val EXTENSION_ID = "safefox-filter@internal.safefox"
    private const val EXTENSION_URI = "resource://android/assets/extensions/safefox-filter/"
    private const val NATIVE_APP_NAME = "safefoxFilter"
    private const val CHUNK_SIZE = 10_000

    private val installed = AtomicBoolean(false)
    private val activePort = AtomicReference<WebExtension.Port?>(null)
    private val syncExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SafeFox-ExtSync").apply { isDaemon = true }
    }

    fun install(runtime: GeckoRuntime) {
        if (!installed.compareAndSet(false, true)) return
        try {
            ContentFilterEngine.addUpdateListener { domains, version ->
                pushDomainsAsync(activePort.get(), domains, version)
            }

            val controller = runtime.webExtensionController
            controller.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept(
                { extension ->
                    if (extension != null) {
                        try {
                            controller.setAllowedInPrivateBrowsing(extension, true)
                            attachNativeMessaging(extension)
                        } catch (_: Throwable) {
                            // Layer 1 remains active & fail-closed
                        }
                    }
                },
                { _ ->
                    // Layer 1 (AppRequestInterceptor) remains active & fail-closed independently
                },
            )
        } catch (_: Throwable) {
            // Never crash GeckoRuntime initialization
        }
    }

    private fun attachNativeMessaging(extension: WebExtension) {
        val portDelegate = object : WebExtension.PortDelegate {
            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                val obj = message as? JSONObject ?: return
                if (obj.optString("type") == "ready") {
                    val (domains, version) = ContentFilterEngine.getActiveDomainsSnapshot()
                    pushDomainsAsync(port, domains, version)
                }
            }

            override fun onDisconnect(port: WebExtension.Port) {
                activePort.compareAndSet(port, null)
            }
        }

        val messageDelegate = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                activePort.set(port)
                port.setDelegate(portDelegate)
                val (domains, version) = ContentFilterEngine.getActiveDomainsSnapshot()
                pushDomainsAsync(port, domains, version)
            }
        }

        extension.setMessageDelegate(messageDelegate, NATIVE_APP_NAME)
    }

    private fun pushDomainsAsync(
        port: WebExtension.Port?,
        domains: Set<String>,
        version: String,
    ) {
        if (port == null || domains.isEmpty()) return
        syncExecutor.execute {
            try {
                port.postMessage(
                    JSONObject()
                        .put("type", "sync_start")
                        .put("version", version)
                        .put("total", domains.size),
                )

                var arr = JSONArray()
                var countInChunk = 0
                for (domain in domains) {
                    arr.put(domain)
                    countInChunk++
                    if (countInChunk >= CHUNK_SIZE) {
                        port.postMessage(
                            JSONObject()
                                .put("type", "sync_chunk")
                                .put("domains", arr),
                        )
                        arr = JSONArray()
                        countInChunk = 0
                    }
                }
                if (countInChunk > 0) {
                    port.postMessage(
                        JSONObject()
                            .put("type", "sync_chunk")
                            .put("domains", arr),
                    )
                }

                port.postMessage(
                    JSONObject()
                        .put("type", "sync_commit")
                        .put("version", version),
                )
            } catch (_: Throwable) {
                // Port disconnected; next reconnect triggers full sync
            }
        }
    }
}
