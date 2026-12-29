<div align="center">

<img src="docs/readme/nothing-icon.svg" alt="Nothing app icon" width="112">

# Nothing

*A complete AI coding workspace in your pocket.*

**Run Antigravity, Claude Code, OpenCode, Codex and DeepSeek Harness, a real Linux terminal, a code editor, Git and an agent-controlled browser — all inside one Android app.**

[![Android](https://img.shields.io/badge/Android-9%20to%2016-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/Xcyberking/nothing-app/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Bridge](https://img.shields.io/badge/Bridge-Go-00ADD8?style=flat-square&logo=go&logoColor=white)](https://go.dev)
[![Signed](https://img.shields.io/badge/APK-RSA--4096%20Signed-FF2E2E?style=flat-square)](https://github.com/Xcyberking/nothing-app/releases/latest)
[![License](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)

[Official Website](https://xcyberking.github.io/nothing-app/) · [Download Latest APK](https://github.com/Xcyberking/nothing-app/releases/latest) · [GitHub Actions Builds](https://github.com/Xcyberking/nothing-app/actions) · [Report Issue](https://github.com/Xcyberking/nothing-app/issues)

<br>

<img src="docs/readme/nothing-hero.jpg" alt="Nothing on Android: code editor, live browser preview, AI coding agent chat, Linux terminal and model picker" width="100%">

</div>

---

## Download & Compatibility

- **Supported Android versions:** Android 9 (API 28) through Android 16 (API 36)
- **Architecture:** `arm64-v8a` (includes `armeabi-v7a` compatibility)
- **Package ID:** `io.nothing` *(installs cleanly alongside other terminal/IDE apps)*
- **Signing:** Signed RSA-4096 release APK (`APK Signature Scheme v3`), 16 KB page-size aligned
- **Get the APK:** Download `Nothing-v*.apk` from [Releases](https://github.com/Xcyberking/nothing-app/releases/latest)

> **Why `targetSdk = 28`?** Android 10–16 block executing Linux binaries directly from an app's home folder when `targetSdk >= 29`. Keeping `targetSdk = 28` lets the built-in Termux environment and all 5 AI CLI agents run natively at full speed on Android 9 through 16.

---

## Features

### Five Coding Agents in One Chat UI
Each agent runs its real CLI inside Nothing's built-in Linux environment, rendered as structured chat with streaming replies, tool cards, diffs, approvals and subagents:
- **Antigravity** — Google's `agy` CLI with live quota and security presets
- **Claude Code** — Anthropic's `claude` CLI, or compatible providers with your own key
- **OpenCode** — 200+ providers, local models and free models
- **Codex** — OpenAI's `codex` CLI with plan mode and `/review`
- **DeepSeek Harness** — `dsh` with built-in providers or custom OpenAI/Anthropic/Gemini endpoints

### Full Mobile Dev Environment
- **Linux terminal** — Termux packages (`pkg`, Python, Node.js, Git, Go), no root or proot needed
- **Code editor & Git** — touch-friendly editor, tabs, diffs, commit, pull, push & GitHub sign-in
- **Agent-controlled browser** — live preview plus Playwright/Puppeteer & DevTools automation
- **Android development** — build Kotlin/Compose, Flutter and React Native apps on the phone
- **Ubuntu chroot & Linux desktop** — bundled chroot Linux bridge for rooted devices, plus Termux:X11 support
- **Project checkpoints** — automatic snapshot before every message so you can undo agent changes

### Power Tools & Extensions
- **Built-in MCP servers** — browser, terminal, phone automation, notes, themes, pets and more
- **Plugins & skills** — extend agents from ZIP files or GitHub repositories
- **Mini apps** — install and run small web/native-style apps directly inside Nothing
- **Network Interceptor** — bundled `netcap` engine to inspect, edit and replay traffic
- **Jarvis voice assistant** — hands-free voice control and background task handover
- **Teams, global context & memory** — multi-agent teams with shared instructions and memory
- **Private Space** — encrypted vault for keys, passwords and 2FA codes
- **Context & Prompt cache meter** — monitor context usage, cache reads/writes, and ETA right above the message box or beside the model
- **Codex subagents in sidebar** — expand Codex chats to inspect and open subagent threads, compaction status, and inspected image previews
- **Termux package mirror picker** — benchmark mirror speeds and pick the fastest server/region in Settings → Terminal → Change package mirror
- **Built-in Termux hosting (`/host`)** — one command detects & hosts static sites, Node/Next/Vite, Python Flask/FastAPI, and bots with wake-lock, background PID/logs, LAN IP, optional public HTTPS tunnel, and browser preview
- **12 built-in animated pets** — including `Nova` (Nothing orbital orb), `Panda`, `Shiba`, `Astro` and more, plus Pet Store packs
- **Curated flagship themes** — `Nothing Obsidian`, `Nothing Pure`, `Titanium Pro`, `Cyber Neon`, `Emerald Vault`, `Crimson Carbon`, `Arctic Frost`, `Royal Amethyst`, `Matcha Studio` and more
- **Side questions (`/btw`)** — ask quick questions about the current chat in a separate panel while the agent keeps working (Antigravity hub, Claude Code, OpenCode and Codex)
- **Queue steering & bounded exports** — inspect waiting messages, send follow-ups at Antigravity's next step, and export long Markdown/HTML chats safely without partial files
- **Floating chat, widgets & cinematic splash** — animated orbital loading screen, home-screen widgets, wallpapers and custom languages

---

## Themes & Design

Switch effortlessly between matte OLED dark suites and crisp high-contrast light palettes — both inside the app and on the [Official Website](https://xcyberking.github.io/nothing-app/).

<div align="center">

<img src="docs/readme/nothing-themes.jpg" alt="Nothing built-in themes: Obsidian, Cyber Neon, Emerald Vault and Nothing Pure" width="100%">

</div>

| Theme | Style | Accent |
| :--- | :--- | :--- |
| **Nothing Obsidian** | Matte OLED dark (default) | Precision Red `#FF2E2E` |
| **Titanium Pro** | Brushed aerospace titanium | Ice Silver `#7DD3FC` |
| **Cyber Neon** | Midnight obsidian neon | Electric Cyan `#00E5FF` / Magenta `#FF2A85` |
| **Emerald Vault** | Stealth dark fintech | Emerald `#10B981` / Gold `#F59E0B` |
| **Crimson Carbon** | Carbon-fiber dark studio | Ruby `#EF4444` / Amber `#F59E0B` |
| **Royal Amethyst** | Deep velvet midnight | Amethyst `#A855F7` / Rose `#EC4899` |
| **Nothing Pure** | Crisp alabaster light | Nothing Red `#FF2E2E` |
| **Arctic Frost** | Glacial clean light | Sapphire `#0284C7` |
| **Matcha Studio** | Calm botanical cream | Forest Sage `#15803D` |

---

## Architecture

```text
┌──────────────────────────────────────────────────────────────────────────┐
│                          Nothing Android App                             │
│         Compose UI · terminal · editor · browser · MCPs · Jarvis         │
└───────────────────────┬─────────────────────────────────┬────────────────┘
                        │ HTTP / WebSocket                │ HTTP / WS
┌───────────────────────┴────────────────────────┐   ┌────┴────────────────┐
│              agy_ide_bridge (Go)               │   │   Antigravity hub   │
│      Git · files · plugins · agent relays      ├──►│      agy --hub      │
│       starts and supervises every agent        ├─┐ │  (Google's agy CLI) │
└───────┬──────────────────┬──────────────────┬──┘ │ └─────────────────────┘
        │ stream-json      │ HTTP + SSE       │    └─ JSON-RPC (stdio) ─┐
        │                  │                  │ JSON-RPC (stdio)        │
┌───────┴────────┐ ┌───────┴────────┐ ┌───────┴────────┐ ┌──────────────┴─┐
│  Claude Code   │ │    OpenCode    │ │     Codex      │ │DeepSeek Harness│
└────────────────┘ └────────────────┘ └────────────────┘ └────────────────┘
```

---

## Building from Source

Every push to `main` automatically builds, verifies (`apksigner`, `zipalign -c -P 16 4`, `aapt2`), and publishes a signed release APK via [`.github/workflows/build-nothing.yml`](.github/workflows/build-nothing.yml).

### Local Build Requirements
- JDK 21, Android SDK (API 37), Android NDK `27.1.12297006`, Go `1.26.5+`

```bash
git clone https://github.com/Xcyberking/nothing-app.git
cd nothing-app
git submodule update --init --depth 1 termux-am termux-terminal-emulator

# Debug APK
./gradlew :app:assembleDebug -Pabi=arm64 -PappId=io.nothing -PappName="Nothing"

# Signed Release APK (all features bundled)
NOTHING_KEYSTORE_PASS=<password> ./gradlew :app:assembleRelease \
  -Pabi=arm64 -Pchroot=true -Pnetcap=bundle -PappId=io.nothing -PappName="Nothing"
```

> Release signing expects `app/release.jks` (stored securely as `NOTHING_KEYSTORE_BASE64` in GitHub Secrets).

---

## Repository Structure

| Path | Description |
| :--- | :--- |
| `app/` | Nothing Android app (Kotlin, Jetpack Compose, UI, MCPs, widgets, mini apps) |
| `agy_ide_bridge/` | Local Go bridge managing Git, files, terminals and AI CLI agents |
| `netcap/` | Bundled Network Interceptor engine (Go) |
| `chat-engine/`, `chat-models/`, `i18n-core/`, `pet-engine/`, `wire-proto/` | Shared Kotlin modules |
| `.github/workflows/build-nothing.yml` | Automated signed release build & verification pipeline |

---

## License & Attribution

<div align="center">

<img src="docs/readme/nothing-about-banner.jpg" alt="Nothing Obsidian orbital aperture emblem" width="100%">

</div>

<br>

Licensed under the [GNU General Public License v3.0](LICENSE) (GPLv3).

Nothing is customized and maintained by [Xcyberking](https://github.com/Xcyberking/nothing-app), based on the open-source [AntiGem](https://github.com/antigem/antigem) project (GPLv3, Copyright © 2026 Santosh Kurmi). Third-party tool names (Antigravity, Claude Code, OpenCode, Codex, DeepSeek) are trademarks of their respective owners.
