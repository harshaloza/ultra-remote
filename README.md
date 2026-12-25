<p align="center">
  <img src="Docs/Images/logo.png" width="96" height="96" alt="Ultra Remote logo">
</p>

<h1 align="center">Ultra Remote</h1>

<p align="center">
  <strong>Control your Windows PC from your Android phone</strong><br>
  Created by <strong>HARSHAL OZA</strong>
</p>

<p align="center">
  <a href="https://github.com/harshaloza/ultra-remote/releases/latest"><img src="https://img.shields.io/badge/Download-Android%20app%20%2B%20Windows%20program-00796B?style=for-the-badge&amp;logo=github&amp;logoColor=white" alt="Download Ultra Remote for Android and Windows"></a>
</p>

<p align="center">
  <a href="#installation">Installation</a> ·
  <a href="#features">Features</a> ·
  <a href="Docs/UserGuide.md">User guide</a> ·
  <a href="https://github.com/harshaloza/ultra-remote/releases">Release notes</a> · <a href="LICENSE">AGPL-3.0 License</a>
</p>

See your PC's screen on your phone, control it by touch or with a real keyboard and mouse, and move files, text and sound between the two. Use a public server, or your own.

<p align="center">
  <img src="Docs/Images/connect.png" width="200" alt="Connect screen with a list of PCs">
  <img src="Docs/Images/floating-button.png" width="200" alt="Floating button opened to its choices during a session">
  <img src="Docs/Images/shortcuts.png" width="200" alt="Panel with Windows shortcuts">
  <img src="Docs/Images/menu.png" width="200" alt="Session menu">
</p>

## Installation

**Requirements** — an Android phone with Android 8.0 or later, a 64-bit Windows 10 or 11 PC, and your own server, which can run on that PC.

1. Open the [latest release](https://github.com/harshaloza/ultra-remote/releases/latest) and download the `.exe` on your PC and the `.apk` on your phone.
2. Start the program on the PC. It shows the PC's **ID** and a **one-time password**.
3. Install the app on the phone. Android asks you to allow installing from your browser or file app.
4. Enter the address and key of [your own server](Docs/UserGuide.md#your-own-server) on the PC under **Settings > Network**. Then click the code symbol beside the PC's ID and scan the code with the app. It connects by itself.
5. Later, tap the PC in the app and enter its password. You can save the password with your fingerprint.

The Windows program is unsigned, so Windows may display a publisher warning. Each release includes SHA-256 checksums.

> **Only connect to PCs you own or are allowed to control.** Anyone with a PC's ID and password can control it, so don't share them with people you don't trust.

## Features

Select a feature for detailed instructions.

| Feature | Function |
| :--- | :--- |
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
| [Setup with a code](Docs/UserGuide.md#your-own-server) | The PC shows a QR code. Scan it, and the phone connects without typing. A code works once, for two minutes. |
| [Sign-in protection](Docs/UserGuide.md#sign-in-protection) | Two-factor codes, and saved passwords locked with your fingerprint. |
| [Updates](Docs/UserGuide.md#updates) | The app finds new versions by itself and installs them with one tap. |
| [Lost connections](Docs/UserGuide.md#lost-connections) | The session comes back by itself. On mobile data the picture adjusts to the network. |

## Your own server

The phone and the PC find each other through your own server. There is no public one, and no account. The server is a small free program for a computer that stays on; enter its address and public key on both sides once. See [using your own server](Docs/UserGuide.md#your-own-server).

## Good to know

- Your phone and PC encrypt the session between them. The app refuses to go on when it can't verify the PC.
- Task Manager, Ctrl+Alt+Del and windows of programs running as administrator need Ultra Remote to be installed on the PC, not only started.
- The Windows program also connects from PC to PC.
- Tested on a Samsung Galaxy A55 with Windows 11. [Development notes](Docs/DevelopmentNotes.md) list what has been checked and what hasn't.

## Setup and support

<details>
<summary><strong>The connection doesn't work</strong></summary>

- **The PC is offline** — start Ultra Remote on the PC and check that it says it is ready.
- **Wrong password** — the one-time password changes. Read it again on the PC.
- **The PC isn't found** — both sides must use the same server. Check **Settings > Network** on the PC and **Settings** in the app.

Still stuck? [Open an issue](https://github.com/harshaloza/ultra-remote/issues) and describe what you did and what the app said. Leave out your ID and password.

</details>

<details>
<summary><strong>Project files</strong></summary>

| Location | Contents |
| --- | --- |
| `app/` | The Android app: Kotlin and Jetpack Compose |
| `ultraremote/` | The Windows program's source. [Where it comes from and what changed](ultraremote/CHANGES.md) |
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

GitHub builds it. In a fork, open **Actions > Build Windows program > Run workflow**. It takes about 45 minutes, and the program is attached to the finished run.

</details>

## License

Android app and changes copyright © 2026 HARSHAL OZA. Distributed under the [GNU Affero General Public License v3](LICENSE).

Ultra Remote includes and builds on [RustDesk](https://github.com/rustdesk/rustdesk), copyright its authors and Purslane Tech Pte. Ltd. It is not made, endorsed or supported by RustDesk. If you pass on a modified version, or let others use one over a network, the license requires you to offer them its source code.
