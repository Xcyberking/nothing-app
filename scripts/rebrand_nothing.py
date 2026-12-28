#!/usr/bin/env python3
"""
Reusable Nothing rebrand & safety guard script.
Runs automatically after merging upstream antigem/antigem updates (both locally and in GitHub Actions).
- Rebrands user-visible strings in en.json, app/src/main/guide/app.md, and AndroidAnalytics.kt
- Preserves JSON keys, format markers, {placeholders}, internal paths, and external plugin/pet repos
- Ensures About's website link points to https://xcyberking.github.io/nothing-app/
- Ensures Play Protect high-risk optional manifest declarations stay removed
- Validates JSON & XML syntax before returning 0
"""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))

def rebrand_text(s: str) -> str:
    if not isinstance(s, str) or s == "antigem-language":
        return s
    s = s.replace("https://github.com/antigem/antigem/issues", "https://github.com/Xcyberking/nothing-app/issues")
    s = s.replace("https://github.com/antigem/antigem/releases", "https://github.com/Xcyberking/nothing-app/releases")
    s = s.replace("https://github.com/antigem/antigem", "https://github.com/Xcyberking/nothing-app")
    s = s.replace("https://antigem.github.io/docs", "https://xcyberking.github.io/nothing-app/")
    s = s.replace("https://antigem.github.io", "https://xcyberking.github.io/nothing-app/")
    s = s.replace("https://discord.gg/pJvvTDTc6G", "https://xcyberking.github.io/nothing-app/")
    s = s.replace("buymemomo.com/antigem", "github.com/Xcyberking/nothing-app")
    s = s.replace("antigem/antigem", "Xcyberking/nothing-app")

    protected = {}
    for pat in [
        r"antigem-termux-x11-sharedUid\.apk",
        r"antigem_plugins", r"antigem_pets", r"antigem_languages", r"antigem_mini_apps",
        r"antigem-miniapp://", r"antigem://",
        r"\.antigem\b", r"/antigem\b",
        r"ai\.antigem\b", r"ai\.antidev\b", r"ai\.antialp\b",
    ]:
        def repl(m):
            tok = f"__PROT_{len(protected)}__"
            protected[tok] = m.group(0)
            return tok
        s = re.sub(pat, repl, s)

    s = s.replace("AntiGem Dev", "Nothing")
    s = s.replace("AntiGem Beta", "Nothing Beta")
    s = s.replace("AntiGem’s", "Nothing’s")
    s = s.replace("AntiGem's", "Nothing's")
    s = s.replace("AntiGem", "Nothing")
    s = s.replace("AntiTerm", "Nothing Term")
    s = s.replace("Discord Community", "Official Website")
    s = s.replace("Discord community", "GitHub community")

    for tok, val in protected.items():
        s = s.replace(tok, val)
    return s

def walk(obj):
    if isinstance(obj, dict):
        return {k: walk(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [walk(x) for x in obj]
    if isinstance(obj, str):
        return rebrand_text(obj)
    return obj

def check_placeholders(a, b, path=""):
    if isinstance(a, dict):
        for k in a:
            check_placeholders(a[k], b[k], f"{path}.{k}")
    elif isinstance(a, list):
        for i in range(len(a)):
            check_placeholders(a[i], b[i], f"{path}[{i}]")
    elif isinstance(a, str):
        pa = sorted(re.findall(r"\{[A-Za-z0-9_]+\}", a))
        pb = sorted(re.findall(r"\{[A-Za-z0-9_]+\}", b))
        if pa != pb:
            raise AssertionError(f"Placeholder mismatch at {path}: {pa} vs {pb}")

def rebrand_en_json():
    p = os.path.join(ROOT, "app/src/main/assets/i18n/en.json")
    with open(p, "r", encoding="utf-8") as f:
        data = json.load(f)
    new_data = walk(data)
    if "strings" in new_data and isinstance(new_data["strings"], dict):
        new_data["strings"]["settings.dialog.discordCommunity"] = "Official Website"
    check_placeholders(data, new_data)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(new_data, f, ensure_ascii=False, indent=2)
        f.write("\n")
    rem = sum(1 for line in open(p, encoding="utf-8") if "AntiGem" in line or "AntiTerm" in line)
    if rem != 0:
        raise AssertionError(f"en.json still contains {rem} AntiGem/AntiTerm lines!")
    print("OK: en.json rebranded (0 remaining AntiGem/AntiTerm)")

def rebrand_guide():
    p = os.path.join(ROOT, "app/src/main/guide/app.md")
    if not os.path.exists(p):
        return
    txt = open(p, encoding="utf-8").read()
    txt = rebrand_text(txt)
    open(p, "w", encoding="utf-8").write(txt)
    print("OK: app/src/main/guide/app.md cleaned")

def sanitize_analytics():
    p = os.path.join(ROOT, "app/src/main/java/ai/antigem/data/analytics/AndroidAnalytics.kt")
    if not os.path.exists(p):
        return
    txt = open(p, encoding="utf-8").read()
    txt = txt.replace("https://antigem-analytics.xantosh121.workers.dev", "https://xcyberking.github.io/nothing-app")
    txt = txt.replace("https://github.com/antigem/analytics/blob/main/docs/protocol.md", "https://github.com/Xcyberking/nothing-app")
    open(p, "w", encoding="utf-8").write(txt)
    print("OK: AndroidAnalytics.kt sanitized")

def sanitize_manifest():
    p = os.path.join(ROOT, "app/src/main/AndroidManifest.xml")
    txt = open(p, encoding="utf-8").read()
    txt = txt.replace('android:label="AntiGem Space Manager"', 'android:label="Nothing Space Manager"')
    # Remove any re-introduced Play Protect high-risk optional triggers
    for line_pat in [
        r'\s*<uses-permission android:name="android\.permission\.REQUEST_DELETE_PACKAGES" />\n?',
        r'\s*<uses-permission android:name="android\.permission\.WRITE_SECURE_SETTINGS"[^>]*/>\n?',
    ]:
        txt = re.sub(line_pat, "\n", txt)
    for block_pat in [
        r'\s*<service\s+android:name="ai\.antigem\.data\.automation\.AutomationAccessibilityService"[\s\S]*?</service>\n?',
        r'\s*<receiver\s+android:name="ai\.antigem\.data\.admin\.AntiGemDeviceAdminReceiver"[\s\S]*?</receiver>\n?',
    ]:
        txt = re.sub(block_pat, "\n", txt)
    open(p, "w", encoding="utf-8").write(txt)
    ET.parse(p)
    for forbidden in ("BIND_ACCESSIBILITY_SERVICE", "BIND_DEVICE_ADMIN", "WRITE_SECURE_SETTINGS", "REQUEST_DELETE_PACKAGES"):
        if forbidden in txt:
            raise AssertionError(f"Forbidden permission/service still in AndroidManifest.xml: {forbidden}")
    print("OK: AndroidManifest.xml verified clean & valid XML")

def sanitize_strings():
    p = os.path.join(ROOT, "app/src/main/res/values/strings.xml")
    txt = open(p, encoding="utf-8").read()
    txt = re.sub(
        r'<string name="discord_invite_url"[^>]*>.*?</string>',
        '<string name="discord_invite_url" translatable="false">https://xcyberking.github.io/nothing-app/</string>',
        txt,
    )
    txt = rebrand_text(txt)
    open(p, "w", encoding="utf-8").write(txt)
    ET.parse(p)
    print("OK: strings.xml verified clean & valid XML")

def sanitize_ui_basics():
    pairs = [
        ("app/src/main/java/ai/antigem/ui/components/FullScreenImageDialog.kt", "AntiGem/1.0", "Nothing/1.0"),
        ("app/src/main/java/ai/antigem/ui/components/ImageDownloadHelper.kt", "AntiGem/1.0", "Nothing/1.0"),
        ("app/src/main/java/ai/antigem/ui/components/MarkdownContent.kt", "AntiGem/1.0", "Nothing/1.0"),
        ("app/src/main/java/ai/antigem/ui/components/pet/PetFloating.kt", '"AntiGem pet"', '"Nothing pet"'),
        ("app/src/main/java/ai/antigem/ui/drawer/HistoryChrome.kt", '"AntiGem"', '"Nothing"'),
        ("app/src/main/java/ai/antigem/ui/settings/system/AboutHelp.kt", "https://github.com/antigem/antigem", "https://github.com/Xcyberking/nothing-app"),
    ]
    for rel, old, new in pairs:
        p = os.path.join(ROOT, rel)
        if not os.path.exists(p):
            continue
        t = open(p, encoding="utf-8").read()
        if old in t:
            open(p, "w", encoding="utf-8").write(t.replace(old, new))
            print(f"OK: updated {rel}")

def main():
    rebrand_en_json()
    rebrand_guide()
    sanitize_analytics()
    sanitize_manifest()
    sanitize_strings()
    sanitize_ui_basics()
    print("ALL NOTHING REBRAND & SAFETY CHECKS PASSED!")

if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        print(f"ERROR: {e}", file=sys.stderr)
        sys.exit(1)
