# SafeFox — Custom Mozilla Firefox Android with Mandatory Adult Content Protection

SafeFox is a modified build of **Mozilla Firefox for Android (Fenix)** (sourced from Mozilla's unified `mozilla-firefox/firefox` repository) that preserves **100% of the official Firefox experience and Mozilla Add-ons ecosystem (including uBlock Origin)** while integrating permanent, fail-closed adult-content protection.

---

## Architecture Highlights
- **Dual-Layer Mandatory Filtering (No Disable / Pause / Bypass Controls):**
  - **Layer 1 (Kotlin — `AppRequestInterceptor`):** Synchronous, fail-closed navigation filter active in normal browsing, private browsing, and Custom Tabs. Blocks internal escape hatches (`about:config`, `chrome://geckoview/content/config.xhtml`, `about:debugging`, `about:networking`).
  - **Layer 2 (Hidden Built-in WebExtension — `ensureBuiltIn`):** Invisible in Add-ons Manager (`isBuiltIn = true`), forced active in private browsing (`incognito: "spanning"` + `setAllowedInPrivateBrowsing(true)`), cancels adult-content subresources (images, videos, iframes, XHR/fetch, WebSockets) and redirects synchronously. User extensions (including uBlock Origin) cannot override `{ cancel: true }`.
- **Official Mozilla Extensions Preserved 100%:** `feature-addons`, `AddonManager`, `AMOAddonsProvider`, `addons.mozilla.org`, extension permissions, settings, updates, and **uBlock Origin** remain untouched.
- **Automatic Signed Blocklist Updates:** Daily GitHub Actions job builds curated NSFW lists (HaGeZi NSFW + OISD NSFW), signs with **Ed25519**, and publishes to GitHub Releases (`blocklist-latest`). SafeFox's `WorkManager` checks the <1 KB manifest every 12 hours over any internet connection, verifies Ed25519 + SHA-256, and swaps atomically. An APK-bundled baseline ensures immediate offline protection and survives "Clear App Data".
- **Read-Only Protection Info UI:** Settings → **Adult Content Protection** shows protection status, blocked domain count, blocklist version, last successful update date, and explanation (no disable toggle).

---

## Security Boundary (Honest Threat Model)
- **What SafeFox enforces:** Permanent adult-content blocking inside SafeFox (normal & private tabs, offline, even if an external VPN is running on the device), resistant to user extensions and Clear App Data.
- **What an Android APK alone cannot enforce:** Preventing its own uninstallation, preventing the user from installing/using another browser (e.g., Chrome), or controlling system-level DNS/VPN settings. Device-wide lockdown requires Android Device Owner / MDM controls.

---

## How to Build Your APK (Easiest Method — GitHub Actions)

### Step 1: Push this repository to GitHub
Create a new repository on GitHub (public or private) and push the contents of this folder:
```bash
git init
git add .
git commit -m "Initial SafeFox Fenix overlay and CI workflows"
git branch -M main
git remote add origin https://github.com/<YOUR_USER>/<YOUR_REPO>.git
git push -u origin main
```

### Step 2: Generate Ed25519 Blocklist Signing Keys (One-Time)
Run `python3 scripts/generate_keys.py` (or in GitHub Codespaces) and add to **Repository Settings → Secrets and variables → Actions**:
- **Secret:** `SAFEFOX_BLOCKLIST_PRIVKEY_PEM` (private key PEM)
- **Variable:** `SAFEFOX_BLOCKLIST_PUBKEY_B64` (public key Base64)

*(Optional for Signed Release APKs)* Add your Android release keystore secrets:
- `SAFEFOX_KEYSTORE_BASE64`, `SAFEFOX_KEYSTORE_PASSWORD`, `SAFEFOX_KEY_ALIAS`, `SAFEFOX_KEY_PASSWORD`

### Step 3: Publish Blocklist & Build APK
1. Open **Actions → Update Signed Adult-Content Blocklist → Run workflow** to publish your first signed `blocklist-latest` release.
2. Open **Actions → Build SafeFox Android APK → Run workflow**.
3. When finished, download **`SafeFox-APKs`** from the workflow run Artifacts and install the `.apk` on your Android device!

---

## Licensing & Trademark Notice
- All SafeFox overlay code is licensed under the **Mozilla Public License 2.0 (MPL-2.0)** in compliance with Mozilla Firefox.
- SafeFox uses a distinct application ID (`com.safefox.browser`) and branding (`SafeFox`) to respect Mozilla's trademark policy and allow side-by-side installation with official Firefox.
