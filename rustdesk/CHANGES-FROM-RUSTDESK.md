# Changes from RustDesk

This folder is a modified copy of [RustDesk](https://github.com/rustdesk/rustdesk), changed on
2026-12-23 for the Ultra Remote project.

- RustDesk source: commit `024d2def16a17e120197edcfcf7d0a4df330b253`
- `libs/hbb_common`: commit `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`, included as plain files
- The exact list of changes: the git history of this folder, after "Add RustDesk source, unmodified"

## What was changed

- The name people see. It is `UltraRemote` where a space is not allowed (the app's internal name, which also
  names its settings folder and link type) and `Ultra Remote` elsewhere. The Android app ID is
  `net.ultraremote.host`, so it can be installed next to the official RustDesk app.
- The icons, which are now Ultra Remote's own.
- The About page, the "Powered by" line and the file details. RustDesk's website, pricing, download and privacy
  links are gone; Website opens this project, and the server tip opens Settings > Network.

## What was deliberately kept

- The licence (`LICENCE`, GNU AGPL v3) and the copyright notices. About shows a short "Based on RustDesk" notice,
  because the licence requires the program to keep its legal notices.
- RustDesk's servers as the default, until you enter your own in the settings
- Help links that only appear on Linux and macOS, or when controlling a Linux PC
- Code names, and names of signed parts such as the printer driver
- The addresses the build downloads its parts from

RustDesk treats a renamed copy as a "custom client", so it does not look for RustDesk updates.

Ultra Remote is not made, endorsed or supported by RustDesk or Purslane Tech Pte. Ltd.
