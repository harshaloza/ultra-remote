# Ultra Remote user guide

[Back to the README](../README.md)

During a session, open the choices with the **floating button**, or with **More** for the full session menu.

## Touch and trackpad

Choose under **Input** on the floating button.

| | Trackpad | Touch |
| :--- | :--- | :--- |
| Move the arrow | Slide one finger | It goes where you touch |
| Click | Tap anywhere | Tap the spot |
| Right click | Tap with two fingers | Hold the spot, or tap with two fingers |
| Drag | Hold, then slide | Slide one finger |
| Scroll | Slide two fingers | Slide two fingers |
| Zoom | Pinch | Pinch |

Set the arrow speed, scroll speed and scroll direction under **Input > Speed** or in the app's settings.

## Real keyboard and mouse

Connect a keyboard or mouse to the phone by Bluetooth or USB. It works as soon as the PC's picture is in front.

- Keys are sent by their place on the keyboard, so the PC's own keyboard language decides what they type.
- Volume, Back and some combinations that Android uses itself, such as with the Win key, stay with the phone. Use **Shortcuts** for those.
- When the picture is enlarged, move the mouse to an edge to see more.

## Blue arrow and glowing border

While you are connected, the PC's mouse pointer turns into a blue arrow and a blue border pulses around its screen. The border also shows at the edge of the picture on your phone; the blue arrow doesn't. The usual pointer comes back when you disconnect.

- **Border, on the phone:** session menu > **Show / Hide the glowing border**, or the app's settings.
- **Arrow on both sides:** session menu > **Show the arrow on both sides / only on this phone**, the floating button's **Input > PC arrow**, or the app's settings. When it is off, the PC shows no pointer at all while you are connected, also for someone sitting there. It comes back when you disconnect.
- **Border, on the PC:** **Settings > General > Show a glowing border while connected**. When it is off there, the phone can't switch it on.

## Floating button

Tap it to open the half circle and tap a choice, or hold it and slide to one. Drag it to move it. If you prefer a bar with buttons, choose **More > Buttons > Bar**.

## Windows shortcuts

**Input > Shortcuts** opens a panel with copy, paste, undo, switching windows, showing the desktop and more.

Lock, restart, Task Manager and Ctrl+Alt+Del are in the session menu. Task Manager and Ctrl+Alt+Del need Ultra Remote to be installed on the PC. After locking or restarting a PC where it is only started, someone has to sign in there.

## Files

**Files** shows the PC's folders. Save a file or folder to the phone, or send some to the open folder. If the connection breaks, the copy can go on where it stopped, as long as the app keeps running.

## Copy and paste

Copy text or a picture on one device, then paste it on the other. Switch this off in the app's settings under **Share what you copy**.

## Sound and voice call

The PC's sound plays on the phone. On mobile data it starts muted, to keep the picture smooth.

**Actions > Call** rings at the PC, and someone there has to accept. It needs Android 10 or later on the phone.

## Chat

**Chat** opens a conversation with the person at the PC. While you are in another app, a notification shows new messages.

## Command line

**Input > Command** opens PowerShell on the PC without using its screen. It has the rights of the user signed in there. Pasting several lines asks first, because each may run right away. The command line ends with the session.

## Screenshots and recording

**Actions > Screenshot** and **Actions > Record** save to the phone. Recordings include the PC's sound unless it is off, but not what is said in a call.

## Privacy screen

**Actions > Privacy** covers the PC's screens and blocks its keyboard and mouse while you go on working. It needs Windows 10 version 2004 or later. Someone at the PC can end it with **Ctrl + P**. If the connection is lost, the screen may become visible.

## Your PCs

PCs you have connected to are listed on the start screen. Open a PC's menu to rename it, add it to the home screen or set up waking. The star keeps it at the top. If you remove a PC by mistake, tap **Undo** in the message that appears.

**Waking** needs a PC that sleeps, is connected to the router by cable and allows Wake-on-LAN. The phone has to be in the same network.

## Sign-in protection

- **Two-factor code:** switch it on in the PC program under **Settings > Security**. The app then asks for a code from your authenticator app.
- **Fingerprint:** tick **Save, locked with my fingerprint** when connecting. Use this with a permanent password, because the one-time password changes.

## Lost connections

The app keeps the last picture on screen and connects again by itself. A session also goes on for up to 10 minutes while you use other apps.

## Updates

The app looks for a newer version on our GitHub page when you open it. If there is one, the start screen shows it: tap **Update**. The first time, Android may ask you to allow Ultra Remote to install apps, or to confirm. Your PCs and settings stay.

You can also check under **Settings > About**, or switch the looking off there. The PC program is still updated by hand.

## Your own server

Ultra Remote only works with your own server; nothing is filled in.

1. Run the open-source server programs [`hbbs` and `hbbr`](https://github.com/rustdesk/rustdesk-server) on a computer that both devices can reach, for example through a private network such as Tailscale.
2. On the PC, open **Settings > Network** and enter the server's address and public key.
3. Set up each phone with a code: on the PC, click the code symbol beside the ID. In the app, tap **Scan the code**, or the code symbol in the ID field. The app then knows your server and connects without a password. A code lets one phone in once and runs out after two minutes; only show it to people you trust. The PC's window closes when the phone is in. To use a screenshot or photo of the code instead of the camera, tap **Use a picture**. Your PC's password is never in it, so you type that the next time. If the PC is set to accept every connection by a click, the code only holds the server and the ID. You can also type the address and key in the app under **Settings**. Without the key the app and the PC program refuse to connect.

**Without Tailscale on the phone:** the optional [web gate](../web-gate/README.md) gives your server a guarded address on the internet. The setup code then holds that too, and the app uses it only when it can't reach the server directly. It is slower than a direct connection.

Never share the server's private key (`id_ed25519`).
