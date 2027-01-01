# Eta

[简体中文](README.md) | **English**

[![GitHub Stars](https://img.shields.io/github/stars/Mangi-11/Eta?logo=github&label=Stars&color=1677FF)](https://github.com/Mangi-11/Eta/stargazers)
[![Total GitHub Releases downloads](https://img.shields.io/github/downloads/Mangi-11/Eta/total?logo=github&label=Downloads&color=1677FF)](https://github.com/Mangi-11/Eta/releases)
![minSdk 34](https://img.shields.io/badge/minSdk-34-3DDC84?logo=android&logoColor=white)
![ColorOS & HyperOS](https://img.shields.io/badge/ROM%20Integrations-ColorOS%20%26%20HyperOS-1677FF)
![Flyme 10.5](https://img.shields.io/badge/ROM%20Integration-Flyme%2010.5-1A73E8)
[![GPL-3.0 License](https://img.shields.io/github/license/Mangi-11/Eta?color=1677FF)](LICENSE)

<a href="https://trendshift.io/repositories/116433"><img src="https://trendshift.io/api/badge/trendshift/repositories/116433/daily?language=Kotlin" alt="Eta · Trendshift Kotlin Daily" width="250" height="55"></a>

**An AI assistant for the LLM era, and an Android-native harness.**

Built-in OEM assistants hold system entry points and on-device memory stores, but tie you to vendor models that lag behind frontier releases and hit commercial and app-ecosystem walls at every turn; third-party mobile agents and containerized desktop agents can access standard permissions like calendars, yet stay confined to an app sandbox cut off from Android internals. Written in Kotlin as an **Android-native harness** with its own `Agent Runtime` and `Agent Loop`, **Eta** calls Android system services, `AppFunctions`, and built-in app interfaces (alarms, notes, calendar) directly, wakes from the power button over any screen for Q&A or task execution, and drives cross-app workflows through its **GUI Agent** on the main screen or silently on a **background virtual display**.

Beyond task execution, a phone is naturally an **always-with-you Personal Agent**. Notifications, texts, photos, and schedules already live on your device, and Eta opens this personal context alongside local long-term memory to the model you choose. On **ColorOS and HyperOS**, dedicated system-level integrations can remap the power button to Eta or Gemini, unlock Google Circle to Search, and access ColorOS **Xiaobu Memory** and **DMP** (the system data service that aggregates cross-app bills, flight and train itineraries, and parcel or food deliveries) alongside your flash-saved notes.

Bring your own API key (**BYOK**). Runs on **Android 14+** devices across phone brands without root; Root and LSPosed unlock deeper personal context and system-level enhancements on demand.

[Download APK](https://github.com/Mangi-11/Eta/releases) · [Screenshots](#screenshots) · [Features](#features) · [Permissions](#permissions--device-support) · [Getting Started](#getting-started) · [Flyme Integration](#flyme-integration-this-fork) · [Why I Built Eta](docs/WHY_ETA_EN.md)

## Screenshots

<table>
  <tr>
    <th width="33%"><sub>Power-Button Assistant</sub></th>
    <th width="33%"><sub>Back&#8203;ground Virtual Display</sub></th>
    <th width="33%"><sub>Virtual Display Preview &amp; Handoff</sub></th>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="docs/Screenshots/assistant_wake.jpg" alt="Power-Button Assistant"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/virtual_display_capsule.jpg" alt="Background Virtual Display"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/virtual_display_preview.jpg" alt="Virtual Display Preview &amp; Handoff"></td>
  </tr>
  <tr>
    <th width="33%"><sub>On-Device Data &amp; Xiaobu Memory</sub></th>
    <th width="33%"><sub>App&#8203;Functions (3rd-Party APIs)</sub></th>
    <th width="33%"><sub>On-Device Vibe Coding</sub></th>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="docs/Screenshots/personal_context.jpg" alt="On-Device Data &amp; Xiaobu Memory"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/appfunctions.jpg" alt="AppFunctions (3rd-Party APIs)"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/vibe_coding.jpg" alt="On-Device Vibe Coding"></td>
  </tr>
  <tr>
    <th width="33%"><sub>Touch PTY Terminal</sub></th>
    <th width="33%"><sub>Roleplay &amp; Character Cards</sub></th>
    <th width="33%"><sub>Breeno Takeover (Legacy)</sub></th>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="docs/Screenshots/terminal_tui.jpg" alt="Touch PTY Terminal"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/characters.jpg" alt="Roleplay &amp; Character Cards"></td>
    <td width="33%" align="center"><img src="docs/Screenshots/chat_breeno_analysis.jpg" alt="Breeno Takeover (Legacy)"></td>
  </tr>
</table>

## Features

### Personal Context & Proactive Memory

- Reads notifications, calendar events, live location, SMS verification codes, calls, clipboard, audio recordings, and health data on demand, with OCR and visual search across local photos and chat images.
- Queries **Xiaobu Memory** and **ColorOS DMP** on ColorOS, exposing flash-saved Xiaohongshu, Douyin, and Bilibili post or video summaries alongside bills, flight and train itineraries, deliveries, notes, and saved places.
- Maintains three transparent, editable local Markdown files (`FOCUS.md`, `MEMORY.md`, and `RAPPORT.md`), automatically reviewing recent notifications, schedule changes, and device memory in the background to surface timely reminders.

### System Entry, Native APIs & GUI Agent

- Wakes over any app from the power button as Android's default digital assistant to answer questions about the screen or kick off on-device and cross-app tasks (evolved from an early Xposed takeover of Breeno and Super XiaoAI), with Android 16+ `Live Updates` (Fluid Cloud / Super Island) and multi-engine ASR / TTS.
- Calls Android APIs and built-in app interfaces first for calendars, alarms, system notes, device toggles, and app freezing, and discovers or invokes third-party app APIs through Android 16+ `AppFunctions`.
- Pairs accessibility trees with lossless screenshots in a **GUI Agent** that automates cross-app workflows on the main screen, or runs silently by default on a **trusted background virtual display** under Root or LSPosed with an edge-docked live preview and one-tap handoff for checkout or confirmation.
- Optional LSPosed hooks on ColorOS and HyperOS remap long-pressing the power button to Eta or Gemini (preventing the ROM from resetting your default assistant), add accessibility keep-alive protection, and unlock Google Circle to Search.

### Agent Runtime & Mobile Terminal

- Queues messages mid-run, accepts live `Steer` intervention, and branches conversations from any turn, with `/` slash commands and `@` context autocomplete (project files, past chats, MCP tools, and memory docs) in the composer.
- Spawns isolated concurrent `Subagent`s (read-only sandboxing and `Prompt Cache`-preserving `fork`) and runs one-time, recurring, or Cron scheduled tasks.
- Ships an Alpine / Debian Linux environment (rootless `PRoot` or root `su -mm` `chroot` with workspace directory tracking and one-tap `uv`, Node.js, OpenSSH, and APK analysis toolchains).
- Includes a native touch **PTY terminal** powered by **libghostty-vt** to run modern TUI agents such as Claude Code, Codex, and OpenCode on the phone, or pair with root shell for `logcat` debugging and building Magisk modules.

### Models, Bidirectional MCP & Extensions

- Speaks OpenAI (`Responses` and `Chat Completions`), Anthropic, and Gemini (including Vertex AI) protocols across 15 built-in providers, with `models.dev` import, a local Magpie gateway, and Codex / Grok subscription sign-in.
- Installs `Skills` from GitHub or ZIP; connects to remote `Streamable HTTP` MCP servers (with OAuth 2.1) and hosts a local or LAN **`HTTP MCP Server`** (token auth and on-phone approval) so desktop Claude Code or Codex can access your phone's personal context and tools.
- Provides a takeover-ready built-in browser and 6-backend image generation and editing; imports SillyTavern PNG / JSON character cards and worldbooks with full access to personal context and phone tools.
- Built with Miuix, featuring native LaTeX math rendering and English, Simplified Chinese, and Traditional Chinese UI.

## Permissions & Device Support

Each tier builds on the one above it:

| Tier | Requirements | Capabilities / Unlocked Features |
| :--- | :--- | :--- |
| **Standard Devices (No Root)** | Android 14+ (ARM64), any brand, standard OS permissions | Chat & all model providers, Proactive AI & Memory, Skills, bidirectional MCP, Subagents, scheduled tasks, browser, image generation, SillyTavern character cards, terminal & PRoot Linux, calendar / notifications / location / app usage, main-screen GUI Agent, and native digital assistant wake. |
| **Rooted Devices** | Root access granted (Magisk / KernelSU) | Trusted background virtual display, root shell & `su -mm` Linux chroot, system toggles & app freezing, built-in app actions (alarms, system notes, and `AppFunctions` root fallback), deeper on-device data (SMS & OTPs, call logs, photo OCR & visual search, health, and chat images), ColorOS DMP aggregated search, and unencrypted Xiaobu Memory snapshots. |
| **LSPosed + Compatible ROMs** | LSPosed module enabled with target scopes on ColorOS / HyperOS (Flyme supported by [this fork](#flyme-integration-this-fork)) | Background virtual display enhancement, accessibility keep-alive protection, ColorOS / HyperOS power-button remapping to Eta or Gemini (with default-assistant lock; Flyme power-button and navigation-bar integration in this fork), Google Circle to Search (gesture bar long press or two-finger press, not on Flyme), and in-process access to encrypted Xiaobu Memory databases. |

## Getting Started

1. Download and install the APK from [Releases](https://github.com/Mangi-11/Eta/releases), then open **Model providers** to configure and add a model.
2. Grant the permissions you need in **Permissions** or system settings, and enable autostart and lock Eta in Recents.
3. *(Optional)* Open **Linux tool environment** to install Alpine or Debian and optional toolchains.
4. *(Optional, for Root / LSPosed devices)* Grant Root access to Eta, activate the Eta module in LSPosed Manager, select the required scopes, and reboot your phone.

> **Privacy note**: Task context, images, and tool outputs are sent to the model provider you configure. Conversations, memory volumes, and tool logs stay in private local app storage on your device, with Markdown export and full database backup and restore.

## Flyme Integration (This Fork)

> **Fork-only adaptation**: This Flyme adaptation is maintained in a fork (`danwangshi/Eta/Eta`, forked from upstream [`Mangi-11/Eta`](https://github.com/Mangi-11/Eta)). The Flyme-enabled APK must be downloaded from this fork's **`flyme-latest` Release**, **not** from the upstream official Releases (upstream builds do not include these Flyme-specific hooks and fixes).

- **Tested environment**: Meizu 20, Flyme 10.5.5 (Android 14 / SDK 34), KernelSU / Magisk Root + LSPosed (libxposed API 102).
- **Download & updates**:
  - Direct APK link (fixed URL, always points to the latest build): <https://github.com/danwangshi/Eta/releases/download/flyme-latest/Eta-flyme-latest.apk>
  - Release page: <https://github.com/danwangshi/Eta/releases/tag/flyme-latest>
  - The signing key is fixed, so future versions can be installed directly over the existing app. **Do not uninstall and reinstall**, as that wipes the Android Keystore keys and floating-window permission.
- **LSPosed scopes**: Enable the Eta module for `system` (`system_server`), `com.android.systemui`, and `com.meizu.voiceassistant` (Aicy), then reboot the phone.
- **Official two-stage power-button interaction (no Aicy power-button wake required)**:
  - Press and hold for ~0.5s to wake the selected assistant (default Eta, switchable in settings among Eta / Gemini / system default); releasing does not turn off the screen.
  - Keep holding continuously for ~2.8s without lifting your finger to automatically dismiss the assistant overlay and bring up the native power-off menu.
  - Implementation: hooks `PhoneWindowManager.powerLongPress` and `interceptPowerKeyUp` without relying on Aicy's `power_long_press_voice` switch. An "auto-set default assistant" option prevents Flyme from overwriting the assistant binding.
- **Navigation-bar pill / mBack long-press screen Q&A**: In Flyme Settings, the "一圈即搜" toggle is labeled "长按导航栏识屏问答" on this ROM. It intercepts SystemUI's `com.flyme.systemui.navigationbar.actions.NavBarActionsConfig.helpStartAI(Context, String)` to replace long-pressing the gesture pill / Home / mBack Aicy screen recognition with waking the currently selected assistant for on-screen Q&A (first set the power-button assistant target above to Eta or Gemini). Turning this toggle off, or setting the target to "system default", keeps the original Aicy screen recognition. Note that Google's original Circle to Search is unavailable on Flyme: Flyme's `services.jar` removes `ContextualSearchManagerService`, and this integration does not require GSA on the device.
- **Aicy brain takeover (Aicy shell + Eta execution)**: Enable "Take over Aicy brain" in Settings (Flyme only, off by default). Aicy keeps its native ASR, bubbles and TTS, while the brain and execution engine become Eta Agent:
  - Local whitelist skills (system toggles, alarms, timers, phone/SMS, app launch, quick actions) still run natively on Aicy in milliseconds.
  - All other questions, web searches and cross-app tasks are routed to Eta Agent Runtime (background virtual display), streamed into Aicy's native bubble and read aloud by Aicy's TTS — never falling back to Aicy's web search.
  - Skips Meizu account OAuth / LLM eligibility dialogs; Aicy's stop button cancels the running Eta task.
  - Aicy-initiated runs are archived into Eta's conversation history with `aicy_bridge` source, including full thinking and tool traces.
- **Accessibility keep-alive & background virtual display**: The generic `SystemServer` / `DisplayManagerService` hooks have been verified to work on Flyme.
- **Local Magpie self-signed HTTPS voice fix (bundled in this fork)**: When a local Magpie gateway (Alpine environment) enables HTTPS at `https://127.0.0.1:3425/v1`, its CA certificate carries a NameConstraints extension type rejected by Android BoringSSL (`unsupported name constraint type`), causing voice requests to falsely report a network connection failure. This fork fixes it in `SpeechHttp` / `MagpieLocalTrust`: only for loopback addresses (`127.0.0.1` / `localhost` / `::1`), if system CA validation fails, it explicitly verifies the Magpie local CA's certificate signature, validity period, and SAN hostname (public addresses still strictly follow system CA and standard HTTPS validation). Set the voice endpoint to `https://127.0.0.1:3425/v1` with a model such as `workbuddy/workbuddy-transcribe`.

## Documentation

*(Documents below are in Chinese unless noted otherwise.)*

- [Flyme Integration & Auto-Sync](docs/FLYME_USER_GUIDE.md): Detailed user guide for the Flyme adaptation and automatic release sync
- [Why I Built Eta](docs/WHY_ETA_EN.md): Project motivation, mobile AI ecosystem boundaries, and the Agentic OS vision *(English)*
- [Native Terminal Components](docs/TERMINAL_NATIVE.md): Building bundled libghostty-vt, PTY, and PRoot native binaries
- [Third-Party Notices](docs/THIRD_PARTY_NOTICES.md): Third-party libraries, fonts, icons, and open-source licenses

## Sponsor

Ongoing development and maintenance carry high token costs. If you find Eta useful, feel free to leave a tip.

<img src="docs/Screenshots/donate_wechat.png" alt="WeChat Reward QR Code" width="240">

## Star History

<p align="center">
  <a href="https://www.star-history.com/#Mangi-11/Eta&amp;Date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=Mangi-11/Eta&amp;type=Date&amp;theme=dark">
      <img src="https://api.star-history.com/svg?repos=Mangi-11/Eta&amp;type=Date" alt="Eta Star History" width="800">
    </picture>
  </a>
</p>

## Credits & Acknowledgements

- [Pi Coding Agent](https://github.com/earendil-works/pi): primary reference for Eta's Agent Runtime, including the agent loop, tool calling, steering, and transcript state management.
- [OmniBot](https://github.com/omnimind-ai/OmniBot): early reference for the GUI Agent.
- [Ghostty (libghostty-vt)](https://github.com/ghostty-org/ghostty): native VT parsing and terminal emulation engine powering the built-in terminal.
- [libxposed API](https://github.com/libxposed/api): modern Xposed hooking API.
- [Miuix](https://github.com/compose-miuix-ui/miuix): Compose UI component library.

## License

Copyright © 2026 [蛮吉 (Mangi-11)](https://github.com/Mangi-11)

This project is open source under the GPL-3.0 license. See [LICENSE](LICENSE) for details.

<sub>Community: <a href="https://linux.do">LINUX DO</a></sub>
