/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Multilingual (English, Arabic, Arabizi) explicit search-query, URL-path, and
 * hostname-pattern blocker for SafeFox.
 *
 * Uses whole-token matching on decoded search queries and URL paths to prevent
 * false positives on benign words (e.g., "analysis", "canal", "Essex", "class").
 */
object KeywordFilter {

    /**
     * Unmistakable explicit substrings inside a domain name (catches new/mirror domains
     * automatically even before they appear in external DNS blocklists).
     */
    private val BLOCKED_HOST_SUBSTRINGS = listOf(
        "porn",
        "hentai",
        "xnxx",
        "xvideos",
        "xhamster",
        "redtube",
        "youporn",
        "rule34",
        "nhentai",
        "hanime",
        "pornhwa",
        "manhwa18",
        "sexarab",
        "arabsex",
        "sexalarab",
        "aflamsex",
        "fapello",
        "camgirl",
        "stripchat",
        "chaturbate",
        "bongacams",
        "livejasmin",
        "brazzers",
        "spankbang",
        "eporner",
        "onlyfans",
        "redgifs",
        "gelbooru",
        "danbooru",
        "hitomi.la",
        "qamarin",
        "sexegypt",
        "egysex",
        "egyptsex",
        "sex4egypt",
        "masrysex",
        "3arabsex",
        "sex3arab",
        "arabysexy",
        "xaraby",
        "sexhd",
        "sawa7",
        "aflamk",
        "xxnx",
    )

    /**
     * Exact token matches (English + Arabizi) checked against URL-decoded search queries
     * and URL path segments. Whole-token matching prevents false positives like "analysis".
     */
    private val BLOCKED_LATIN_TOKENS = setOf(
        "porn", "porno", "pornhub", "pornography", "pornstar", "pornstars",
        "xxx", "xnxx", "xxnx", "xvideos", "xhamster", "redtube", "youporn",
        "hentai", "hentay", "hantai", "ecchi", "doujin", "doujinshi",
        "rule34", "r34", "nsfw", "nhentai", "hanime", "ahegao", "futanari",
        "yaoi", "yuri", "pornhwa", "manhwa18", "eroge",
        "anal", "blowjob", "handjob", "footjob", "titjob", "boobjob",
        "gangbang", "threesome", "orgy", "milf", "gilf", "bdsm", "fetish",
        "femdom", "cuckold", "creampie", "bukkake", "deepthroat", "cumshot",
        "cum", "cumming", "ejaculation", "masturbate", "masturbation",
        "dildo", "vibrator", "fleshlight",
        "sex", "sexy", "sextape", "sexvideo", "sexvideos", "seks", "seksy", "siks",
        "nude", "nudes", "naked", "erotic", "erotica", "smut", "lewd", "lewds",
        "camgirl", "camwhore", "onlyfans", "chaturbate", "stripchat", "bongacams",
        "fap", "fapping", "jerkoff", "horny", "slut", "whore", "pussy",
        "cock", "dick", "boobs", "tits", "titties", "nipples", "asshole",
        "fuck", "fucking", "fucked", "motherfucker", "incest",
        "stepmom", "stepsis", "stepsister", "jav", "brazzers", "bangbros",
        "spankbang", "eporner", "beeg", "txxx", "hqporner", "daftsex",
        "sxyprn", "motherless", "porntrex", "fapello", "coomer", "kemono",
        "erome", "redgifs", "gelbooru", "danbooru", "fakku", "tsumino",
        "neek", "neik", "nayek", "sharmota", "sharmouta", "kahba", "qahba",
        "aflamsex", "sexarab", "arabsex", "sexmasry", "sexegypt", "qamarin",
    )

    /**
     * Exact Arabic tokens (pre-normalized: أ/إ/آ -> ا, ة -> ه, ى -> ي, no tashkeel).
     */
    private val BLOCKED_ARABIC_TOKENS = setOf(
        "سكس", "سكسي", "سيكس", "سكسى", "السكس",
        "بورن", "بورنو", "البورن", "بورنهاب", "بورنهب",
        "اباحي", "اباحيه", "اباحيات", "الاباحي", "الاباحيه", "الاباحيات",
        "هنتاي", "هينتاي", "الهنتاي", "الهينتاي", "هنتاى",
        "انال", "انل", "الانال",
        "نيك", "ينيك", "مناك", "منيوك", "النيك", "تنيك", "انيك",
        "شرموطه", "شرموط", "شراميط", "قحبه", "عاهره", "عاهرات",
        "زبر", "زب", "كس", "طيز", "بزاز", "نهود", "مؤخره",
        "عاريه", "عريانه", "عاري", "عراه", "عرايا",
        "دعاره", "لواط", "سحاق", "سحاقيات", "سحاقيه",
        "استمناء", "قذف", "ممحونه", "هايج", "هايجه", "شهواني", "شهوانيه",
        "محارم", "قمرين", "اكس ان اكس اكس",
    )

    /**
     * Multi-word Arabic & English explicit phrases (normalized).
     */
    private val BLOCKED_PHRASES = listOf(
        "افلام سكس",
        "افلام اباحيه",
        "مقاطع سكس",
        "فيديو سكس",
        "فيديوهات سكس",
        "صور سكس",
        "صور عاريه",
        "قصص سكس",
        "قصص جنسيه",
        "سكس عربي",
        "سكس مصري",
        "سكس خليجي",
        "سكس مترجم",
        "سكس محارم",
        "انمي هنتاي",
        "مانجا هنتاي",
        "للكبار فقط",
        "ممارسه الجنس",
        "العاده السريه",
        "بورن هب",
        "adult video",
        "adult videos",
        "adult movies",
        "sex video",
        "sex videos",
        "hardcore sex",
        "anal sex",
        "oral sex",
        "hentai anime",
        "hentai manga",
        "rule 34",
        "18+ video",
    )

    private val SEARCH_QUERY_KEYS = setOf(
        "q", "p", "query", "search_query", "text", "wd", "word", "k", "keyword", "keywords", "s", "search",
    )

    /**
     * Returns true if [rawUri] contains an explicit hostname pattern, explicit search query,
     * or explicit path token in English, Arabic, or Arabizi.
     */
    fun shouldBlockUri(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false

        val host = DomainNormalizer.extractNormalizedHost(rawUri)
        if (host != null && isHostExplicit(host)) {
            return true
        }

        val parsed = try {
            URI(rawUri.trim())
        } catch (_: Exception) {
            // Fallback: scan decoded raw string directly if URI parsing fails
            return containsExplicitText(decodeSafe(rawUri))
        }

        // 1. Check query parameters (search engines, YouTube, Reddit, X, etc.)
        val rawQuery = parsed.rawQuery
        if (!rawQuery.isNullOrBlank()) {
            for (pair in rawQuery.split('&')) {
                val eq = pair.indexOf('=')
                val key = (if (eq > 0) pair.substring(0, eq) else pair).lowercase(Locale.US)
                val value = if (eq > 0 && eq < pair.length - 1) pair.substring(eq + 1) else ""
                if (value.isNotEmpty() && (key in SEARCH_QUERY_KEYS || containsExplicitText(decodeSafe(value)))) {
                    if (containsExplicitText(decodeSafe(value))) {
                        return true
                    }
                }
            }
        }

        // 2. Check decoded URL path & fragment (catches /search/porn, /tag/hentai, /سكس, etc.)
        val rawPath = parsed.rawPath
        if (!rawPath.isNullOrBlank() && containsExplicitText(decodeSafe(rawPath))) {
            return true
        }
        val rawFragment = parsed.rawFragment
        if (!rawFragment.isNullOrBlank() && containsExplicitText(decodeSafe(rawFragment))) {
            return true
        }

        return false
    }

    fun isHostExplicit(normalizedHost: String): Boolean {
        for (pattern in BLOCKED_HOST_SUBSTRINGS) {
            if (normalizedHost.contains(pattern)) {
                return true
            }
        }
        return false
    }

    fun containsExplicitText(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val normalized = normalizeArabicAndLatin(rawText)
        if (normalized.isEmpty()) return false

        // 1. Check multi-word phrases
        for (phrase in BLOCKED_PHRASES) {
            if (normalized.contains(phrase)) {
                return true
            }
        }

        // 2. Tokenize on any non-letter/non-digit delimiter (spaces, /, -, _, +, ., etc.)
        val tokens = tokenize(normalized)
        for (token in tokens) {
            if (token in BLOCKED_LATIN_TOKENS || token in BLOCKED_ARABIC_TOKENS) {
                return true
            }
            // Also catch Arabic prefix forms like "بالسكس", "وسكس", "للهنتاي", "بالبورن"
            if (token.length >= 4 && isArabicToken(token)) {
                val stripped = stripCommonArabicPrefix(token)
                if (stripped in BLOCKED_ARABIC_TOKENS) {
                    return true
                }
            }
        }
        return false
    }

    fun normalizeArabicAndLatin(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                // Strip Arabic tashkeel / diacritics & tatweel
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> continue
                // Normalize Alef variants
                '\u0622', '\u0623', '\u0625', '\u0671' -> sb.append('\u0627')
                // Normalize Teh Marbuta -> Heh
                '\u0629' -> sb.append('\u0647')
                // Normalize Alef Maksura -> Yeh
                '\u0649' -> sb.append('\u064A')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    private fun tokenize(text: String): List<String> {
        val result = ArrayList<String>(16)
        val current = StringBuilder()
        for (ch in text) {
            if (Character.isLetterOrDigit(ch)) {
                current.append(ch)
            } else if (current.isNotEmpty()) {
                result.add(current.toString())
                current.setLength(0)
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    private fun isArabicToken(token: String): Boolean {
        val first = token[0]
        return first in '\u0600'..'\u06FF'
    }

    private fun stripCommonArabicPrefix(token: String): String {
        val prefixes = listOf("وال", "بال", "كال", "فال", "لل", "ال", "و", "ب", "ف", "ل")
        for (p in prefixes) {
            if (token.startsWith(p) && token.length - p.length >= 2) {
                val rest = token.substring(p.length)
                if (rest in BLOCKED_ARABIC_TOKENS) return rest
            }
        }
        return token
    }

    private fun decodeSafe(s: String): String {
        return try {
            // Decode up to twice to defeat double-URL-encoding (%25D8%25B3...)
            val once = URLDecoder.decode(s, StandardCharsets.UTF_8.name())
            if (once.contains('%')) {
                URLDecoder.decode(once, StandardCharsets.UTF_8.name())
            } else {
                once
            }
        } catch (_: Exception) {
            s
        }
    }
}
