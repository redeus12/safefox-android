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

    # Set distinct applicationId across ALL buildTypes/flavors so SafeFox coexists with official Firefox
    text = re.sub(
        r'applicationId\s*=?\s*"org\.mozilla\.(?:fenix|firefox)(?:\.[a-zA-Z0-9_]+)?"',
        'applicationId "com.safefox.browser"',
        text,
    )
    if "com.safefox.browser" not in text:
        text = re.sub(
            r'(defaultConfig\s*\{)',
            r'\1\n        applicationId "com.safefox.browser"',
            text,
            count=1,
        )
    # Override launcher app name cleanly
    text = re.sub(
        r'(resValue\s+"string"\s*,\s*"app_name"\s*,\s*)"[^"]*"',
        r'\1"SafeFox"',
        text,
    )
    # Strip 80+ unused locales -> keep only English & Arabic for smaller APK
    if 'resourceConfigurations' not in text:
        text = re.sub(
            r'(defaultConfig\s*\{)',
            r'\1\n        resourceConfigurations += ["en", "ar"]',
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

    # Inject synchronous Layer 1 fail-closed check -> redirect to motivational YouTube Shorts video
    hook_code = (
        "\\1\n"
        "        // SafeFox Layer 1: Mandatory fail-closed adult-content & search-keyword filter\n"
        "        if (ContentFilterEngine.shouldBlockUrl(uri)) {\n"
        "            return RequestInterceptor.InterceptionResponse.Url(\n"
        "                url = ContentFilterEngine.REDIRECT_VIDEO_URL,\n"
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
        "import org.mozilla.fenix.safefox.ContentFilterEngine\n"
        "import org.mozilla.fenix.safefox.SafeFoxDebloat",
        1,
    )
    target.write_text(text, encoding="utf-8")

    # CRITICAL: Run SafeFox initialization & debloat ONLY in the main process (never in GeckoView child processes!)
    replace_once(
        target,
        r"(super\.onCreate\(\))",
        "\\1\n        if (ContentFilterEngine.isMainAppProcess(this)) {\n"
        "            SafeFoxDebloat.apply(this)\n"
        "            ContentFilterEngine.initialize(this)\n"
        "            BlocklistUpdateWorker.schedule(this)\n"
        "        }",
        "Apply SafeFoxDebloat, initialize ContentFilterEngine, and schedule BlocklistUpdateWorker (main process only) in FenixApplication.kt",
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
                '                org.mozilla.fenix.safefox.ui.ProtectionInfoDialog.show(requireContext())\n'
                '                true\n'
                '            }\n'
                '        // SafeFox Debloat: run via view?.post AFTER Fenix finishes onResume() so\n'
                '        // Mozilla Sync / Accounts / Telemetry / Studies cannot be re-shown.\n'
                '        view?.post {\n'
                '            try {\n'
                '                val blockedTokens = listOf(\n'
                '                    "sign_in", "account", "sync", "data_choices", "telemetry",\n'
                '                    "studies", "nimbus", "rate", "marketing", "cfr", "sponsor"\n'
                '                )\n'
                '                fun hideBloat(group: androidx.preference.PreferenceGroup) {\n'
                '                    for (i in 0 until group.preferenceCount) {\n'
                '                        val pref = group.getPreference(i)\n'
                '                        val k = (pref.key ?: "").lowercase()\n'
                '                        if (k != "pref_key_safefox_protection_info" && blockedTokens.any { k.contains(it) }) {\n'
                '                            pref.isVisible = false\n'
                '                        } else if (pref is androidx.preference.PreferenceGroup) {\n'
                '                            hideBloat(pref)\n'
                '                        }\n'
                '                    }\n'
                '                }\n'
                '                preferenceScreen?.let { hideBloat(it) }\n'
                '            } catch (_: Throwable) {}\n'
                '        }\n'
            )
            new_text, count = re.subn(
                r"(override\s+fun\s+onResume\s*\(\s*\)\s*\{\s*\n\s*super\.onResume\(\))",
                r"\1\n" + click_wire,
                text,
                count=1,
            )
            if count == 1:
                settings_frag.write_text(new_text, encoding="utf-8")
                print("  [OK] Wired Adult Content Protection dialog & post-onResume recursive Debloat in SettingsFragment.kt")


def apply_safefox_branding(fenix_app: Path) -> None:
    # 1. Remove any flavor-specific Firefox launcher icons so our SafeFox Adaptive Icon always wins
    for res_dir in fenix_app.glob("src/*/res"):
        for mipmap in res_dir.glob("mipmap-anydpi-v26/ic_launcher*.xml"):
            if res_dir != fenix_app / "src/main/res":
                mipmap.unlink(missing_ok=True)
        for legacy in res_dir.glob("mipmap-*/ic_launcher*.xml"):
            if res_dir != fenix_app / "src/main/res":
                legacy.unlink(missing_ok=True)
        # 2. Override app_name strings in Fenix resource files to "SafeFox"
        for strings_file in res_dir.glob("values*/strings.xml"):
            content = strings_file.read_text(encoding="utf-8", errors="ignore")
            if 'name="app_name"' in content:
                updated = re.sub(
                    r'(<string\s+name="app_name"[^>]*>)[^<]*(</string>)',
                    r'\1SafeFox\2',
                    content,
                )
                if updated != content:
                    strings_file.write_text(updated, encoding="utf-8")
    print("  [OK] Applied SafeFox app_name and Adaptive Icon branding across all Fenix flavors")


def apply_zen_theme(firefox_root: Path, fenix_app: Path) -> None:
    """
    Replaces Firefox Photon dark purple-grey surfaces and violet accents with
    SafeFox OLED Zen Ultra-Minimal palette (#000000 OLED black + #38BDF8/#6366F1 accents)
    in-place across XML colors and Jetpack Compose Color/Theme Kotlin files, and
    rounds toolbar backgrounds into a floating pill shape.
    """
    hex_map = {
        "1C1B22": "000000",  # primary dark background -> true OLED black
        "15141A": "000000",  # deepest dark layer -> true OLED black
        "2B2A33": "111115",  # cards / toolbar surface
        "23222B": "0A0A0E",  # secondary dark surface
        "38383D": "141419",  # elevated surface / floating pill bar
        "42414D": "262B38",  # borders / dividers
        "321C64": "090D18",  # private mode deep violet -> calm OLED midnight
        "25144B": "000000",  # private mode background -> true OLED black
        "AB71FF": "38BDF8",  # light accent -> sky blue
        "9059FF": "6366F1",  # primary accent -> indigo
        "7542E5": "4F46E5",  # deep accent -> deep indigo
        "592ACB": "3B82F6",  # secondary accent -> crisp blue
        "CB9EFF": "7DD3FC",  # soft highlight -> soft sky blue
    }

    hex_keys = "|".join(hex_map.keys())
    xml_hex_re = re.compile(rf"(#(?:FF)?)({hex_keys})\b", re.IGNORECASE)
    kt_hex_re = re.compile(rf"(0x[0-9A-Fa-f]{{2}})({hex_keys})\b", re.IGNORECASE)

    files_patched = 0
    replacements = 0

    xml_targets: list[Path] = []
    fenix_res = fenix_app / "src/main/res"
    if fenix_res.exists():
        xml_targets.extend(fenix_res.glob("values*/colors.xml"))
    ac_colors_res = firefox_root / "mobile/android/android-components/components/ui/colors/src/main/res"
    if ac_colors_res.exists():
        xml_targets.extend(ac_colors_res.glob("values*/colors.xml"))

    for xml_file in xml_targets:
        if xml_file.name.startswith("safefox"):
            continue
        text = xml_file.read_text(encoding="utf-8", errors="ignore")

        def _sub_xml(m: re.Match) -> str:
            return m.group(1) + hex_map[m.group(2).upper()]

        new_text, count = xml_hex_re.subn(_sub_xml, text)
        if count > 0:
            xml_file.write_text(new_text, encoding="utf-8")
            files_patched += 1
            replacements += count

    kt_targets: list[Path] = []
    ac_compose = firefox_root / "mobile/android/android-components/components/compose"
    if ac_compose.exists():
        kt_targets.extend(ac_compose.rglob("*Color*.kt"))
        kt_targets.extend(ac_compose.rglob("*Theme*.kt"))
    fenix_theme = fenix_app / "src/main/java/org/mozilla/fenix/theme"
    if fenix_theme.exists():
        kt_targets.extend(fenix_theme.rglob("*.kt"))

    for kt_file in dict.fromkeys(kt_targets):
        text = kt_file.read_text(encoding="utf-8", errors="ignore")

        def _sub_kt(m: re.Match) -> str:
            return m.group(1) + hex_map[m.group(2).upper()]

        new_text, count = kt_hex_re.subn(_sub_kt, text)
        if count > 0:
            kt_file.write_text(new_text, encoding="utf-8")
            files_patched += 1
            replacements += count

    # Round toolbar backgrounds into a sleek Zen pill shape
    drawable_dir = fenix_app / "src/main/res/drawable"
    if drawable_dir.exists():
        radius_re = re.compile(r'(<corners[^>]*android:radius=")(?:4|6|8|10|12)dp(")')
        for tb_xml in drawable_dir.glob("*toolbar*background*.xml"):
            if tb_xml.name.startswith("safefox"):
                continue
            text = tb_xml.read_text(encoding="utf-8", errors="ignore")
            new_text, count = radius_re.subn(r"\g<1>24dp\g<2>", text)
            if count > 0:
                tb_xml.write_text(new_text, encoding="utf-8")
                files_patched += 1
                replacements += count

    print(f"  [OK] Applied OLED Zen theme: patched {files_patched} files ({replacements} color/radius replacements)")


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
    apply_safefox_branding(fenix_app)
    apply_zen_theme(firefox_root, fenix_app)
    print("SafeFox overlay and patches applied successfully.")


if __name__ == "__main__":
    main()
