# Changes from RustDesk

This folder is a modified copy of [RustDesk](https://github.com/rustdesk/rustdesk), changed from
2026-12-23 on for the Ultra Remote project.

- RustDesk source: commit `024d2def16a17e120197edcfcf7d0a4df330b253`
- `libs/hbb_common`: commit `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`, included as plain files
- The exact list of changes: the git history of this folder (called `rustdesk/` at first), after "Add RustDesk source, unmodified"

## What was changed

- The name people see. It is `UltraRemote` where a space is not allowed (the app's internal name, which also
  names its settings folder and link type) and `Ultra Remote` elsewhere. The program file is `UltraRemote.exe`.
- The icons, which are now Ultra Remote's own.
- The setup code can also hold the web address and secret of the optional [web gate](../web-gate/README.md). Its window
  has "Lost a phone?", which makes a new secret and shuts out the phones with the old one (`flutter/lib/common/web_gate.dart`).
- The About page, the "Powered by" line and the file details. RustDesk's website, pricing, download and privacy
  links are gone; Website opens this project, and the server tip opens Settings > Network.
- The names of the program's own files: `libultraremote.dll`, `RuntimeBroker_ultraremote.exe`.
- While someone controls this PC, its mouse pointer is a blue arrow with a blinking glow (the phone can switch that off) and a blue border pulses around its screens. The border can be
  switched off here (Settings > General, "Show a glowing border while connected") and on the phone.
  (`src/whiteboard`, `src/server/connection.rs`; the messages have our own fields `screen_border` = 1001 and
  `hide_pointer` = 1002, which takes the pointer off this PC's screen.)
- Settings leave out what Ultra Remote doesn't use: accounts, the printer page, Telegram, RDP sharing, rendering and
  connection methods, port forwarding, WebSocket, insecure TLS, Disable UDP. Some still appear while they are on, to
  turn them off. (`flutter/lib/desktop/pages/desktop_setting_page.dart`)
- Removed for good (Git's history has them): RustDesk's public server and its key, the account login, address book and
  device groups, the account ("API") server and its setup commands, the updater that downloaded RustDesk's own
  releases, the remote printer's page and drivers, the older window toolkit, and the Android, iOS, macOS, Linux and web
  apps with their packaging. Without a server the program says so; with a server but without its key it refuses to
  connect, instead of going on unencrypted.
- **Setup code**: a code symbol beside the ID shows a QR code that sets up a phone with the server and this PC's ID,
  and lets it in once within two minutes (`setup_pass.rs`). The PC's password is never in it.

## What was deliberately kept

- The licence (`LICENCE`, GNU AGPL v3) and the copyright notices. They are behind "Legal notices" on the About page,
  because the licence requires the program to keep them within reach.
- Names inside the code, and names of signed parts such as the virtual display driver
- The engine's Linux code, because the build reads it to connect the screens with the engine
- The addresses the build downloads its parts from

Ultra Remote is not made, endorsed or supported by RustDesk or Purslane Tech Pte. Ltd.
