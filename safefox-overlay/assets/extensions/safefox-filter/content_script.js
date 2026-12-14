/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

"use strict";

/**
 * SafeFox Layer 2 Page Title & Metadata Scanner.
 * Catches newly created or mirror Egyptian/Arabic/international adult domains
 * whose domain names are not yet listed in external DNS blocklists, by inspecting
 * <title>, <meta description/keywords/og:title>, and <h1> at load time.
 */

(() => {
  const REDIRECT_URL = "https://www.youtube.com/shorts/WAcII_bdoHI";
  const REDIRECT_ID = "WAcII_bdoHI";

  const SAFE_ALLOW_SUFFIXES = [
    "wikipedia.org",
    "wikimedia.org",
    "github.com",
    "mozilla.org",
    "google.com",
    "bing.com",
    "duckduckgo.com",
    "youtube.com",
    "youtu.be",
  ];

  const BLOCKED_PHRASES = [
    "سكس مصري",
    "سكس عربي",
    "سكس خليجي",
    "سكس مترجم",
    "سكس محارم",
    "افلام سكس",
    "مقاطع سكس",
    "فيديو سكس",
    "فيديوهات سكس",
    "موقع سكس",
    "صور سكس",
    "قصص سكس",
    "قصص جنسيه",
    "نيك مصري",
    "نيك عربي",
    "افلام اباحيه",
    "مواقع اباحيه",
    "انمي هنتاي",
    "مانجا هنتاي",
    "شرموطه مصريه",
    "بورن هب",
    "بورن هاب",
    "free porn",
    "porn videos",
    "xxx videos",
    "hentai videos",
    "adult videos",
    "watch hentai",
  ];

  const BLOCKED_TOKENS = new Set([
    "سكس", "سكسي", "سيكس", "سكسى", "السكس",
    "بورن", "بورنو", "البورن", "بورنهاب", "بورنهب",
    "هنتاي", "هينتاي", "الهنتاي", "هنتاى",
    "اباحي", "اباحيه", "اباحيات", "الاباحي", "الاباحيه",
    "نيك", "ينيك", "منيوك", "شرموطه", "شراميط", "قحبه", "ممحونه",
    "xnxx", "xxnx", "xvideos", "pornhub", "xhamster", "redtube", "youporn",
    "nhentai", "hanime", "rule34", "chaturbate", "stripchat", "bongacams",
    "onlyfans", "spankbang", "eporner", "fapello", "brazzers",
  ]);

  function isSafeHost(hostname) {
    if (!hostname) return true;
    if (window.location.href.includes(REDIRECT_ID)) return true;
    const h = hostname.toLowerCase();
    for (let i = 0; i < SAFE_ALLOW_SUFFIXES.length; i++) {
      const s = SAFE_ALLOW_SUFFIXES[i];
      if (h === s || h.endsWith("." + s)) return true;
    }
    return false;
  }

  function normalizeText(input) {
    if (!input) return "";
    return input
      .replace(/[\u064B-\u065F\u0670\u0640]/g, "")
      .replace(/[\u0622\u0623\u0625\u0671]/g, "\u0627")
      .replace(/\u0629/g, "\u0647")
      .replace(/\u0649/g, "\u064A")
      .toLowerCase();
  }

  function containsExplicit(rawText) {
    const norm = normalizeText(rawText);
    if (!norm) return false;
    for (let i = 0; i < BLOCKED_PHRASES.length; i++) {
      if (norm.includes(BLOCKED_PHRASES[i])) return true;
    }
    const tokens = norm.split(/[^\p{L}\p{N}]+/u);
    for (let i = 0; i < tokens.length; i++) {
      if (tokens[i] && BLOCKED_TOKENS.has(tokens[i])) return true;
    }
    return false;
  }

  let triggered = false;
  function enforceBlock() {
    if (triggered) return;
    triggered = true;
    try {
      if (document.documentElement) {
        document.documentElement.style.setProperty("display", "none", "important");
      }
      if (window.top === window.self) {
        window.location.replace(REDIRECT_URL);
      } else if (document.documentElement) {
        document.documentElement.innerHTML = "";
      }
    } catch (_e) {}
  }

  function scanPageMetadata() {
    if (triggered || isSafeHost(window.location.hostname)) return;
    try {
      if (containsExplicit(document.title)) {
        enforceBlock();
        return;
      }
      const selectors = [
        'meta[name="description"]',
        'meta[name="keywords"]',
        'meta[property="og:title"]',
        'meta[property="og:description"]',
      ];
      for (let i = 0; i < selectors.length; i++) {
        const el = document.querySelector(selectors[i]);
        const content = el ? el.getAttribute("content") : "";
        if (content && containsExplicit(content)) {
          enforceBlock();
          return;
        }
      }
      const h1 = document.querySelector("h1");
      if (h1 && containsExplicit(h1.textContent)) {
        enforceBlock();
      }
    } catch (_e) {}
  }

  if (!isSafeHost(window.location.hostname)) {
    scanPageMetadata();
    document.addEventListener("DOMContentLoaded", scanPageMetadata, { once: true });
    window.addEventListener("load", scanPageMetadata, { once: true });
    try {
      const obs = new MutationObserver(scanPageMetadata);
      const startObs = () => {
        if (document.head || document.documentElement) {
          obs.observe(document.head || document.documentElement, {
            childList: true,
            subtree: true,
            characterData: true,
          });
        }
      };
      if (document.head || document.documentElement) startObs();
      else document.addEventListener("DOMContentLoaded", startObs, { once: true });
    } catch (_e) {}
  }
})();
