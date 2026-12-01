# Danzku Link

Danzku Link is a lightweight Android app for pairing two phones over Wi-Fi Direct and tunnelling the Client's traffic through the Host's mobile-data connection.

## Current development milestone: 0.3.0

This milestone adds the intended end-to-end data path:

- Host creates a Wi-Fi Direct group.
- Host starts an authenticated SOCKS5 server bound to the Wi-Fi Direct group-owner IP.
- Host shows a QR containing Wi-Fi Direct credentials, the Host relay address, a per-session SOCKS5 username/password, and a five-minute expiry.
- Client scans the QR, joins the Wi-Fi Direct group, asks Android for VPN permission, and starts a local VpnService.
- The Client VPN uses HevSocks5Tunnel (tun2socks) to send TCP and UDP-over-TCP through the Host's HevSocks5Server.
- The Client app's own traffic is excluded from the VPN so its SOCKS connection can reach the Host rather than loop back into the tunnel.

**This is an integration build, not yet a verified NetShare replacement.** It must be tested on two physical phones. Android vendor Wi-Fi Direct behavior, mobile-data routing on the Host, UDP forwarding, DNS, IPv6 and background-service lifecycle can vary. The UI reports that the tunnel started; only a real browsing/traffic test confirms end-to-end Internet forwarding.

## Platform and build

- Minimum Android: 12 (API 31)
- Compile/target SDK: 35
- Kotlin + Android native views
- JDK 17, Gradle 8.9
- QR scanner: Google Code Scanner 16.1.0 (compatible Google Play services required)
- QR generator: ZXing Core 3.5.4
- Tunnel: HevSocks5Tunnel AAR, pinned by SHA-256 in CI
- Host relay: HevSocks5Server, compiled for armv7, arm64, x86 and x86_64 using Android NDK r27d
- Package: id.danzku.link

## Build with GitHub Actions

The workflow downloads the pinned Hev tunnel AAR, verifies its SHA-256, compiles the Hev SOCKS5 server JNI library, then builds and uploads the APK.

1. Open the Actions tab.
2. Select **Android CI**.
3. Open the latest successful run.
4. Download **Danzku-Link-debug-apk**.

## Pairing flow

1. Install the same APK on both phones.
2. Turn Wi-Fi on on both phones. The Host also needs working mobile data.
3. On the Host, tap **Bagikan Internet** and grant Nearby Wi-Fi Devices (Android 13+) or Location (Android 12).
4. Wait for the Host relay status and QR to appear.
5. On the Client, tap **Terima Internet**, grant the same Wi-Fi permission, and scan the Host QR.
6. Approve Android's VPN permission prompt on the Client.
7. Wait for the Client tunnel status, then test a browser or app.

The QR contains temporary network credentials and is not encrypted. Only show it to the intended receiver. It expires after five minutes; create a fresh QR before sharing it again.

## Stop

Use the disconnect action in the app to stop local VPN/relay services and remove the Wi-Fi Direct group.

## Native notices

The app integrates HevSocks5Server and HevSocks5Tunnel, both MIT-licensed projects by hev. Copyright and MIT license text are included in the app's open-source notice asset.

## Known limitations / next tests

- End-to-end traffic must be tested on two physical devices; CI can only compile the code.
- Host outbound Internet uses Android's selected default network. If Android selects a different upstream network, test and adjust network binding.
- Some Android vendors may limit Wi-Fi Direct group ownership or concurrent mobile-data use.
- Google Code Scanner requires compatible Google Play services.
- Test TCP, UDP, DNS, IPv4, IPv6, reconnection, notification permission, and app/process lifecycle.
- The current relay is designed for one Client session at a time.

## Roadmap

- [x] Native Android project and GitHub Actions build
- [x] Wi-Fi Direct Host/Client pairing
- [x] QR pairing with five-minute expiry
- [x] Authenticated Host SOCKS5 service integration
- [x] Client VpnService + tun2socks integration
- [ ] Two-device end-to-end verification on Android 12 and 13+
- [ ] Traffic counters and connection diagnostics
- [ ] Multi-client relay management and reconnect recovery
- [ ] Signed release APK
