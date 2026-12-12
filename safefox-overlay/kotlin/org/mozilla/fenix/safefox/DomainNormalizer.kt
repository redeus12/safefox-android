/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import java.net.IDN
import java.net.URI
import java.util.Locale

/**
 * Pure URL & domain normalization utility for SafeFox content filtering.
 * Handles scheme unwrapping (view-source:), IDN/Punycode normalization,
 * trailing dots, and internal browser escape-hatch detection.
 */
object DomainNormalizer {

    private val BLOCKED_INTERNAL_PREFIXES = listOf(
        "about:config",
        "about:debugging",
        "about:networking",
        "chrome://geckoview/content/config.xhtml",
        "chrome://global/content/config.xhtml",
    )

    private val SAFE_INTERNAL_SCHEMES = setOf(
        "about",
        "moz-extension",
        "resource",
        "chrome",
        "data",
        "blob",
        "javascript",
        "file",
    )

    private val FILTERABLE_SCHEMES = setOf(
        "http",
        "https",
        "ws",
        "wss",
        "ftp",
    )

    /**
     * Returns true if the URI targets an internal browser configuration or debugging page
     * that could be abused to bypass or tamper with SafeFox protection.
     */
    fun isBlockedInternalUri(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false
        val normalized = unwrapViewSource(rawUri.trim()).lowercase(Locale.US)
        return BLOCKED_INTERNAL_PREFIXES.any { prefix ->
            normalized == prefix ||
                normalized.startsWith("$prefix?") ||
                normalized.startsWith("$prefix#") ||
                normalized.startsWith("$prefix/")
        }
    }

    /**
     * Returns true if this URI is a non-network internal scheme (other than blocked internal pages)
     * that should remain allowed even in fail-closed mode (e.g. about:blank, moz-extension://).
     */
    fun isSafeInternalUri(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return true
        if (isBlockedInternalUri(rawUri)) return false
        val unwrapped = unwrapViewSource(rawUri.trim())
        val colonIdx = unwrapped.indexOf(':')
        if (colonIdx <= 0) return false
        val scheme = unwrapped.substring(0, colonIdx).lowercase(Locale.US)
        return scheme in SAFE_INTERNAL_SCHEMES
    }

    /**
     * Extracts and normalizes the ASCII Punycode hostname from a URL.
     * Returns null if the URI is not a filterable network URL or has no valid host.
     */
    fun extractNormalizedHost(rawUri: String?): String? {
        if (rawUri.isNullOrBlank()) return null
        val unwrapped = unwrapViewSource(rawUri.trim())
        val parsed = try {
            URI(unwrapped)
        } catch (_: Exception) {
            return extractHostFallback(unwrapped)
        }

        val scheme = parsed.scheme?.lowercase(Locale.US) ?: return null
        if (scheme !in FILTERABLE_SCHEMES) return null

        val rawHost = parsed.host ?: extractHostFallback(unwrapped) ?: return null
        return normalizeDomain(rawHost)
    }

    /**
     * Normalizes a bare domain string: trims whitespace, strips leading/trailing dots,
     * lowercases, and converts Unicode IDN labels to ASCII Punycode.
     */
    fun normalizeDomain(rawDomain: String?): String? {
        if (rawDomain.isNullOrBlank()) return null
        var cleaned = rawDomain.trim()
            .trimStart('.')
            .trimEnd('.')
            .lowercase(Locale.US)

        if (cleaned.isEmpty()) return null
        // Strip IPv6 brackets if present
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) {
            cleaned = cleaned.substring(1, cleaned.length - 1)
        }
        // Reject spaces or path separators inside a hostname
        if (cleaned.any { it.isWhitespace() || it == '/' || it == '\\' || it == '?' || it == '#' }) {
            return null
        }

        return try {
            IDN.toASCII(cleaned, IDN.ALLOW_UNASSIGNED)
                .trimEnd('.')
                .lowercase(Locale.US)
                .takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            cleaned
        }
    }

    /**
     * Checks whether [normalizedHost] or any of its parent domain suffixes exist in [blockedDomains].
     * Example: "cdn.sub.adult.example" checks:
     *   1. "cdn.sub.adult.example"
     *   2. "sub.adult.example"
     *   3. "adult.example"
     */
    fun isDomainBlocked(normalizedHost: String, blockedDomains: Set<String>): Boolean {
        if (normalizedHost.isEmpty() || blockedDomains.isEmpty()) return false
        if (normalizedHost in blockedDomains) return true

        var dotIndex = normalizedHost.indexOf('.')
        while (dotIndex != -1 && dotIndex < normalizedHost.length - 1) {
            val suffix = normalizedHost.substring(dotIndex + 1)
            // Only match suffixes that contain at least one dot (never match bare TLDs like "com")
            if (suffix.indexOf('.') != -1 && suffix in blockedDomains) {
                return true
            }
            dotIndex = normalizedHost.indexOf('.', dotIndex + 1)
        }
        return false
    }

    private fun unwrapViewSource(uri: String): String {
        var current = uri
        var depth = 0
        while (current.lowercase(Locale.US).startsWith("view-source:") && depth < 5) {
            current = current.substring("view-source:".length).trim()
            depth++
        }
        return current
    }

    private fun extractHostFallback(uri: String): String? {
        val schemeSep = uri.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = uri.substring(0, schemeSep).lowercase(Locale.US)
        if (scheme !in FILTERABLE_SCHEMES) return null
        val rest = uri.substring(schemeSep + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it == -1) rest.length else it }
        var authority = rest.substring(0, authorityEnd)
        val atIdx = authority.lastIndexOf('@')
        if (atIdx != -1) {
            authority = authority.substring(atIdx + 1)
        }
        val colonIdx = authority.lastIndexOf(':')
        if (colonIdx != -1 && !authority.endsWith("]")) {
            authority = authority.substring(0, colonIdx)
        }
        return normalizeDomain(authority)
    }
}
