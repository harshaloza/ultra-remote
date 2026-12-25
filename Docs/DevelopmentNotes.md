# Development notes

How each part works, what was checked and what wasn't, in the order it was built.

**Build:** `app-debug.apk` (18.8 MB), `assembleDebug` green, 4/4 JVM unit tests passing, libsodium + JNA
native libraries bundled for arm64-v8a, armeabi-v7a, x86_64.

## What landed in Phase 2 (implemented against RustDesk source, not from memory)

| Piece | Status | Source of truth |
|---|---|---|
| Wire protocol schema | ✅ generated from real `.proto` | `rustdesk/rustdesk` `libs/base/protos/message.proto` + `rustdesk/hbb_common` `protos/rendezvous.proto` |
| Rendezvous exchange | ✅ `PunchHoleRequest` → parse `PunchHoleResponse` / `RelayResponse` / `FetchLocalAddr` | generated `RendezvousMessage` |
| Peer address decode | ✅ `AddrMangle.decode` (v4 + v6), ported line-for-line | `hbb_common/src/lib.rs` |
| Password hashing | ✅ `SHA256(SHA256(pw‖salt)‖challenge)` | `rustdesk/src/client.rs` |
| NaCl handshake | ✅ verify `SignedId` → seal secretbox key via `crypto_box` → `PublicKey` | `client.rs` `create_symmetric_key_msg` / `secure_connection` |
| Per-message crypto | ✅ `crypto_secretbox` seal/open, per-direction nonce counter | `client.rs` `Encrypt` |
| Login | ✅ builds encrypted `LoginRequest`, parses `LoginResponse{peer_info|error}` | generated `Message` |
| Direct P2P transport | ✅ hole-punch dial + adopt socket | — |
| Status reporting | ✅ reaches CONNECTED **only** on a real `peer_info` | — |

JVM unit tests (`app/src/test`): varint framing round-trip, password-hash determinism/salting, AddrMangle IPv6 decode.

## Verified on-device, 2026-12-23 (emulator + public server + a self-hosted hbbs/hbbr with a real online host)

Against `rs-ny.rustdesk.com` and a self-hosted `hbbs`/`hbbr` on the same machine with a live RustDesk
host registered on it, the following are confirmed working end to end:

- App installs, launches, renders Connect/Remote/Settings; libsodium loads (no `UnsatisfiedLink`).
- **Framing** — RustDesk `BytesCodec` (the original varint was the bug): verified by a real
  `PunchHoleResponse` from the live server.
- **Rendezvous** — `PunchHoleRequest` → parsed `PunchHoleResponse`/`RelayResponse`; `ID_NOT_EXIST`,
  `OFFLINE` and real relay responses all handled.
- **Key auth** — self-hosted hbbs with a key: `PunchHoleRequest.licence_key` accepted (no more
  "invalid key").
- **Relay negotiation** — for the online host, hbbs returns a `RELAY_RESPONSE`; the app decodes the
  **server-signed peer identity** (`sign(IdPk, server_sk)` → peer sign pk) with the server key.
- **Relay transport** — `request_relay` to hbbs is **acked**, and `create_relay` connects to `hbbr`
  (hbbr logs the controller's relay request).
- Settings now **persist** (SharedPreferences) — a prior bug reset the server to `rs-ny` on every
  app restart, which masked the above for a while.

### UPDATE — full encrypted session handshake VERIFIED against a real RustDesk host (real phone, self-hosted server)

Driving a real Android phone (Galaxy A55) as controller against the Windows RustDesk host  on a self-hosted hbbs/hbbr, the complete connection protocol now works end to end,
confirmed by the app's own logs AND the host's logs:

- **Relay pairing:** hbbr logs `Relayrequest <uuid> ... got paired` (host ↔ phone). Two fixes made
  this work: reuse the uuid from the initial `RelayResponse` (not a fresh one) and connect to the
  relay immediately (the host aborts within ~30ms otherwise — os error 10053); and point the host's
  relay at the LAN IP, not loopback.
- **NaCl secure handshake:** app log `Secured(secretbox channel established)`; host log
  `#NNNN Connection opened`. Required fix: the signed payload is an `IdPk` protobuf — parse `IdPk.pk`
  for the peer box key (was reading raw bytes → "box decryption failure").
- **Encrypted messaging:** the app decrypts the host's messages — required matching RustDesk's
  `tcp.rs` nonce scheme (per-direction u64 seqnum, incremented BEFORE use, little-endian in the first
  8 of 24 nonce bytes).
- **Login round-trip:** app sends an encrypted `LoginRequest` and receives + decrypts the host's
  `LoginResponse`. **Login succeeds** (2026-12-23 19:27, build with the fixes below): app event
  `LoggedIn(width=1920, height=1080)`; the host started its VP9 encoder for the session, which stayed
  open about 50 s until End was pressed. Earlier attempts got "Offline" because of app bugs, now fixed:
  `LoginRequest.username` must be the HOST's ID, and the typed password was never passed on.

So rendezvous + key auth + relay pairing + NaCl box key exchange + secretbox encryption
and login are demonstrated against a genuine RustDesk host. Remaining: Phase 2b (video decode and
input). Also: libsodium/JNA are not 16 KB page-aligned; Android warns about it on newer phones.

### Phase 2b: live video VERIFIED (2026-12-23 19:35, Galaxy A55)

`VideoRenderer` decodes VP9 with MediaCodec (`c2.exynos.vp9.decoder`) onto a SurfaceView: 1920x1080,
first frame ~0.3 s after login, 17-22 fps, over the relay on the same Wi-Fi. The picture survived a
rotation, and resumed after leaving and reopening the app (new surface -> `refresh_video` keyframe).
Frames are not acknowledged one by one (that seemed to cap a distant relay below 4 fps; 27 fps direct on the LAN after the change; relay not re-measured); audio is disabled at login. VP9 only.
Not done then: clipboard, audio (both added in phase 2g), switching monitors (phase 2h).

### Phase 2c: control VERIFIED (2026-12-23 19:45, Galaxy A55)

Checked against a window on the PC that logged every event: click, double-click, right-click, drag,
two-finger scroll, trackpad mode, typing, Backspace, Enter, Esc, Ctrl+A, portrait and landscape.
Mouse mask = `type | button << 3`; wheel y > 0 scrolls up on a Windows host; text goes as `seq`,
Enter as a control key, shortcuts as `chr` + modifiers with `press`, all in Legacy keyboard mode.
Limits: portable RustDesk can't control administrator windows or UAC prompts, and Ctrl+Alt+Del needs
RustDesk installed. The pointer is always drawn as an arrow. Pinch zooms up to 5x (`Viewport`); the view follows the pointer in trackpad mode.

### (historical) The earlier blocker to a live session

The **host does not join the relay channel**: `hbbr` logs the controller's relay request but never a
matching one from the host, so the two sides never pair and the secure handshake/login can't run over
a live link. hbbs acks the controller's `request_relay` but the host isn't dialing the relay. This is
an **hbbs↔host coordination step inside RustDesk's server**, and in this setup it's aggravated by the
**same-machine topology** (host, server and emulator all on one box, loopback vs LAN interfaces).
Debugging it needs host-side RustDesk logs, or — more practically — a **normal topology**: a real
Android phone as controller and the Windows host on an ordinary network, where RustDesk's own relay
coordination is exercised the way it's designed. Per the project rule, **a full remote-desktop
session has NOT been demonstrated yet.**

----
### (earlier public-server note)
- A `PunchHoleRequest` for a bogus ID to `rs-ny.rustdesk.com:21116` got a correctly-framed
  `PunchHoleResponse` back, parsed and surfaced as the server's "target device is offline". Protobuf encode + TCP framing + decode all confirmed.

## What still needs a LIVE ONLINE HOST to verify or finish

Implemented structurally; the remaining path runs only once a real online RustDesk host ID answers:

1. ~~Rendezvous channel framing~~ — **RESOLVED & verified** (`BytesCodec`, TCP).
2. **Peer connect + handshake.** On a real `PunchHoleResponse` with a peer address, AddrMangle decode →
   direct/relay socket → the NaCl handshake + login run. The secretbox **nonce constants** in
   `PcSecureChannel` are the main thing to confirm against a live peer.
3. **Relay path.** `RelayResponse` is parsed; the relay connect + `RequestRelay` framing is a follow-up
   (currently reports a clear "relay follow-up" status instead of pretending).
4. **Same-LAN `FetchLocalAddr`** path: reported, not yet handled.
5. **Video decode (Phase 2b):** `EncodedVideoFrame` → MediaCodec onto the surface; input serialization.

## Phase 2b (next increment)

- Video decode: `EncodedVideoFrame` → `MediaCodec` (VP9/VP8/H264/H265) onto the `RemoteScreen` surface.
  The engine already extracts frames per codec in `PcSession.Event.VideoFrame`.
- Input: serialize `MouseEvent` / `KeyEvent` and send encrypted (hooks exist in `sendInput`).

## How to demonstrate a real connection (needed to call Phase 2 "done")

Per the project rule against claiming success unproven, a live run needs:
1. A Windows PC running **RustDesk** showing its **ID + password** (and, for a self-hosted server,
   set that host in the app's Settings; otherwise it uses `rs-ny.rustdesk.com`).
2. An Android device/emulator running this APK, both able to reach the rendezvous server.

With those, I can iterate on items 1–2 above until `login_response{peer_info}` arrives (status →
CONNECTED), then build out video (2b).

---

## License notice (important)

This client is **interoperable with RustDesk and derived from RustDesk's AGPL-3.0 project**: the
`.proto` schemas under `app/src/main/proto/` are copied from RustDesk, and the handshake/auth logic
follows RustDesk source. Distributing this app therefore carries **AGPL-3.0** obligations (offer
corresponding source under AGPL, including to users who interact with it over a network). This is
legitimate open-source reuse — unlike the original UltraViewer-impersonation goal  — but it is strong copyleft. If a non-copyleft result is required, switch
the protocol module to VNC/RFB (BSD-style); the UI and architecture are protocol-agnostic and would
be reused unchanged.

### Phase 2d: public server (2026-12-23, works on the same network only)

The app now supports rs-ny.rustdesk.com: published server key, relay address taken from the server's
answer (port 21117 on the ID server itself is refused), same-network answers, a check that the signed
key is for the requested ID, and connection retries. A live session through it worked with the phone on
Wi-Fi (19:58). From mobile data the server REFUSES (20:12):
"this public server currently requires users to log in before connecting"; it also says it is for demo
and testing only. That is their access rule, so the app must not work around it. Remote use therefore
needs our own server on an address the phone can reach. Same-network sessions may go direct
(27 fps, 20:10) or through a relay (under 4 fps with per-frame acks; not re-measured since).
The PC's RustDesk was switched to the public server through its
settings; `rustdesk-pc-settings-backup.toml` holds the previous (test server) values.

### Mobile data (2026-12-23)

At 20:32 the user connected from mobile data through the public server (relay ovh-fr2), although it had
refused at 20:12, so its login rule is not applied every time; don't rely on it. They reported an
unstable frame rate. Likely cause, from RustDesk's `video_qos.rs`: with no cap the host climbs towards
30 fps, cuts back when the link queues, and climbs again. On a metered network the app now asks for at
most 15 fps and low image quality at login; Wi-Fi is unchanged. Built and unit-tested; NOT yet tried on
mobile data. To confirm from the PC: its log's "Option update" line should show custom_fps: 15.

Correction (20:41): the phone still had the 20:08 build (no cap) for that 20:32-20:35 session, and the
user calls it "steadier". Its own log: 7-11 fps (one dip to 2) until 20:34:26, then 19-29 fps to the
end. That is one slow stretch and one fast one, not the repeated climb-and-cut guessed above; the cause
of the slow stretch is unknown (signal, relay, or little moving on screen). The 15 fps cap would have
LOWERED the good stretch. Compare both builds on mobile data before keeping the cap.

Frame-rate measurements with the capped build (installed 20:42):
- 20:45 mobile data, cap in use (PC log: Low, custom_fps 15): 7-9 fps, user's own screen content.
- 20:44 Wi-Fi, no cap, user's own content: 8-13 fps.
- 20:48 Wi-Fi, no cap, constantly scrolling window: 22-24 fps. So low numbers can just mean a still screen.
- 21:12 mobile data with the scrolling window: REFUSED by the public server (login required), like 20:12.
Whether the cap helps is therefore still unknown. The public server is not dependable for mobile data;
the next step is our own server, reached over Tailscale (already running on the PC, not on the phone).

### Phase 2e: own server over Tailscale (2026-12-23)

PC RustDesk and the phone app both use hbbs/hbbr on this PC at its Tailscale address;
hbbs runs with `-k _ -r <PC's Tailscale address>:21117`. Both devices must have Tailscale on. The server was started
by hand and does not survive a reboot. Session verified at 21:17 on Wi-Fi through Tailscale: 25-28 fps.
Mobile data: connected at 21:19:53 with Wi-Fi off (cap applied), but the phone's Samsung "auto turn on
Wi-Fi" feature restored Wi-Fi within about 5-10 s, so no usable mobile frame rate yet. Test away from home.
Detail: the first ~4-8 s of that 21:19:53 session ran on mobile data at the 15 fps cap, and the session
carried on at 14 fps without dropping when the phone moved back to Wi-Fi. Too short to judge the cap.

The server now starts at Windows sign-in through two scheduled tasks, 'Ultra Remote ID server' and 'Ultra Remote relay server' (hidden, normal user rights, 21:22). A reboot itself has not been tested.
RustDesk itself opens 15 s after sign-in through a third task, 'Ultra Remote RustDesk'.

### Phase 2f: self-adjusting frame rate on mobile data (2026-12-23)

`FrameRateGovernor` replaces the fixed 15 fps cap on metered networks: starts at 20, moves between 10 and
30 using the host's once-a-second delay report (TestDelay.last_delay), and sends changes as
Misc.option.custom_fps. It climbs only while the picture is moving and backs off from rates that fail.
Logs under `UltraRemoteRate`. 26 unit tests pass. Live test 21:32 over Tailscale on Wi-Fi with a
temporary build that throttled reading: 20 -> 30 in 11 s; at 600 kbps -> 20 -> 10 within 12 s, delay
peaked at 6.2 s and was back under 100 ms after ~25 s; throttle off: back to 25 in ~28 s. Real mobile
data NOT yet tested.

Real mobile data, 21:39:33 (direct Tailscale path, not relayed): limit 20 -> 10 -> 15 -> 10. The limit
reacted, but the probe delay still reached 5-7 s several times at 10 fps, with the PC sending roughly
0.4-0.8 Mbps. RustDesk's encoder targets a bitrate, so fewer frames alone do not send fewer bytes.
Next step: lower the picture quality (custom_image_quality) together with the frame rate.

### Phase 2g: sound and shared copied text (2026-12-23)

Sound: the host sends 10 ms Opus packets (48 kHz stereo here) after `disable_audio = No`, and nothing
while the PC is silent. `SoundPlayer` decodes them with MediaCodec; `SoundQueue` drops the oldest after
a burst so sound can't fall behind the picture. Starts muted on metered networks. Copied text: plain
text only, `Clipboard` messages, Zstandard when the host compresses it. The phone's text is sent only
if copied within 5 minutes of connecting or later, and not when marked sensitive. Never log it.
VERIFIED on the Galaxy A55 over Wi-Fi: sound played (22:32), text PC -> phone (22:30), text phone -> PC
(confirmed by the user). Not measured: delay between sound and picture, sound on mobile data.

Android closes an app's sockets about 5 s after another app comes to the front ("Software caused
connection abort", 22:31:10), which breaks pasting on the phone. `SessionService`, a foreground service
with a notification, prevents that; while away the host is asked for 1 fps, and the session ends after
10 minutes. VERIFIED on Wi-Fi: 14 s in another app (22:42:26-22:42:40) on one connection, picture back
1.3 s after returning and at 27 fps again. Not tested: the 10 minute limit, and mobile data.

### Phase 2h: session menu, new look and icon (2026-12-23, version 0.3.0)

"More" during a session opens a menu: picture quality (`OptionMessage.image_quality`), the PC's screens
when there are several (`SwitchDisplay` without a size, because with one the host changes that screen's
resolution), Task Manager (Ctrl+Shift+Esc), Ctrl+Alt+Del, lock and restart. Lock and Ctrl+Alt+Del are
sent as one key-down, like RustDesk's own client. Ctrl+Alt+Del is offered only when `sas_enabled` says
RustDesk runs as an installed service; without that nobody can reach the Windows sign-in screen from the
phone either, so lock and restart warn about it. Restart is `force_reboot`: unsaved work is lost.

VERIFIED: 38 unit tests, and the real screens drawn on the PC with Robolectric (light, dark, landscape,
both questions, the quality choice). Live on the
Galaxy A55 (23:00, #1261): the PC received Best, Low and Balanced, 27-28 fps throughout; Task Manager
opened. It runs elevated, and while an elevated window is in front Windows drops EVERY click from a
portable, non-elevated RustDesk, also those on other windows, so the phone is stuck until someone at the
PC switches windows. The host reports this (`foreground_window_elevated`, `uac`); the app now shows it,
and offers Task Manager only when RustDesk is installed. NOT TESTED: that notice in a live session, lock,
restart, Ctrl+Alt+Del, switching screens (this PC has one monitor), renaming a PC on the phone.

## Phase 2i: file transfer (0.4.0)

More → Files shows the PC's folders and drives. Files go both ways, one at a time, with progress and cancel.

- RustDesk ignores file messages on a normal session. Files need a second connection whose login carries
  `file_transfer`. The host accepts the session's password again for it when `my_id`, `my_name` and
  `session_id` match a running session, even after a one-time password has changed. So the engine keeps
  the session id and password in memory until the session ends; the password is never stored or logged.
- `PeerConnector` finds and reaches the PC for both connections. `SecureFileLink` logs in,
  `PcFiles` does the transfers, and `PhoneStorage` reads and writes files on the phone.
- Files from the PC go to Downloads/Ultra Remote through MediaStore, hidden until complete, so no storage
  permission is needed. Android 9 and older ask for a place each time.
- File names from the PC or phone are cleaned before use, so none can point to another folder.
- When the PC already has the file, the app asks before replacing it. An identical one is not sent again.
- The 10-minute limit for a session left in the background waits for running transfers.
- Not included: deleting or renaming files on the PC.

### Whole folders and interrupted copies

- A folder is one RustDesk job with a list of files. Empty folders are created on the PC separately; on the
  phone they are left out, because MediaStore has no empty folders. Hidden files on the PC are left out.
- Saving a folder on the phone needs Android 10 or newer. A second copy goes into "Name (2)".
- One answer about replacing goes for the whole folder.
- An interrupted copy can go on in the same session or the next one with that PC, while the app keeps running.
  It isn't written to disk, so closing the app loses it (Android removes the hidden part after some days).
- Phone to PC: the host only finishes a file (`.download` to its real name) when the next one starts, and only
  goes on with a part when its own file number matches. So we start again from the last file it may not have
  finished, tell it to skip the ones it has, and ask for a part only until the first file is written.
  Giving up an interrupted copy leaves the `.download` and `.digest` files on the PC.
- PC to phone: always from the first file, skipping those saved with the same name, size and date.
- `offset_blk` is in bytes, not blocks, and has 32 bits; a part over 4 GB starts again.

Checked: 29 tests against a stand-in PC that follows the host's rules, and previews of the screens.
Checked live on the Galaxy A55 over Tailscale and the relay (2026-12-23): a 1.8 MB video fetched three times
and a 330 KB photo sent, all identical to the originals by SHA-256. The second connection was accepted while
the main session ran.
Checked live the same evening with our own Windows program (1.5.5) as the host, directly over Wi-Fi: a folder of
19 photos (27 MB) saved on the phone and a folder of 7 PDFs (6 MB) sent, all identical by SHA-256.
Not checked live: going on after an interruption, folders inside folders, large files, replacing, cancelling, and
Android 9 or older.

## 2j. Screenshots and recording

- Screenshot: `PixelCopy` from the video surface into a PNG in the PC's own resolution, in Pictures/Ultra Remote.
- Recording: the VP9 pictures and Opus sound go into a WebM file as they arrive (`record/`), in Movies/Ultra Remote.
  Nothing is encoded again, so it costs no quality and next to no battery. Some apps want MP4 instead.
- `client_record_status` makes the host restart its encoder with a keyframe and send another at least every 240
  frames. If none comes within 2 s we ask for a refresh. The host's "recording" permission is respected.
- Neither stream has a usable common clock, so both get their arrival time. Holes in the sound are filled with
  silence, because some players skip ahead over them.
- A new screen size starts a new file. Android 9 and older ask for a place, so there it ends the recording.
- While recording, the frame rate isn't lowered when the user switches to another app. The 10-minute limit stays.
- The pointer isn't part of the PC's picture, so neither a screenshot nor a recording shows it.

Checked: tests with the header, order, silence, bursts, size changes and a full phone; and a file made from real
VP9 and Opus, decoded with ffmpeg's libraries (every picture, no holes in the sound, jumping).
Live on the Galaxy A55 over Wi-Fi with our own Windows program: a 1920 x 1080 screenshot, and recordings
of 8 and 42 seconds, every picture readable, no holes, a second keyframe after 21 s. "Open" brings up Android's list of
apps. The PC was silent both times, so the sound in them is only filler.
Not checked live: recorded sound, long recordings, a size change, switching apps while recording,
Android 9 and older.

## 2k. Chat

- Plain text both ways in `Misc.chat_message` (`chat/`, `ui/remote/ChatScreen.kt`). The PC shows it in its connection
  window, which stays open after the session when the last message has no answer.
- The PC confirms nothing, so the app only says "Not sent" when sending failed, and never "delivered".
- A message is shown with "Reply", as a notification in another app, or neither when the chat is open. Unread ones
  are counted on "More".
- Kept in memory for the session only, never logged. At most 4,000 characters a message and 500 messages.

Checked: tests of order, unread counting and notifications; previews of the screens. Live on the Galaxy A55 over Wi-Fi:
a message each way (the phone's log shows the one from the PC; the other is the user's word).
Not checked live: the notification in another app, a dropped connection.

## 2l. Favourites and search

- A star on each PC keeps it at the top of "Your PCs". The list holds 20 PCs, but a favourite is never dropped.
- The search button (shown from two PCs on) finds PCs by any words of the name, or by the ID with or without spaces.
- Saved as a fourth field in the same list, so lists from older versions still open.

Checked: tests of order, limit, search and an old list; previews, also with only the room a phone keyboard leaves.

On the phone (Galaxy A55, 2026-12-24): a star set on a PC saved by the older version stayed after closing and reopening the app, and is in the saved list. Not tried on the phone: order and search, which need two PCs.

## 2m. Wake the PC

- In a PC's menu: "Set up waking" asks for the hardware (MAC) address of its network port, then "Wake up" sends the wake signal (`wake/WakeOnLan.kt`): UDP port 9, three times, to the whole network.
- It is sent on the Wi-Fi or cable network itself, never into a VPN such as Tailscale. So it only works while the phone is in the PC's own network; from elsewhere another device there would have to send it.
- The app asks the PC for the address with RustDesk's own discovery question (UDP 21119). Only an *installed* Windows program answers; for the portable one the address is typed in.
- Nothing confirms that a PC woke up, so the app only says that the signal was sent.
- Saved as a fifth field in the list of PCs.

The test laptop (Lenovo 82K1) can't be woken through its USB Wi-Fi adapter. Its cable port (Realtek) has waking switched on in Windows.

Checked: tests of the address, the signal, the network's broadcast address and the discovery answer; previews. Not checked live: waking a PC, the address lookup.

## 2n. Two-factor login

- When the PC answers the password with "2FA Required", the app asks for the 6-digit code (`CodeForm.kt`) and sends it as `Message.auth_2fa` as soon as it is complete. After a wrong code it asks again (`LoginAnswer.kt`).
- The PC closes the connection after 3 minutes without a right code.
- While it waits, the session's notification already runs. Without it Android would cut the connection when the user opens the authenticator app.
- The connection for files needs no second code: the PC accepts it as part of the same session.
- The code is never logged or saved. "Trust this device" isn't offered, so the code is asked for every time.

Checked: tests of the PC's answers and of the message; previews of the code screen.

On the phone (Galaxy A55, 2026-12-24, our Windows program): the PC asked for the code, and the session started 16 seconds later with the right one. Not checked live: a wrong code, the 3-minute limit, opening files in a session that needed a code.

## 2o. Picture at the top, and a floating button

- On an upright phone the picture is at the top instead of in the middle, so it stays put when the phone keyboard opens. Notices and the recording timer are below it.
- More > Buttons (or Settings) switches between the button bar and one floating button (`FloatingMenu.kt`), which leaves the whole screen to the picture. The bar is still the default.
- The button: a tap opens the menu; holding opens it until the finger lifts, and sliding to a row chooses it; dragging right away moves it to the left or right side. The place is remembered. Unused, it fades but stays visible.
- The strip under the button is excluded from Android's Back gesture, or sliding inwards could leave the session.

Checked: tests of the picture's place and the menu's layout on four screen sizes; previews that tap, hold, slide and drag.

On the phone (Galaxy A55, 2026-12-24): the picture is at the top, the button shows, fades and was moved, and the choice and place are saved. Not confirmed live: choosing by holding and sliding, and a phone held sideways.

## 2p. The floating button opens a half circle

- The list of rows became a half circle around the button (`MenuWheel.kt` has the geometry): Screen, Input, Keys, Files, Chat, Actions, End. Screen, Input and Actions open a second ring. The layout works like the wheel in AnyDesk, which the user asked for; the drawing, colours, icons and code are our own.
- "Show bar" under Actions brings the button bar back.
- Dragging bug: the button flickered between two places about 100 px apart. The finger was measured from the button, which moved with it. It is now measured from a part that stays still until the finger lifts.
- On a low screen the wheel gets smaller, and very small ones leave the names out.

Checked: a film of the bug on the phone; tests of the wheel on four screen sizes, both sides; previews that tap, hold, slide into the second ring and drag step by step. Not checked live yet.

### Second dragging fix

- Live, the first drag worked but the next one started with a jump of about 470 px. In `now.run { home }` Kotlin takes the outer `home`, so the gesture kept using the place the button had when the session opened. Sliding over the wheel had the same fault. The test only dragged once; it now drags and chooses again from three new places.
- The button can rest anywhere along the side. Near the top or bottom the half circle becomes a larger quarter circle.
- Holding opens the menu after 350 ms instead of 250, so a slow start of a drag does not open it.
- Every session starts with the trackpad, and it is the first choice under Input.

Checked: tests and previews. On the phone (Galaxy A55, 2026-12-24) the user reports that dragging is smooth. Not confirmed live: the corners, the second ring, and a phone held sideways.

## 2q. Our own arrow, and the floating button first

- The mouse pointer in a session is the arrow of our logo (`PointerArrow.kt`): blue since 0.5.0 (before that green), with a dark edge and a thin light one, so it shows on every background. It is only drawn on the phone; the pointer on the PC, and in screenshots and recordings, is not changed.
- The floating button is the default, and the first choice under More > Buttons. Someone who chose the bar keeps it.

Checked: tests, and previews of the arrow on six backgrounds with its tip marked. The user approved the design (2026-12-24); no session has run with it yet.

## 2r. Connect with a fingerprint

- "Save, locked with my fingerprint" appears under a typed password. After that, tapping the PC asks for the fingerprint and connects. The menu of the PC has "Forget password".
- `lock/PasswordVault.kt`: AES-256-GCM with a key in the Android Keystore that needs a strong biometric for every single use, both to save and to read. Adding a fingerprint to the phone destroys the key, and the app then asks for the password again. Each password is tied to its PC's ID.
- A password is kept only when the PC accepted it (being asked for a two-factor code counts), and removed when the PC answers "Wrong Password" to a saved one. Removing a PC from the list removes its password.
- Left out of Android backups. Needs Android 11; on older phones, or without a fingerprint set up, nothing is shown.
- Useful only with a permanent password on the PC, because a one-time password changes.

Checked: tests of the locking with an ordinary key, and previews of the screens and of what is kept and removed. On the phone (Galaxy A55, 2026-12-24): a password was locked and unlocked with the fingerprint. It was a one-time password, so the PC refused it the second time, and the app removed it as intended. Not confirmed live: a login with a saved permanent password.

## 2s. Windows shortcuts

- Input > Shortcuts in the floating menu, or More > Shortcuts, opens a panel with 27 key combinations for editing, windows and the browser (`input/Shortcuts.kt`). It stays open and sits below the picture, or beside it when the phone is sideways.
- The Windows key can now be held with another key (`ControlKey.Meta` as a modifier). RustDesk presses the held keys only for the key down and releases them right after, so the Start menu does not open.
- Win+L is left out, because Windows ignores it from programs; Lock the PC does that.

Checked: a test that every button sends exactly the keys written on it, and previews. The user reports that they work on the PC (2026-12-24); which ones were pressed is not recorded.

## 2t. Mouse speed

- Arrow speed (trackpad only), scroll speed and reversed scrolling (`input/PointerFeel.kt`): seven steps each, 0.4 to 2.5 times. Normal is what it was before.
- Input > Speed in the floating menu, or More > Mouse speed, opens them in a panel beside the picture, so a change can be tried at once. They are in Settings too, and are remembered.

Checked: the real gesture code with simulated fingers at several speeds and both directions, and previews. The user reports that the settings work on the phone (2026-12-24).

## 2u. Reconnecting

- A running session that loses its connection is brought back by itself (`Comeback.kt`, loop in `PcProtocolEngine.connectTo`): quick tries first, then every 5 seconds, for 2 minutes. The last picture stays on screen, darkened.
- The PC sends something every second, so 10 seconds of silence counts as lost. Before, a dead direct connection could go unnoticed.
- The PC remembers a session for 30 seconds (`SESSION_TIMEOUT` in RustDesk's `connection.rs`), found by phone ID, name and session number. Within that time the old one-time password and two-factor code still count. Later only a permanent password works, and the app says so after one try. That refusal never removes a saved password.
- Quality, sound and the chosen screen are put back. Clicks and keys from the moment of the loss are thrown away. A recording stops and is saved; copies stop and can be continued.
- No new tries when the PC ended the session, after "Restart the PC", when the PC can't be verified, or when the first login never worked.

Checked: the whole engine against a simulated PC over real sockets (without encryption, which has no library for tests), and previews. Live with airplane mode on the phone (2026-12-24): lost at 12:31:40, back at 12:32:06 on the sixth try, and the PC logged "is recent session", so no new password was needed.

That test also showed that RustDesk's public server refuses connections from another network unless the user is logged in, which this app can't do. A fresh Ultra Remote on Windows and a fresh app both start on that server, so set your own server on both sides (done on the user's PC and phone on 2026-12-24).
After that, live on the own server: connected through its relay at 12:39:56, and when the phone changed networks at 12:40:38 the session was back within a second ("is recent session").

## 2v. Home screen shortcuts

- The three dots next to a PC > Add to home screen (`shortcut/PcShortcuts.kt`). The icon opens the app at that PC: with the fingerprint question if its password is saved, else ready to type the password.
- The icon holds only the ID and name. Any app can send the same intent, so it works only for PCs in the list and never connects by itself.
- Renaming a PC renames its icon. Removing it from the list switches the icon off (Android doesn't let an app delete it); adding the PC again switches it back on.
- Tapped during a session with that PC: goes back to it. With another PC: a message to end the session first. After a failed connection: opens the tapped PC.

Checked: tests through the whole app, and previews. Live on the Galaxy A55 (2026-12-24): added through the menu, then tapped with the app open and with it closed; both times it opened at the PC with the password field ready. Not checked live: returning to a running session, the fingerprint question from the icon, renaming, and switching an icon off and on.

## 2w. Copying pictures

- A picture copied on one side can be pasted on the other, under the same setting as text ("Share what you copy").
- From the PC: Windows' host sends bare pixels (`ImageRgba`) and/or a PNG. When there is text too, the text wins, because cells and formatted text come with a picture of themselves. The picture is saved as a PNG in the app's cache and offered through a `FileProvider`; only the newest is kept. Limit: 16 million pixels.
- To the PC: sent as `ImagePng`, which the host also offers as a bitmap for older programs. At most 6 MB, or 1.5 MB on mobile data, because everything else waits while it is sent; a larger one is made smaller. A short message says when it was sent.
- What is copied on the PC now also arrives while another app is in front. Android lets an app read the clipboard only in front, so a phone copy crosses when the user comes back to the session.
- Copied files, and Copy on a picture file in Explorer, don't cross; use Files.

Checked: tests with real picture files, damaged ones, wrong sizes, and that nothing is sent back. Live between the Galaxy A55 and the PC over Wi-Fi (2026-12-24, 13:40): a 640x400 picture copied on the PC was on the phone in under half a second, and a 900x600 one copied in Samsung's Gallery was on the PC within a second of returning to the session; every pixel the same both ways, and Windows offered it as PNG and as a bitmap. Not checked live: pasting into another phone app, large photos, mobile data.
Drive C: was full (151 MB) on 2026-12-24 and made tests fail with "not enough space"; the local test setup now keeps its temporary files in `app/build/preview/tmp`.

## 2x. Screen size

- Session menu > Screen size, or the floating button > Screen > Size: the sizes Windows lists for the shown screen (`SupportedResolutions`, in the login answer and in every `SwitchDisplay`). Sizes in the screen's own shape first, nothing under 600 pixels (`domain/model/ScreenSize.kt`).
- Sent as `change_display_resolution` (host 1.2.4 or later). The host never says that it failed, so after 8 seconds without a change the app says so.
- The host puts the normal size back when the last session to it ends. It stores the new size in Windows' settings, so if the PC loses power or the host program is killed during a session, the size stays and has to be put back in Windows' display settings.
- After a lost connection the app asks for the chosen size again, because the host may have put the normal one back by then.
- The video decoder now starts over when the size changes, not only when the screen does.
- Not while recording: a video file has one size. Not when the PC doesn't allow control: the host ignores it.

Checked: tests, the simulated PC (size asked, asked again after a lost connection, not after going back to normal) and previews. Live between the Galaxy A55 and the PC (2026-12-24, 13:52): 1920x1080 to 1280x720 and back. The PC changed, the picture came back sharp in the new size, and the pointer reached the corners in both sizes. Set to 1280x720 at 14:01:33 and disconnected at 14:01:36: the PC put 1920x1080 back at once. Not checked live: a lost connection with another size.

## 2y. Privacy screen

- Session menu > Privacy screen, or the floating button > Actions > Privacy. The PC lays a cover over its screens; the phone keeps seeing the desktop. The PC's own keyboard and mouse are blocked meanwhile, except Ctrl + P, which ends it.
- RustDesk's "privacy mode" (`TogglePrivacyMode`, answers in `BackNotification`). Only its two covering kinds are used, never the one that switches the real screens off (`protocol/pc/PrivacyScreen.kt`). Windows 10 2004 or later.
- The app calls the screen covered only after the PC has confirmed it. Without an answer for 12 seconds it says so.
- The host ends it when the connection ends, and closes other people's connections when it starts.
- After a lost connection the app asks for it again, and says that the screen may be visible until then. While the PC still counts the old connection it refuses the new one ("Someone turns on privacy mode, exit"); the app keeps trying. If someone ended it at the PC, it isn't switched on again by itself.
- Fixed along the way: what the PC doesn't allow (control, files, restart, recording, sound) is told before the login is through, and the app forgot it at login. The buttons then looked usable though the PC refused them.

From RustDesk's source it doesn't need to be installed on the PC. The same Windows calls (the user's token, `CreateProcessAsUserW`) worked here without administrator rights, with a harmless command, and then the cover itself did in the live test.

Checked: tests, the simulated PC (asked, confirmed, asked again after a lost connection, not after Ctrl + P) and previews. Live between the Galaxy A55 and the PC (2026-12-24), Ultra Remote only started there, not installed: asked at 18:34:44, the cover was on the screen about 2 seconds later, frames kept reaching the phone while it was on (10 to 25 a second), and at 18:35:23 it was gone again with the session still running. The user ended it with Ctrl + P at the PC (the log doesn't say how it ended). Not checked live: ending it from the phone, ending by disconnecting, a lost connection while covered, more than one screen.

## 2z. Voice call

- Session menu > Voice call, or the floating button > Actions > Call. The person at the PC accepts in Ultra Remote's window there. Only the phone can call; RustDesk has no calls from the PC's side.
- `VoiceCallRequest` / `VoiceCallResponse` (`protocol/pc/VoiceCall.kt`). A late or foreign answer is ignored by its timestamp. Without an answer for 45 seconds the phone hangs up.
- During the call the PC sends its microphone in place of its own sound; that comes back afterwards. A PC without a microphone keeps sending its own sound, so the caller would hear themselves.
- With sound off, the host neither plays the caller nor sends its microphone. So the app switches sound on for the call and off again afterwards, and the sound button is disabled meanwhile.
- The phone's voice: Opus, 48 kHz mono, 32 kbit/s, 20 ms packets (`sound/Microphone.kt`). Android has an Opus encoder from version 10; on older ones the call is disabled. The microphone runs only between accepting and hanging up. Switched off, it sends silence.
- `sound/CallAudio.kt`: other apps go quiet, the voice comes from a headset or else the loudspeaker, with Android's echo removal. The PC's side has none: with loud speakers there, the caller can hear an echo.
- What is said isn't recorded in a screen recording.
- The call goes on in another app (a service of type `microphone`), and the 10-minute limit then doesn't end the session. A lost connection ends the call, also when the session comes back.
- Not with the privacy screen on: nobody at the PC could accept.

Checked: tests, the simulated PC (ringing, accepted, declined, hung up on either side, no answer, microphone lost, connection lost) and previews. The microphone, the encoder and the sound of a call can't be tested without a phone. Live between the Galaxy A55 and the PC over Wi-Fi (2026-12-24, 18:47): asked for the microphone, accepted at the PC, 38 seconds. The PC switched from its own sound to its microphone, opened its speakers for the phone's voice about a second after accepting (what is said in that second isn't played), and went back to its own sound at hanging up. The phone used its loudspeaker and put everything back afterwards; no errors on either side. The user reported it as working. Not checked live: a headset, mobile data, declining, the call while another app is in front, sound switched off before the call.

## 3a. Command line

- Session menu > Command line, or the floating button > Input > Command. A Windows command line (PowerShell 7 if it is in its usual folder, else Windows PowerShell) that runs beside the session, without using the PC's screen. Whoever sits at the PC sees only that a command line is connected.
- RustDesk's "terminal" on a connection of its own, like files (`SecureFileLink`, `protocol/pc/PcCommandLine.kt`), with the session's id and password. It runs as the user signed in to Windows. When Ultra Remote is only started, not installed, it has the rights of that program: normally no administrator rights.
- The PC can switch it off (`enable-terminal`); it says so only when asked for one. A PC that can't do it at all says that in the login answer (`features.terminal`), and the menu entry is then disabled.
- It goes on while the user is back at the PC's picture. It ends with `exit`, with End the command line in its menu, and with the session or its connection. RustDesk can keep it running for later (`terminal-persistent`), but then it may stay open on the PC with nobody coming back; so a long command dies when the connection is lost, and the app says that.
- When a connection just closes, RustDesk's host presses Enter once more before it stops the command line, which could run a half-typed command. So the app asks it to close first (`CloseTerminal`), which stops it without that; also when the session ends. With a lost connection it can't: a command typed but not entered may then still run.
- `terminal/Terminal.kt` turns Windows' output into rows: colours, moves, erasing, the second screen that editors use, wide characters, 3,000 rows to scroll back. Windows asks at the start where the cursor is, and the terminal answers. Mouse control inside programs isn't supported.
- Its size follows the phone: turning, the keyboard and the text size give Windows a new number of columns and rows. Text is then broken anew the way Windows does it, so its own redraw changes nothing.
- Pasting several lines asks first, because each may run right away. Control characters are left out of pasted text. What is typed and shown is never logged or stored.

Checked: tests, the simulated PC (its login, the cursor question, a lost and a silent connection) and previews. A real Windows console on this PC was recorded with harmless commands, started the way RustDesk starts it, and replayed: after each of four size changes our rows were the same as in Windows' redraw. Live between the Galaxy A55 and the PC (2026-12-24, 19:10), Ultra Remote only started there, not installed: the PC took the session's password again, started PowerShell within a tenth of a second, and printed to the phone, including a longer, compressed output; no errors about it on either side. It kept running after going back to the picture. The logs don't tell what was typed. Not checked live: ending it, a lost connection, mobile data, editors, an installed PC.

## 3b. Blue arrow, glowing border, a real keyboard and mouse, our own name

- On the PC: while someone controls it, Windows' own pointer becomes a blue arrow with a blinking glow (`SetSystemCursor` with an animated pointer that Windows plays by itself), and a blue border glows around every screen. A second process of the program does this (`ultraremote/src/whiteboard`); the border is a click-through layered window that never takes the focus. It pulses: bright and dim for a second each, with a fade of only five steps, because every step is also a new picture for the phone. The phone's picture has the border but not the arrow, because Windows keeps its pointer out of screen pictures. The first version left its window out of screen pictures (`WDA_EXCLUDEFROMCAPTURE`): on Windows 11 build 26300 with this PC's graphics, such windows are not visible to anyone, however they are drawn. The pointer stays blue during the whole connection, also when someone at the PC moves the mouse. The usual pointers come back at the end, and at the program's start if it was ended by force.
- The border can be switched off on the phone (session menu, floating button > Actions, app settings) and on the PC (Settings > General). When the PC forbids it, it never shows. The phone can leave the arrow to itself ("Arrow on both sides", `show_my_cursor`); the PC then shows no pointer at all (our own field `hide_pointer` = 1002, `MagShowSystemCursor`). Programs don't notice it, and Windows shows the pointer again by itself if ours is killed. It stays on when someone else is connected who didn't ask for this, such as RustDesk's own app. Checked on the PC with a test program that reads from the screen's output whether there is a pointer.
- Our own field `screen_border` = 1001 in `OptionMessage`; the PC says in `platform_additions` that it knows it and whether it is allowed. A PC with RustDesk itself, or our older program, isn't asked for the arrow: it would also appear in the phone's picture.
- A keyboard connected to the phone (`input/PhysicalKeyboard.kt`): keys are sent by their place, down and up apart, so the PC's keyboard language decides what they type and combinations and held keys work. The phone keeps volume, Back and the like, and some combinations that Android takes for itself (such as with the Win key). Nothing stays pressed when a menu, another app or the end of the session comes between.
- A mouse connected to the phone (`ui/remote/PhysicalInput.kt`): the arrow is where it points; left, right, middle and side buttons, wheel, dragging, and Ctrl or Shift with a click. At the edge of an enlarged picture it moves the picture along.
- The PC program's folder is now `ultraremote/`, and its files, details and About page carry our name. See `ultraremote/CHANGES.md` for what stays and why.

Checked: tests, the simulated PC, and a pretend mouse and keyboard on the session's picture. The arrow and the border were drawn on this PC with the program's own drawing code: look, no focus taken, on and off, ending, a new connection taking over. Not checked yet: a session with the new PC program, and a real keyboard and mouse on the phone.

## 3c. The app updates itself

- `update/`: asks GitHub's API for the latest release when the app opens (not again within six hours while it runs), and only offers a higher version. It takes the first `.apk` of the release, from our own release address only, and only with the SHA-256 that GitHub gives for it.
- Nothing is downloaded before the user taps Update. The file goes to Android's `PackageInstaller`, which refuses another app or another signing key. From Android 12 on, the app asks for doing it without a further question; Android decides.
- For a new release: raise `versionCode` and `versionName`, sign with the same key as before, and tag it `v<versionName>`. If the signing key is lost, no installed app can be updated any more.

## 3d. The Windows program's colours

- The app's palette (`ui/theme/Theme.kt`) takes the blue and the greys of the Windows program's `MyTheme`, for both dark and light. Text colours keep a contrast of at least 4.5 to 1. The pointer on the phone has the blue of the one on the PC.
- The icon is blue (#0058CC with #A6D0FF and white) on both sides.

## 3e. Movement and large text (0.5.1)

- `ui/theme/Motion.kt` holds every duration and curve. Without it, the navigation library fades each screen for 0.7 s.
- The floating button's place is read only where it is placed, so dragging it doesn't build the menu again. A flick is carried on for 0.15 s to choose the side.
- Labels that can't grow (button bar, wheel) use `LimitedText`; the text of everything else follows the phone's setting.
- `FileName` shortens a name in its middle; a screen reader still gets all of it.
- Removing a PC deletes its saved password at once. Undo keeps only the locked form in memory while its message shows.
- Checked with drawn screens at 1, 1.3 and 2 times the text size on a phone 320 dp wide.

## 0.6.0: a project of its own

- Both programs only know the user's own server. The public server, accounts, address book, the old updater, the printer and the other platforms are gone; see `ultraremote/CHANGES.md`. The parts above that mention the public server describe older versions.
- A phone that still had the public server saved starts without one and shows "Add your server". A server without a key isn't used, on either side.
- `ultraremote/build.py` is gone; the few commands it ran are in `.github/workflows/build-windows.yml`.
- Checked (2026-12-25): both installed over the versions before, which kept the PC's ID, the phone's PCs and the fingerprint password; the server saw the PC; a session on Wi-Fi through the user's server was verified, encrypted and showed picture and sound. Not checked: mobile data with this build, and the hidden pointer in a session.

## 0.7.0: setup with a QR code

- The PC program shows `ultraremote:setup?v=1&id=..&host=..&key=..&pass=..` as a QR code (`showPhoneSetupCode` in `dialog.dart`); the app reads it in `SetupCode.kt`. It holds the server's address, its public key and the PC's ID, never the PC's password.
- The app doesn't register the link with Android, so a web page can't change the server. A code for another server than the one in use asks first. Codes without a valid 32-byte key are refused.
- `pass` (`setup_pass.rs`) is 20 random characters that the PC accepts once, within two minutes; a new code replaces it. It is only in memory. After that the session's own later connections use it like a one-time password. Two-factor codes and the PC's other checks still apply, and a PC that accepts connections by click only makes none.
- The scanner is `zxing-android-embedded` (Apache 2.0), which works without Google's services. The camera is only asked for when scanning.
- The code's window asks once a second whether the pass is still open (`setup-pass-open`) and closes when a phone has used it. `PictureCode.kt` reads the code from a picture chosen with Android's own picker, which needs no permission.
- Checked (2026-12-25, 12:47): a Galaxy A55 scanned the PC's screen and connected with the pass. With the finished build (13:17 and later), scanning by camera and from a photo both connected, and the code's window closed.
- The ID server ended during the PC's standby, and Windows took that for a normal end. Both server tasks now also start every minute; a running server is left alone.

## 0.8.0: without Tailscale on the phone

- `web-gate/` is a small Rust program between Tailscale Funnel and the user's own servers. A phone sends `URG1`, `i` or `r`, and a 32-byte secret; the right one gets `K` and is connected through. See its README.
- Why not open the servers: hbbs 1.1.16 passes `RequestRelay` on without checking the key, and trusts `X-Real-IP` from callers; hbbr checks a key only when started with `-k`.
- The app (`ServerRoute.kt`, `WebTransport.kt`) tries the server directly for 1.5 s, and uses the web address only if that fails. The certificate must belong to the address. The secret is kept out of backups and logs.
- The setup code has two new parts, `web` and `gate`, from the PC options `web-address` and `web-gate-secret`. Apps before 0.8.0 ignore them.
- To the PC, every phone that comes through the gate has the address 127.0.0.1, so they share the limit on wrong passwords.
- Checked on one PC (2026-12-25): app code, real gate, real servers, and the first message of the PC's encrypted handshake; the TLS check against a good and three bad certificates. Through the real Funnel address, out to the internet and back to the same PC: valid certificate, a wrong secret closed, the right one let in after 1.1 s, 3.7 Mbit/s towards the phone and 4.4 back, 300 ms round trip. With the finished build (2026-12-25, 15:31): the user connected with a Galaxy A55 without Tailscale on the phone; the PC logged a session of 39 s after Tailscale had lost the phone.

## 0.9.0: shutting out a lost phone

All phones share the web gate's secret. **Lost a phone?** in the PC's setup code window makes a new one, writes it into the gate's file (option `web-gate-file`; only a file that already holds a secret is replaced), stores it for the next setup codes, and then asks the gate itself: the new secret must get in, the old one must not.

- The gate looks at its file twice a second. A new secret cuts off the connections made with the old one. A file that is missing or damaged twice in a row lets nobody in.
- On Windows a waiting read isn't ended by a shutdown on the same side. A phone that kept its line open would have held one of the gate's 64 places, before this change too. The gate now waits with `WSAPoll` and drops such a phone.
- The phone says that the PC doesn't let it in, instead of "Check your internet connection". From outside, an old secret and a gate that doesn't run look the same, so the message names both.
- This closes only the way over the internet. Tailscale, the Wi-Fi and the PC's password are the user's to change, and the window says so.

Checked (2026-12-25): the gate's tests, also with a phone that keeps its line open; the button's logic against the real gate program (a connected phone was out after 0.5 s); the phone's message with a wrong secret through the public address. Not checked yet: the button in the finished PC program, and a real phone being shut out.
