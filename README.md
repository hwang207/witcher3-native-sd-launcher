<p align="center">
  <img src="res/mipmap-xxxhdpi/ic_launcher.png" alt="Witcher 3 Native SD Launcher Icon" width="128" />
</p>

<h1 align="center">Witcher 3 Native SD Launcher</h1>

<p align="center">
  A standalone companion launcher for the <strong>unmodified official</strong> <code>Witcher 3 - Native</code> Android app (<code>dev.ess.witcher3native</code>) that lets you keep your game <code>.nsp</code> files, Switch keys, and optional <code>Lossless.dll</code> on any microSD card folder via <code>LARECOMP_DATA_ROOT</code> — without root, Shizuku, frontends, or APK modification.
</p>

- **Package:** `dev.custom.witcher3nativesdlauncher`
- **App label:** `Witcher 3 Native SD`
- **Latest release:** https://github.com/hwang207/witcher3-native-sd-launcher/releases/latest

---

## Screenshot

<p align="center">
  <img src="docs/screenshot.png" alt="Witcher 3 Native SD Launcher Screenshot" width="360" />
</p>

---

## How It Works

1. You select the folder on your microSD card (or internal storage) that contains your `.nsp` files and `prod.keys` (plus optional `title.keys` and `Lossless.dll`).
2. The launcher parses the NSP/NCA metadata in place, extracts only the small `ExeFS` (~50 MB) to `<dataRoot>/extracted/exefs/`, and writes `<dataRoot>/extracted/pkg.cfg` pointing directly to your `.nsp` files — **no 30+ GB RomFS extraction required**.
3. When you tap **Launch Witcher 3 Native**, it starts the unmodified `dev.ess.witcher3native/.Witcher3NativeActivity` with the `env` extra set to `LARECOMP_DATA_ROOT=<dataRoot>`.

Because the official APK is never modified or re-signed, its built-in signature integrity check stays completely intact.

---

## Features

- **MicroSD / Arbitrary Folder Picker** — Uses Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) with a manual POSIX path fallback.
- **Editable `LARECOMP_DATA_ROOT`** — Automatically proposes a space-free default path (such as `/storage/<UUID>/W3Data`) and validates against spaces/commas.
- **In-Place Setup & Config Inspection** — Detects and validates existing `pkg.cfg`, base/update/DLC NSPs, and `Lossless.dll` status, with streaming `ExeFS` extraction and live progress log.
- **Automatic Optional `Lossless.dll` Sync** — Automatically copies `Lossless.dll` from the selected NSP folder (or a `Lossless/` subfolder) into `<dataRoot>/Lossless.dll` during both **Setup** and **Launch**.
- **Auto-Launch & Configure Shortcut** — Optional cancelable 1.2-second auto-launch timer, plus a home-screen long-press **Configure** shortcut to jump straight back to settings.
- **13-Language Localization (Android-Native i18n)** — Automatically follows the device system language with English fallback (`en`, `zh-Hans`, `zh-Hant`, `ja`, `ko`, `de`, `es`, `fr`, `it`, `nl`, `pt-BR`, `ru`, `pl`).

---

## Requirements

- **Android 11+** (API 30 or newer).
- **Unmodified official `Witcher 3 - Native` APK** (`dev.ess.witcher3native`) installed separately.
- **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) granted to both apps.
- **exFAT-formatted microSD card** (FAT32 cannot hold NSP files larger than 4 GB).
- Your own legally dumped Switch `.nsp` files (base game, optional update, optional DLCs) and `prod.keys` (plus `title.keys` if needed).
- *(Optional)* `Lossless.dll` for `lsfg-vk` frame generation:
  - Requires **Lossless Scaling 3.x** containing Vulkan SPIR-V shaders (e.g., `3.2.2.0`).
  - **Lossless Scaling 4 / `3.3.0.0`** (DXBC-only, no SPIR-V shaders) is **not** compatible.

---

## Quick Start

1. Download the latest `Witcher3NativeSDLauncher.apk` from [Releases](https://github.com/hwang207/witcher3-native-sd-launcher/releases/latest) and install it alongside the official `Witcher 3 - Native` app.
2. Put your Witcher 3 `.nsp` files, `prod.keys` (and optional `title.keys` / compatible `Lossless.dll`) into a folder on your microSD card.
3. Open **Witcher 3 Native SD** and grant **All Files Access** when prompted.
4. Select your NSP folder (and adjust `LARECOMP_DATA_ROOT` if desired).
5. Tap **Set Up Game Files** to generate `extracted/pkg.cfg` and `extracted/exefs/` (and copy `Lossless.dll` if present).
6. Tap **Launch Witcher 3 Native**.

---

## Building from Source

No Gradle or external dependencies are required. The PowerShell build script uses the JDK and Android SDK command-line tools directly and automatically detects `JAVA_HOME` (or `javac.exe` on `PATH`), `ANDROID_HOME` / `ANDROID_SDK_ROOT` (or `%LOCALAPPDATA%\Android\Sdk`), newest installed `build-tools`, and Android platform API 34+.

### Prerequisites

- **JDK 17+** (compiles with `--release 11`)
- **Android SDK Platform 34+** and **Build Tools 34+** (`aapt2`, `d8`, `zipalign`, `apksigner`)
- Windows PowerShell 5.1+

### Build

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

The script automatically:
1. Compiles and runs JVM unit tests (`test/PkgSetupTest.java`).
2. Compiles and links Android resources with `aapt2`.
3. Compiles Java sources with `javac`.
4. Dexes bytecode with `d8`.
5. Packages and aligns the APK with `zipalign`.
6. Generates a local `debug.keystore` (gitignored) if one does not exist, signs the APK with `apksigner`, and verifies the signature.

Output APK: `dist\Witcher3NativeSDLauncher.apk`

---

## Project Structure

```text
├── AndroidManifest.xml
├── build.ps1
├── docs/
│   └── screenshot.png
├── res/
│   ├── mipmap-xxxhdpi/ic_launcher.png
│   ├── values/                  # Default English strings & theme
│   ├── values-*/strings.xml     # 12 additional localized string sets
│   └── xml/                     # locales_config.xml & shortcuts.xml
├── src/dev/custom/witcher3nativesdlauncher/
│   ├── MainActivity.java
│   ├── PkgSetup.java
│   ├── StoragePathResolver.java
│   └── SwitchCrypto.java
└── test/
    └── PkgSetupTest.java
```

---

## Disclaimer & License

This repository contains **only** the source code for the companion launcher. It does **not** include, distribute, or link to any game files, `.nsp` dumps, cryptographic keys (`prod.keys` / `title.keys`), GPU drivers, `Lossless.dll`, or the official `Witcher 3 - Native` APK. You must provide your own legally obtained files.

This project is not affiliated with CD PROJEKT RED or the developers of `Witcher 3 - Native`.

Released under the [MIT License](LICENSE).
