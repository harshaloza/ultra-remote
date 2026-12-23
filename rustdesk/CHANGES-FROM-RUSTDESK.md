# Changes from RustDesk

This folder is a modified copy of [RustDesk](https://github.com/rustdesk/rustdesk), changed on
2026-12-23 for the Ultra Remote project.

- RustDesk source: commit `024d2def16a17e120197edcfcf7d0a4df330b253`
- `libs/hbb_common`: commit `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`, included as plain files
- The exact list of changes: the git commit "Rename RustDesk to Ultra Remote"

## What was changed

Only the name people see. It is `UltraRemote` where a space is not allowed (the app's internal name,
which also names its settings folder and link type) and `Ultra Remote` elsewhere. The Android app ID is
`net.ultraremote.host`, so it can be installed next to the official RustDesk app.

## What was deliberately kept

- The licence (`LICENCE`, GNU AGPL v3) and every copyright notice
- Code names, file names such as `rustdesk.exe` and `RustDesk.app`, driver names, and links to RustDesk's website
- Icons and logos, which are still RustDesk's; replace them before giving builds to other people
- RustDesk's servers as the default, until you enter your own in the settings

RustDesk treats a renamed copy as a "custom client", so some defaults and update behaviour differ from
the official app.

Ultra Remote is not made, endorsed or supported by RustDesk or Purslane Tech Pte. Ltd.
