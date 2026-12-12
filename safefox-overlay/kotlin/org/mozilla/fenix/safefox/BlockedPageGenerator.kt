/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

import android.util.Base64
import java.nio.charset.StandardCharsets

/**
 * Generates a clean, self-contained HTML blocked page with zero bypass controls.
 * Returned as Base64 so GeckoView's data: URI loader renders it cleanly without
 * truncating at CSS '#' characters.
 */
object BlockedPageGenerator {

    const val BLOCKED_MESSAGE =
        "Access to this website has been blocked because it contains restricted adult content."

    fun buildHtml(): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>Access Blocked - SafeFox</title>
          <style>
            :root {
              color-scheme: light dark;
              --bg: rgb(249, 249, 251);
              --card: rgb(255, 255, 255);
              --text: rgb(21, 20, 26);
              --muted: rgb(91, 91, 102);
              --accent: rgb(215, 0, 34);
              --border: rgb(224, 224, 230);
            }
            @media (prefers-color-scheme: dark) {
              :root {
                --bg: rgb(28, 27, 34);
                --card: rgb(43, 42, 51);
                --text: rgb(251, 251, 254);
                --muted: rgb(207, 207, 216);
                --accent: rgb(255, 106, 117);
                --border: rgb(66, 65, 77);
              }
            }
            * { box-sizing: border-box; }
            body {
              margin: 0;
              min-height: 100vh;
              display: flex;
              align-items: center;
              justify-content: center;
              padding: 24px;
              font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
              background: var(--bg);
              color: var(--text);
            }
            .card {
              max-width: 480px;
              width: 100%;
              background: var(--card);
              border: 1px solid var(--border);
              border-radius: 16px;
              padding: 32px 24px;
              text-align: center;
              box-shadow: 0 4px 20px rgba(0, 0, 0, 0.08);
            }
            .icon {
              width: 56px;
              height: 56px;
              margin: 0 auto 20px;
              border-radius: 50%;
              background: rgba(215, 0, 34, 0.12);
              color: var(--accent);
              display: flex;
              align-items: center;
              justify-content: center;
              font-size: 26px;
              font-weight: 700;
            }
            h1 {
              margin: 0 0 12px;
              font-size: 20px;
              font-weight: 600;
            }
            p {
              margin: 0;
              font-size: 15px;
              line-height: 1.55;
              color: var(--muted);
            }
          </style>
        </head>
        <body>
          <main class="card" role="main">
            <div class="icon" aria-hidden="true">!</div>
            <h1>Website Blocked</h1>
            <p>$BLOCKED_MESSAGE</p>
          </main>
        </body>
        </html>
    """.trimIndent()

    fun buildBase64Html(): String {
        return Base64.encodeToString(
            buildHtml().toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP,
        )
    }
}
