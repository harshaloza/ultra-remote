# Ultra Remote for Windows

`UltraRemote-1.5.5-x86_64.exe` is the renamed RustDesk from `rustdesk/`, built by GitHub
(`.github/workflows/build-windows.yml`) from commit `70251e9`. Checksum: `SHA256SUMS.txt`.

- Not signed, so Windows may warn about an unknown publisher.
- Runs next to RustDesk: it has its own settings, ID and password.
- Uses RustDesk's public server until you set your own under Settings > Network.
- Checked: it starts, keeps its ID and settings, connects to the server, and shows our icon, name and links.
  Not checked: a session with this build (the one before it, `a1794a7`, carried picture and files), and
  installing it.
