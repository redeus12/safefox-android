# SafeFox Testing & Verification Guide

> **Policy:** Do not claim any browser feature works until it has been verified on a real Android device or emulator using the built APK from GitHub Actions (`SafeFox-APKs`).

## 1. Automated Verification (Runs Locally & in CI)
Run the standalone Java 21 verification suite:
```bash
mkdir -p build/test-classes
javac -d build/test-classes tests/SafeFoxCoreVerification.java
java -cp build/test-classes SafeFoxCoreVerification
```
Verifies:
- Exact domain matching, subdomain suffix matching, trailing dots, IDN/Punycode normalization, and `view-source:` unwrapping.
- Internal escape-hatch blocking (`about:config`, `chrome://geckoview/content/config.xhtml`, `about:debugging`, `about:networking`).
- Ed25519 cryptographic signature acceptance for valid manifests and rejection for tampered manifests.

## 2. On-Device / Emulator Verification Checklist (After Installing Built APK)

| # | Test Case | Expected Result | Status |
| :-: | :--- | :--- | :-: |
| 1 | Side-by-side coexistence | SafeFox (`com.safefox.browser`) installs cleanly alongside official Firefox (`org.mozilla.firefox`) without overwriting data. | [ ] |
| 2 | Normal HTTPS browsing | `https://wikipedia.org`, `https://github.com`, `https://youtube.com` load cleanly with valid HTTPS padlocks and zero certificate warnings. | [ ] |
| 3 | Adult domain blocking (Normal Mode) | Navigating to a blocked domain displays: *"Access to this website has been blocked because it contains restricted adult content."* with no bypass button. | [ ] |
| 4 | Adult domain blocking (Private Mode) | Opening a Private Tab and visiting a blocked domain is blocked identically. | [ ] |
| 5 | Subresource & redirect blocking | Embedded images/videos/iframes or redirects pointing to blocked domains are cancelled by Layer 2 Built-in WebExtension. | [ ] |
| 6 | Escape-hatch lockdown | `about:config`, `chrome://geckoview/content/config.xhtml`, `about:debugging`, and 5-tap secret settings in About screen are blocked/disabled. | [ ] |
| 7 | Official AMO & uBlock Origin | Open Add-ons Manager and `https://addons.mozilla.org/android/`. Install **uBlock Origin** + 2 other compatible extensions. Verify settings open, ad-blocking works, updates check works, and extensions survive browser restart. | [ ] |
| 8 | Extension independence | With uBlock Origin active (and after installing other extensions), adult domains remain blocked in both normal and private browsing; SafeFox filter does **not** appear in Add-ons Manager. | [ ] |
| 9 | Persistence after restart & Clear Data | Force-stop and restart browser -> protection remains active. Clear App Data -> falls back immediately to APK-bundled baseline (fail-closed). | [ ] |
| 10 | Protection Info UI | Settings → **Adult Content Protection** displays Active status, blocked domain count, blocklist version, last update date, and explanation — with **no disable toggle**. | [ ] |
| 11 | Core Firefox features | Tabs, Bookmarks, History, Downloads, Password Manager, and Firefox Sync work normally. | [ ] |
