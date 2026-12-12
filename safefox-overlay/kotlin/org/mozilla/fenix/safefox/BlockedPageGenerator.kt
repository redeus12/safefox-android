/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package org.mozilla.fenix.safefox

/**
 * Generates a clean, self-contained HTML blocked page with zero bypass controls.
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
              --bg: #f9f9fb;
              --card: #ffffff;
              --text: #15141a;
              --muted: #5b5b66;
              --accent: #d70022;
              --border: #e0e0e6;
            }
            @media (prefers-color-scheme: dark) {
              :root {
                --bg: #1c1b22;
                --card: #2b2a33;
                --text: #fbfbfe;
                --muted: #cfcfd8;
                --accent: #ff6a75;
                --border: #42414d;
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
              font-size: 28px;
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
            <div class="icon" aria-hidden="true">&#x1F6E1;</div>
            <h1>Website Blocked</h1>
            <p>$BLOCKED_MESSAGE</p>
          </main>
        </body>
        </html>
    """.trimIndent()
}
