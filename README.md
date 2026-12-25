<p align="center">
  <img src="Docs/Images/logo.png" width="96" height="96" alt="Ultra Remote logo">
</p>

<h1 align="center">Ultra Remote</h1>

<p align="center">
  <strong>Control your Windows PC from your Android phone</strong><br>
  Created by <strong>HARSHAL OZA</strong>
</p>

<p align="center">
  <a href="https://github.com/harshaloza/ultra-remote/releases/latest"><img src="https://img.shields.io/badge/Download-Android%20app%20%2B%20Windows%20program-0B57D0?style=for-the-badge&amp;logo=github&amp;logoColor=white" alt="Download Ultra Remote for Android and Windows"></a>
</p>

<p align="center">
  <a href="#installation">Installation</a> ·
  <a href="#features">Features</a> ·
  <a href="#how-it-connects">How it connects</a> ·
  <a href="Docs/UserGuide.md">User guide</a> ·
  <a href="https://github.com/harshaloza/ultra-remote/releases">Release notes</a> ·
  <a href="LICENSE">AGPL-3.0 License</a>
</p>

See your PC's screen on your phone, control it by touch or with a real keyboard and mouse, and move files, text and sound between the two. Everything runs through **your own server**, so Ultra Remote needs no account and no subscription.

<p align="center">
  <img src="Docs/Images/setup.png" width="18%" alt="First start: add your server by scanning the PC's code">
  <img src="Docs/Images/connect.png" width="18%" alt="Connect screen with a list of PCs">
  <img src="Docs/Images/floating-button.png" width="18%" alt="Floating button opened to its choices during a session">
  <img src="Docs/Images/shortcuts.png" width="18%" alt="Panel with Windows shortcuts">
  <img src="Docs/Images/menu.png" width="18%" alt="Session menu">
</p>

## Installation

**Requirements** — an Android phone with Android 8.0 or later, a 64-bit Windows 10 or 11 PC, and [your own server](Docs/UserGuide.md#your-own-server), which can run on that same PC.

From the [latest release](https://github.com/harshaloza/ultra-remote/releases/latest), download:

| File | Where it goes |
| :--- | :--- |
| `UltraRemote-…-x86_64.exe` | The PC you want to control |
| `UltraRemote-….apk` | Your phone |
| `ultraremote-web-gate.exe` | Optional, beside your server: lets the phone connect [without Tailscale](#how-it-connects) |

1. **PC:** start the program and enter your server's address and key under **Settings > Network**.
2. **Phone:** install the app. Android asks you to allow installing from your browser or file app.
3. **Connect them:** on the PC, click the code symbol beside its ID. In the app, tap **Scan the code**. The phone connects by itself.
4. **From then on:** tap the PC in the app and enter its password. You can save the password with your fingerprint.

The Windows program is unsigned, so Windows may display a publisher warning. Each release includes SHA-256 checksums.

> **Only connect to PCs you own or are allowed to control.** Anyone with a PC's ID and password can control it, so don't share them with people you don't trust.

## Features

Select a feature for detailed instructions.

| Feature | Function |
| :--- | :--- |
| [Setup with a code](Docs/UserGuide.md#your-own-server) | The PC shows a QR code. Scan it, or pick a picture of it, and the phone connects without typing. A code lets one phone in once, within two minutes. |
| [From any network](web-gate/README.md) | Reach the PC from other networks, even without Tailscale on the phone. Optional. |
| [Touch and trackpad](Docs/UserGuide.md#touch-and-trackpad) | Tap where you want to click, or slide an arrow like on a laptop. Pinch to zoom up to 5×. |
| [Real keyboard and mouse](Docs/UserGuide.md#real-keyboard-and-mouse) | Connect them to the phone by Bluetooth or USB. All buttons, the wheel, held keys and combinations work. |
| [Blue arrow and glowing border](Docs/UserGuide.md#blue-arrow-and-glowing-border) | The person at the PC sees where you point and that someone is connected. Switch the border off on either side. |
| [Floating button](Docs/UserGuide.md#floating-button) | Every choice in one half circle. Tap it, or hold and slide. |
| [Windows shortcuts](Docs/UserGuide.md#windows-shortcuts) | Copy, paste, switch windows, Task Manager, Ctrl+Alt+Del and more with one tap. |
| [Files and folders](Docs/UserGuide.md#files) | Send and save whole folders. An interrupted copy can continue. |
| [Copy and paste](Docs/UserGuide.md#copy-and-paste) | Copy text or a picture on one device and paste it on the other. |
| [Sound and voice call](Docs/UserGuide.md#sound-and-voice-call) | Hear the PC, or talk with the person sitting there. |
| [Chat](Docs/UserGuide.md#chat) | Write with the person at the PC during a session. |
| [Command line](Docs/UserGuide.md#command-line) | Run Windows commands without using the PC's screen. |
| [Screenshots and recording](Docs/UserGuide.md#screenshots-and-recording) | Save a picture or a video of the session to your phone. |
| [Privacy screen](Docs/UserGuide.md#privacy-screen) | Cover the PC's screen while you work, and block its keyboard and mouse. |
| [Your PCs](Docs/UserGuide.md#your-pcs) | Names, favourites, search, home screen shortcuts and waking a sleeping PC. |
| [Sign-in protection](Docs/UserGuide.md#sign-in-protection) | Two-factor codes, and saved passwords locked with your fingerprint. |
| [Updates](Docs/UserGuide.md#updates) | The app finds new versions by itself and installs them with one tap. |
| [Lost connections](Docs/UserGuide.md#lost-connections) | The session comes back by itself. On mobile data the picture adjusts to the network. |

## How it connects

The phone and the PC find each other through a small free server that you run yourself, for example on the PC. The app uses the fastest way that works:

```mermaid
flowchart TB
    P["Phone"]
    subgraph H["Your PC"]
        direction TB
        S["Your server"]
        U["Ultra Remote"]
        G["Web gate<br>(optional)"]
    end
    P -- "1. Same Wi-Fi or Tailscale" --> S
    P -. "2. Internet, port 443" .-> G
    G -. "only with the secret" .-> S
    S --- U
```

| Way | Needs | Speed |
| :--- | :--- | :--- |
| **1. To your server** | The same network, or a private one such as Tailscale on both | Fast |
| **2. Through the web gate** | Tailscale on the PC only, and a [one-time setup](web-gate/README.md) | Slower: about 4 Mbit/s and 0.3 seconds of delay when measured |

The session is encrypted between the phone and the PC either way. **Never open the server itself to the internet**; that is what the gate is for. [Set up your own server](Docs/UserGuide.md#your-own-server)

## Good to know

- The app refuses to go on when it can't verify the PC.
- The PC has to be on, and your server running. The app can [wake a sleeping PC](Docs/UserGuide.md#your-pcs) on the same network.
- Task Manager, Ctrl+Alt+Del and windows of programs running as administrator need Ultra Remote to be installed on the PC, not only started.
- The Windows program also connects from PC to PC.
- Tested on a Samsung Galaxy A55 with Windows 11. [Development notes](Docs/DevelopmentNotes.md) list what has been checked and what hasn't.

## Setup and support

<details>
<summary><strong>The connection doesn't work</strong></summary>

- **The PC is offline** — start Ultra Remote on the PC and check that it says it is ready.
- **Wrong password** — the one-time password changes. Read it again on the PC.
- **The PC isn't found** — both sides must use the same server. Scan the PC's code again, or check **Settings > Network** on the PC and **Settings** in the app.
- **It works at home, but not elsewhere** — switch Tailscale on on the phone, or set up the [web gate](web-gate/README.md).
- **The code was used or is too old** — click **New code** on the PC and scan again within two minutes.

Still stuck? [Open an issue](https://github.com/harshaloza/ultra-remote/issues) and describe what you did and what the app said. Leave out your ID, password, server address and any picture of the QR code.

</details>

<details>
<summary><strong>Project files</strong></summary>

| Location | Contents |
| --- | --- |
| `app/` | The Android app: Kotlin and Jetpack Compose |
| `ultraremote/` | The Windows program's source. [Where it comes from and what changed](ultraremote/CHANGES.md) |
| `web-gate/` | The optional guard for connecting without Tailscale on the phone. [How to set it up](web-gate/README.md) |
| `windows-build/` | The finished Windows program and its checksum |
| `Docs/` | [User guide](Docs/UserGuide.md), [development notes](Docs/DevelopmentNotes.md) and pictures |
| `.github/workflows/` | The build of the Windows program |

</details>

<details>
<summary><strong>Build the Android app</strong></summary>

You need JDK 21 and the Android SDK. Put the SDK's path in `local.properties` as `sdk.dir=...` and run this from the repository root.

~~~powershell
.\gradlew testDebugUnitTest assembleDebug
~~~

The app is written to `app/build/outputs/apk/debug/app-debug.apk`.

</details>

<details>
<summary><strong>Build the Windows program</strong></summary>

GitHub builds it. In a fork, open **Actions > Build Windows program > Run workflow**. It takes about 20 minutes, and the program is attached to the finished run.

</details>

<details>
<summary><strong>Build the web gate</strong></summary>

You need [Rust](https://rustup.rs). Run this in the `web-gate` folder.

~~~powershell
cargo test
cargo build --release
~~~

</details>

## License

Android app and changes copyright © 2026 HARSHAL OZA. Distributed under the [GNU Affero General Public License v3](LICENSE).

Ultra Remote includes and builds on [RustDesk](https://github.com/rustdesk/rustdesk), copyright its authors and Purslane Tech Pte. Ltd. It is not made, endorsed or supported by RustDesk. If you pass on a modified version, or let others use one over a network, the license requires you to offer them its source code.
