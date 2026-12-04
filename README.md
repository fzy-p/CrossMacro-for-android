<div align="center">

# 📱 CrossMacro Android

**Native Android port prototype of the CrossMacro workflow**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)
![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Status](https://img.shields.io/badge/Status-Prototype-orange)

</div>

> This is a separate Android implementation, **not** a binary port of the desktop application.

---

## 📑 Table of Contents
- [Credits & Original Project](#-credits--original-project)
- [Stack](#-stack)
- [Current implementation](#-current-implementation)
- [Important Android limitations](#%EF%B8%8F-important-android-limitations)
- [Build](#-build)
- [First run](#-first-run)
- [Package](#-package)
- [License](#-license)
- [Compatibility note](#-compatibility-note)

---

## 🙏 Credits & Original Project
CrossMacro is created by **Alper Han ([@alper-han](https://github.com/alper-han))**.

| | |
|---|---|
| **Original repository** | https://github.com/alper-han/CrossMacro |
| **Original project** | An open-source, cross-platform mouse and keyboard macro recorder, editor, and automation tool for Linux, Windows, and macOS |

This Android prototype is an independent implementation inspired by the CrossMacro workflow. It is not an official release of the original project and is not affiliated with or endorsed by its author.

## 🧰 Stack
| Component | Purpose |
|---|---|
| Kotlin + Jetpack Compose + Material 3 | App and UI |
| Android AccessibilityService | UI event observation and gesture playback |
| Shizuku API 13.1.5 | Shell-based `input` playback after explicit user authorization |
| JSON macro format | `crossmacro-android`, version 1 |

## ✨ Current implementation
- 📊 Dashboard with recording/playback state
- ⏺️ Record `TYPE_VIEW_CLICKED` component bounds, `TYPE_VIEW_TEXT_CHANGED` events, and physical key-down events delivered to AccessibilityService
- 👆 Replay tap steps with Accessibility `dispatchGesture`, or Shizuku `input tap`
- ⌨️ Replay text steps with focused editable-node `ACTION_SET_TEXT`, falling back to Shizuku `input text`
- 🔑 Replay physical key codes through the Shizuku user-service bridge
- 🔁 Repeat playback and remove individual steps
- 💾 Save the current macro as JSON in app-private preferences
- 📂 Import/export JSON files through Android Storage Access Framework
- ⚙️ Configure macro name and repeat count
- 🔀 Explicit backend selection: Automatic, Accessibility, Shizuku

## ⚠️ Important Android limitations
This prototype does **not** claim desktop-equivalent global input capture.

- Accessibility events are semantic UI events, not raw touchscreen or mouse event streams. Some apps (games, custom canvases, secure windows) do not expose useful click/text events.
- `TYPE_VIEW_TEXT_CHANGED` may report the entire current field value rather than individual key presses. Text playback sets a focused editable field's value. Physical keyboard key-down events are recorded only when Android routes them through the AccessibilityService filter; key replay requires Shizuku and does not preserve modifier-key combinations or key-up timing.
- Shizuku shell input can replay taps/text where Android's `input` command supports them. It does not expose a universal raw input recorder, and behavior varies by Android/OEM version.
- A floating overlay, raw mouse motion/scroll capture, full mouse-button state capture, key-up timing/modifier fidelity, and background scheduling are not implemented in this initial prototype.
- Use Accessibility and Shizuku only for apps and actions you are authorized to automate. The app does not attempt to bypass secure-window protections.

## 🔨 Build
Open this directory in **Android Studio Ladybug (2024.2.1)** or newer with **JDK 17** and **Android SDK Platform 35** installed, then allow Gradle sync and choose **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

Command line, on a machine with Gradle/Android SDK installed:

```bash
gradle :app:assembleDebug
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

> [!NOTE]
> This source project has not yet been compiled or runtime-tested, because the environment it was written in had no Android SDK, Gradle, or network access. No prebuilt APK is provided; please build it yourself using the steps above.

## 🚀 First run
1. Install and start Shizuku if you want to use its backend.
2. Open **CrossMacro Android > Settings**.
3. Enable the CrossMacro Accessibility Service in Android Accessibility settings, or grant Shizuku permission.
4. Choose **Automatic** to prefer Accessibility when available and use Shizuku when Accessibility is unavailable.
5. Test with a simple app and non-sensitive actions first.

## 📦 Package
`dev.crossmacro.android`

## 📄 License
This project is licensed under the **GNU General Public License v3.0**. See the [LICENSE](LICENSE) file for the full text.

```text
SPDX-License-Identifier: GPL-3.0-only
```

The original CrossMacro desktop application is licensed under GPL-3.0-only. This Android prototype is a separate implementation inspired by the public feature concept of the original project (https://github.com/alper-han/CrossMacro). Review the upstream license and attribution requirements before distributing it as an official CrossMacro derivative, and keep the credit to the original author when redistributing.

## 🧩 Compatibility note
The Gradle project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, compile SDK 35, and JDK 17. Dependency resolution requires internet access on the first Android Studio sync.