# DNS Shield

A deliberately tiny DNS-only VPN for Android.

- **Only DNS goes through the tunnel.** The VPN interface has a single /32 route to the
  resolver address (10.111.222.1/32), so every other packet on the phone keeps using the
  normal network. Nothing is slowed down.
- **DNS is answered over HTTPS (DoH, RFC 8484).** Each UDP:53 query read from the tun is
  sent as an HTTPS POST to the address you set, and the answer is written back. Default:
  `https://dns.nextdns.io/ba6bf7`.
- **One screen behind a password.** DoH address + Save, a big Start/Stop switch, and a list of
  installed apps with a switch to exclude each one (`addDisallowedApplication` before `establish`).
  The password is asked for on opening the app, on stopping the VPN, on changing the DoH address and
  on flipping any exclusion switch; starting the VPN does not ask. It is stored as a PBKDF2-HMAC-SHA256
  hash with a random salt, never in plain text.
- **Honest.** Foreground service with a notification, restart on boot if it was on, plain
  status on screen (Running / Stopped / Failed and why). A query that cannot be answered
  gets SERVFAIL at once instead of hanging.

No native code, no tunnel library, no SOCKS. Plain Kotlin: `VpnService`, `HttpsURLConnection`.

## Build

GitHub Actions builds a signed release APK on every push to `main` and attaches it to a
release. Download: `.../releases/latest/download/DNS-Shield.apk`.

Locally: `gradle assembleRelease` (JDK 17, Android SDK 35).

## Files

- `DnsVpnService.kt` — the VPN: tun setup, packet loop, notification, status.
- `DnsPacket.kt` — IPv4/UDP parse and reply, checksums, SERVFAIL.
- `DohResolver.kt` — one DoH POST per query.
- `MainActivity.kt` — the single screen.
- `Prefs.kt` — DoH URL, on/off, excluded apps, last status, password salt and hash.
- `PasswordStore.kt` — PBKDF2 with a random salt; the password is never stored.
- `BootReceiver.kt` — start again after reboot if it was on.
