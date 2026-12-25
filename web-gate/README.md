# Web gate

Lets the phone app reach your own server from any network, **without Tailscale on the phone**. It is optional.

```text
phone ── TLS, port 443 ──> Tailscale Funnel ──> web gate (this PC only) ──> your ID server and relay
```

**Why it is needed.** The ID server accepts some requests without checking a key, and the relay checks one only if told to. So neither may be open to the internet. The gate listens on `127.0.0.1` only, and connects a caller to them only after a 256-bit secret. It closes everything else without an answer. The secret is in the PC's setup code, so scanning the code is all a phone needs.

The gate is one more door, not a replacement: the PC's password, two-factor codes and the end-to-end encryption work as before. It can't read a session.

## Set up (Windows)

1. Download `ultraremote-web-gate.exe` from the [latest release](https://github.com/harshaloza/ultra-remote/releases/latest), or build it with `cargo build --release`. Put it in a folder beside your server programs.
2. Run it: `ultraremote-web-gate --server <this PC's Tailscale address>`. The first run makes `web-gate.secret` in the current folder. Keep that file private. The gate has to keep running, so let Windows Task Scheduler start it when you sign in.
3. Allow HTTPS certificates and Funnel in your Tailscale account. The names of your PC and of your Tailscale network then become public, in the public list of certificates.
4. Open the address: `tailscale funnel --bg --tls-terminated-tcp=443 tcp://127.0.0.1:21120`
5. Tell the PC program, as administrator: `UltraRemote.exe --option web-address <pc>.<network>.ts.net` and `UltraRemote.exe --option web-gate-secret <the secret>`
6. Show a new setup code on the PC and scan it.

**To close it again:** `tailscale funnel --tls-terminated-tcp=443 off`. To shut out every phone but keep the address, stop the gate, delete `web-gate.secret`, start it again, and repeat steps 5 and 6.
