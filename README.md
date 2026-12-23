# Ultra Remote

A native Android app (Kotlin, Jetpack Compose) for viewing and controlling a Windows PC, using the
RustDesk protocol.

| Folder | What it is |
|---|---|
| `app/` | The Android app |
| `windows-build/` | The finished Windows program |
| `rustdesk/` | RustDesk's source code, renamed to Ultra Remote. See `rustdesk/CHANGES-FROM-RUSTDESK.md` |
| `PHASE-2-NOTES.md` | How the connection works, test results and known limits |
| the first analysis | The early analysis that led to using RustDesk |

## Build the Android app

Needs JDK 21 and the Android SDK (put its path in `local.properties` as `sdk.dir=...`).

    ./gradlew testDebugUnitTest assembleDebug

The app is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Licence

GNU Affero General Public License v3; see `LICENSE`. This project includes and builds on
[RustDesk](https://github.com/rustdesk/rustdesk), copyright its authors and Purslane Tech Pte. Ltd.
Ultra Remote is not made, endorsed or supported by RustDesk. If you give someone the app, or let them
use a modified version over a network, the AGPL requires you to offer them the matching source code.
