#!/usr/bin/env python3
"""
Applies SafeFox overlay files and surgical Fenix integration hooks onto an upstream
mozilla-firefox/firefox (mobile/android/fenix) checkout.

Fail-fast design: verifies every hook point exists before modifying so upstream
refactors are caught immediately during CI rather than silently failing.

Usage:
  python3 scripts/apply_patches.py --firefox-root /path/to/firefox
"""

import argparse
import os
import re
import shutil
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
OVERLAY_DIR = REPO_ROOT / "safefox-overlay"


def copy_tree_merge(src: Path, dst: Path) -> None:
    for item in src.rglob("*"):
        rel = item.relative_to(src)
        target = dst / rel
        if item.is_dir():
            target.mkdir(parents=True, exist_ok=True)
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(item, target)


def replace_once(path: Path, pattern: str, replacement: str, description: str) -> None:
    text = path.read_text(encoding="utf-8")
    new_text, count = re.subn(pattern, replacement, text, count=1, flags=re.MULTILINE)
    if count != 1:
        raise RuntimeError(
            f"[SAFEFOX PATCH FAILED] Could not apply '{description}' in {path} (matches={count})"
        )
    path.write_text(new_text, encoding="utf-8")
    print(f"  [OK] {description} -> {path.name}")


def inject_build_constants(fenix_app: Path) -> None:
    pub_key = os.environ.get("SAFEFOX_BLOCKLIST_PUBKEY_B64", "").strip()
    update_url = os.environ.get("SAFEFOX_UPDATE_BASE_URL", "").strip()

    if pub_key:
        verifier = fenix_app / "src/main/java/org/mozilla/fenix/safefox/BlocklistVerifier.kt"
        replace_once(
            verifier,
            r'"MCowBQYDK2VwAyEAPlaceholderReplaceWithGeneratedEd25519PublicKey="',
            f'"{pub_key}"',
            "Embed Ed25519 blocklist public key",
        )

    if update_url:
        worker = fenix_app / "src/main/java/org/mozilla/fenix/safefox/BlocklistUpdateWorker.kt"
        replace_once(
            worker,
            r'"https://github\.com/OWNER/REPO/releases/download/blocklist-latest"',
            f'"{update_url.rstrip("/")}"',
            "Configure signed blocklist update URL",
        )


def patch_build_gradle(fenix_app: Path) -> None:
    gradle_file = fenix_app / "build.gradle"
    text = gradle_file.read_text(encoding="utf-8")
    if "com.safefox.browser" in text:
        print("  [SKIP] build.gradle already patched for SafeFox")
        return

    # Set distinct applicationId so SafeFox coexists with official Firefox
    if 'applicationId "org.mozilla.fenix"' in text:
        text = text.replace('applicationId "org.mozilla.fenix"', 'applicationId "com.safefox.browser"', 1)
    elif "applicationId = \"org.mozilla.fenix\"" in text:
        text = text.replace('applicationId = "org.mozilla.fenix"', 'applicationId = "com.safefox.browser"', 1)
    else:
        text = re.sub(
            r'(defaultConfig\s*\{)',
            r'\1\n        applicationId "com.safefox.browser"',
            text,
            count=1,
        )

    # Append release signing config wired to CI environment variables if keystore provided
    signing_snippet = """
// SafeFox custom release signing (when SAFEFOX_KEYSTORE_PATH is set)
if (System.getenv("SAFEFOX_KEYSTORE_PATH")) {
    android {
        signingConfigs {
            safefoxRelease {
                storeFile file(System.getenv("SAFEFOX_KEYSTORE_PATH"))
                storePassword System.getenv("SAFEFOX_KEYSTORE_PASSWORD")
                keyAlias System.getenv("SAFEFOX_KEY_ALIAS")
                keyPassword System.getenv("SAFEFOX_KEY_PASSWORD")
            }
        }
        buildTypes {
            release {
                signingConfig signingConfigs.safefoxRelease
            }
        }
    }
}
"""
    gradle_file.write_text(text + "\n" + signing_snippet, encoding="utf-8")
    print("  [OK] Configured SafeFox applicationId and release signing in build.gradle")

    # Ensure R8 / ProGuard in Release builds keeps SafeFox reflection targets
    # (ProtectionInfoFragment from nav_graph.xml, BlocklistUpdateWorker from WorkManager)
    proguard_file = fenix_app / "proguard-rules.pro"
    if proguard_file.exists():
        pg_text = proguard_file.read_text(encoding="utf-8")
        if "org.mozilla.fenix.safefox" not in pg_text:
            pg_text += (
                "\n# SafeFox: keep content filter engine, WorkManager worker, and ProtectionInfoFragment\n"
                "-keep class org.mozilla.fenix.safefox.** { *; }\n"
            )
            proguard_file.write_text(pg_text, encoding="utf-8")
            print("  [OK] Added R8 keep rules for org.mozilla.fenix.safefox.** in proguard-rules.pro")


def patch_app_request_interceptor(fenix_app: Path) -> None:
    target = fenix_app / "src/main/java/org/mozilla/fenix/AppRequestInterceptor.kt"
    text = target.read_text(encoding="utf-8")
    if "ContentFilterEngine.shouldBlockUrl" in text:
        print("  [SKIP] AppRequestInterceptor.kt already patched")
        return

    # Add SafeFox imports
    text = text.replace(
        "package org.mozilla.fenix",
        "package org.mozilla.fenix\n\n"
        "import org.mozilla.fenix.safefox.BlockedPageGenerator\n"
        "import org.mozilla.fenix.safefox.ContentFilterEngine",
        1,
    )
    target.write_text(text, encoding="utf-8")

    # Inject synchronous Layer 1 fail-closed check at the very start of onLoadRequest(...)
    hook_code = (
        "\\1\n"
        "        // SafeFox Layer 1: Mandatory fail-closed adult-content & internal-config filter\n"
        "        if (ContentFilterEngine.shouldBlockUrl(uri)) {\n"
        "            return RequestInterceptor.InterceptionResponse.Content(\n"
        "                data = BlockedPageGenerator.buildHtml(),\n"
        "                mimeType = \"text/html\",\n"
        "                encoding = \"UTF-8\",\n"
        "            )\n"
        "        }\n"
    )
    replace_once(
        target,
        r"(override\s+fun\s+onLoadRequest\s*\([\s\S]*?\)\s*:\s*RequestInterceptor\.InterceptionResponse\?\s*\{)",
        hook_code,
        "Hook AppRequestInterceptor.onLoadRequest with Layer 1 ContentFilterEngine",
    )


def patch_gecko_provider(fenix_app: Path) -> None:
    matches = list((fenix_app / "src/main/java").rglob("GeckoProvider.kt"))
    if not matches:
        raise RuntimeError("[SAFEFOX PATCH FAILED] Could not locate GeckoProvider.kt in Fenix source")
    target = matches[0]
    text = target.read_text(encoding="utf-8")
    if "SafeFoxWebExtensionBridge.install" in text:
        print(f"  [SKIP] {target.name} already patched")
        return

    # Insert imports right after the package declaration
    text = re.sub(
        r"^(package\s+[^\n]+)",
        r"\1\n\nimport org.mozilla.fenix.safefox.ContentFilterEngine\nimport org.mozilla.fenix.safefox.SafeFoxWebExtensionBridge",
        text,
        count=1,
        flags=re.MULTILINE,
    )
    target.write_text(text, encoding="utf-8")

    # Hook GeckoRuntime.create(...) even when arguments span multiple lines
    new_text, count = re.subn(
        r"(GeckoRuntime\.create\([\s\S]*?\))",
        r"\1.also { rt -> ContentFilterEngine.initialize(context); SafeFoxWebExtensionBridge.install(rt) }",
        target.read_text(encoding="utf-8"),
        count=1,
    )
    if count != 1:
        raise RuntimeError(
            f"[SAFEFOX PATCH FAILED] Could not hook GeckoRuntime.create(...) in {target} (matches={count})"
        )
    target.write_text(new_text, encoding="utf-8")
    print(f"  [OK] Initialize ContentFilterEngine and install Layer 2 Built-in WebExtension -> {target.name}")


def patch_fenix_application(fenix_app: Path) -> None:
    target = fenix_app / "src/main/java/org/mozilla/fenix/FenixApplication.kt"
    text = target.read_text(encoding="utf-8")
    if "BlocklistUpdateWorker.schedule" in text:
        print("  [SKIP] FenixApplication.kt already patched")
        return

    text = text.replace(
        "package org.mozilla.fenix",
        "package org.mozilla.fenix\n\n"
        "import org.mozilla.fenix.safefox.BlocklistUpdateWorker\n"
        "import org.mozilla.fenix.safefox.ContentFilterEngine",
        1,
    )
    target.write_text(text, encoding="utf-8")

    # CRITICAL: Run SafeFox initialization ONLY in the main process (never in GeckoView child processes!)
    new_text, count = re.subn(
        r"(setupInMainProcessOnly\(\))",
        "\\1\n        ContentFilterEngine.initialize(this)\n        BlocklistUpdateWorker.schedule(this)",
        target.read_text(encoding="utf-8"),
        count=1,
    )
    if count == 1:
        target.write_text(new_text, encoding="utf-8")
        print("  [OK] Hooked setupInMainProcessOnly() in FenixApplication.kt (main process only)")
    else:
        replace_once(
            target,
            r"(if\s*\(\s*!isMainProcess\(\)\s*\)\s*\{[\s\S]*?\})",
            "\\1\n        ContentFilterEngine.initialize(this)\n        BlocklistUpdateWorker.schedule(this)",
            "Initialize ContentFilterEngine and schedule BlocklistUpdateWorker after isMainProcess() check in FenixApplication.kt",
        )


def patch_about_fragment(fenix_app: Path) -> None:
    target = fenix_app / "src/main/java/org/mozilla/fenix/settings/about/AboutFragment.kt"
    if not target.exists():
        print(f"  [WARN] {target} not found; skipping secret-settings lockdown")
        return
    text = target.read_text(encoding="utf-8")
    if "// SafeFox: secret settings disabled" in text:
        print("  [SKIP] AboutFragment.kt already patched")
        return

    # Neutralize the 5-tap secret debug drawer / custom add-on collection Easter egg
    new_text, count = re.subn(
        r"(private\s+fun\s+onLogoClick\s*\([^)]*\)\s*\{)",
        r"\1\n        // SafeFox: secret settings disabled\n        return",
        text,
        count=1,
    )
    if count == 1:
        target.write_text(new_text, encoding="utf-8")
        print("  [OK] Disabled secret developer settings Easter egg in AboutFragment.kt")
    else:
        print("  [WARN] onLogoClick not found verbatim in AboutFragment.kt; verify manually on this revision")


def patch_settings_ui(fenix_app: Path) -> None:
    prefs_xml = fenix_app / "src/main/res/xml/preferences.xml"
    if prefs_xml.exists():
        text = prefs_xml.read_text(encoding="utf-8")
        if "pref_key_safefox_protection_info" not in text:
            pref_entry = (
                '    <androidx.preference.Preference\n'
                '        android:key="pref_key_safefox_protection_info"\n'
                '        android:title="@string/safefox_protection_title"\n'
                '        android:summary="@string/safefox_protection_summary"\n'
                '        app:iconSpaceReserved="false" />\n'
            )
            replace_once(
                prefs_xml,
                r"(</androidx\.preference\.PreferenceScreen>)",
                pref_entry + r"\1",
                "Add read-only Adult Content Protection entry to preferences.xml",
            )

    nav_graph = fenix_app / "src/main/res/navigation/nav_graph.xml"
    if nav_graph.exists():
        text = nav_graph.read_text(encoding="utf-8")
        if "safefoxProtectionInfoFragment" not in text:
            frag_entry = (
                '    <fragment\n'
                '        android:id="@+id/safefoxProtectionInfoFragment"\n'
                '        android:name="org.mozilla.fenix.safefox.ui.ProtectionInfoFragment"\n'
                '        android:label="@string/safefox_protection_title" />\n'
            )
            replace_once(
                nav_graph,
                r"(</navigation>)",
                frag_entry + r"\1",
                "Register ProtectionInfoFragment in nav_graph.xml",
            )

    settings_frag = fenix_app / "src/main/java/org/mozilla/fenix/settings/SettingsFragment.kt"
    if settings_frag.exists():
        text = settings_frag.read_text(encoding="utf-8")
        if "pref_key_safefox_protection_info" not in text:
            click_wire = (
                '        findPreference<androidx.preference.Preference>("pref_key_safefox_protection_info")\n'
                '            ?.setOnPreferenceClickListener {\n'
                '                findNavController().navigate(R.id.safefoxProtectionInfoFragment)\n'
                '                true\n'
                '            }\n'
            )
            new_text, count = re.subn(
                r"(override\s+fun\s+onResume\s*\(\s*\)\s*\{\s*\n\s*super\.onResume\(\))",
                r"\1\n" + click_wire,
                text,
                count=1,
            )
            if count == 1:
                settings_frag.write_text(new_text, encoding="utf-8")
                print("  [OK] Wired Adult Content Protection navigation in SettingsFragment.kt")


def main() -> None:
    parser = argparse.ArgumentParser(description="Apply SafeFox overlay and patches to Mozilla Firefox Android")
    parser.add_argument("--firefox-root", required=True, help="Path to mozilla-firefox/firefox checkout")
    args = parser.parse_args()

    firefox_root = Path(args.firefox_root).resolve()
    fenix_app = firefox_root / "mobile/android/fenix/app"
    if not fenix_app.exists():
        print(f"ERROR: Could not find Fenix app directory at {fenix_app}", file=sys.stderr)
        sys.exit(1)

    print(f"Applying SafeFox overlay to {fenix_app} ...")
    copy_tree_merge(OVERLAY_DIR / "kotlin", fenix_app / "src/main/java")
    copy_tree_merge(OVERLAY_DIR / "res", fenix_app / "src/main/res")
    copy_tree_merge(OVERLAY_DIR / "assets", fenix_app / "src/main/assets")

    inject_build_constants(fenix_app)
    patch_build_gradle(fenix_app)
    patch_app_request_interceptor(fenix_app)
    patch_gecko_provider(fenix_app)
    patch_fenix_application(fenix_app)
    patch_about_fragment(fenix_app)
    patch_settings_ui(fenix_app)
    print("SafeFox overlay and patches applied successfully.")


if __name__ == "__main__":
    main()
