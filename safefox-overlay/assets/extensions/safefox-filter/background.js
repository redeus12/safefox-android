/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

"use strict";

/**
 * SafeFox Layer 2 Built-in WebExtension (hidden from Add-ons Manager, active in normal & private tabs).
 * Blocks adult-content subresources (images, media, iframes, XHR/fetch, WebSockets) and redirects
 * synchronously via webRequest.onBeforeRequest.
 *
 * Security invariant: In Firefox's webRequest pipeline, { cancel: true } is strictly dominant;
 * user-installed extensions (including uBlock Origin) cannot override or un-cancel a block.
 */

const BLOCKED_REDIRECT_URL = "https://www.youtube.com/shorts/WAcII_bdoHI";
const REDIRECT_VIDEO_ID = "WAcII_bdoHI";

let activeDomains = new Set();
let pendingDomains = null;
let isSynced = false;

function normalizeHost(rawUrl) {
  try {
    let urlStr = rawUrl.trim();
    while (urlStr.toLowerCase().startsWith("view-source:")) {
      urlStr = urlStr.slice("view-source:".length).trim();
    }
    const parsed = new URL(urlStr);
    const protocol = parsed.protocol.toLowerCase();
    if (
      protocol !== "http:" &&
      protocol !== "https:" &&
      protocol !== "ws:" &&
      protocol !== "wss:" &&
      protocol !== "ftp:"
    ) {
      return null;
    }
    let host = parsed.hostname.toLowerCase().replace(/^\.+|\.+$/g, "");
    if (host.startsWith("[") && host.endsWith("]")) {
      host = host.slice(1, -1);
    }
    return host || null;
  } catch (_e) {
    return null;
  }
}

const EXPLICIT_HOST_SUBSTRINGS = [
  "porn", "hentai", "xnxx", "xvideos", "xhamster", "redtube", "youporn",
  "rule34", "nhentai", "hanime", "pornhwa", "manhwa18", "sexarab",
  "arabsex", "sexalarab", "aflamsex", "fapello", "qamarin", "chaturbate",
  "stripchat", "bongacams", "onlyfans", "redgifs", "gelbooru", "danbooru",
];

function isHostBlocked(host) {
  if (!host) return false;
  for (let i = 0; i < EXPLICIT_HOST_SUBSTRINGS.length; i++) {
    if (host.includes(EXPLICIT_HOST_SUBSTRINGS[i])) return true;
  }
  if (!isSynced || activeDomains.size === 0) {
    // Layer 1 (Kotlin AppRequestInterceptor) already enforces fail-closed on all navigations.
    // Avoid breaking normal site subresources while initial Native Messaging sync completes.
    return false;
  }
  if (activeDomains.has(host)) return true;
  let dotIdx = host.indexOf(".");
  while (dotIdx !== -1 && dotIdx < host.length - 1) {
    const suffix = host.slice(dotIdx + 1);
    if (suffix.includes(".") && activeDomains.has(suffix)) {
      return true;
    }
    dotIdx = host.indexOf(".", dotIdx + 1);
  }
  return false;
}

browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    const url = details.url;
    if (
      !url ||
      url.startsWith("moz-extension://") ||
      url.startsWith("about:") ||
      url.includes(REDIRECT_VIDEO_ID)
    ) {
      return {};
    }
    const host = normalizeHost(url);
    if (!host) {
      return {};
    }
    if (isHostBlocked(host)) {
      if (details.type === "main_frame") {
        return { redirectUrl: BLOCKED_REDIRECT_URL };
      }
      return { cancel: true };
    }
    return {};
  },
  { urls: ["<all_urls>"] },
  ["blocking"]
);

function connectToNativeEngine() {
  try {
    const port = browser.runtime.connectNative("safefoxFilter");
    port.onMessage.addListener((msg) => {
      if (!msg || typeof msg !== "object") return;
      if (msg.type === "sync_start") {
        pendingDomains = new Set();
      } else if (msg.type === "sync_chunk" && Array.isArray(msg.domains)) {
        if (!pendingDomains) pendingDomains = new Set();
        for (let i = 0; i < msg.domains.length; i++) {
          pendingDomains.add(msg.domains[i]);
        }
      } else if (msg.type === "sync_commit") {
        if (pendingDomains && pendingDomains.size > 0) {
          activeDomains = pendingDomains;
          isSynced = true;
        }
        pendingDomains = null;
      }
    });
    port.onDisconnect.addListener(() => {
      setTimeout(connectToNativeEngine, 2000);
    });
    port.postMessage({ type: "ready" });
  } catch (_e) {
    setTimeout(connectToNativeEngine, 2000);
  }
}

connectToNativeEngine();
