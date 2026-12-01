# Danzku Link

**Danzku Link** is a lightweight Android app prototype for pairing two phones over Wi-Fi Direct.

## Current status: 0.2.0

Implemented in this milestone:
- One APK with Host and Client actions.
- Wi-Fi Direct group creation on the Host.
- Host reads the generated group SSID and passphrase from Android.
- QR pairing payload with app/version validation and a five-minute expiry.
- QR generation with ZXing and QR scanning through Google Code Scanner.
- Client joins the Wi-Fi Direct group using the QR-provided SSID and passphrase.
- Runtime permission handling for Android 12 and Android 13+.
- GitHub Actions debug APK workflow.

**Important:** This milestone establishes local Wi-Fi Direct pairing only. It does NOT yet forward the Host's mobile-data connection to the Client. After pairing, the Client can be connected to the local Wi-Fi Direct group while internet access remains unavailable. Do not treat this as a finished NetShare replacement yet.

## Platform and build

- Minimum Android: 12 (API 31)
- Compile/target SDK: 35
- Kotlin + Android native views
- JDK 17, Gradle 8.9
- QR generator: ZXing Core 3.5.4
- QR scanner: Google Code Scanner 16.1.0 (requires compatible Google Play services and downloads its scanner module when needed)
- Package: id.danzku.link

GitHub Actions builds a debug APK on pushes to main, pull requests, or manual workflow dispatch.

1. Open the Actions tab.
2. Select **Android CI**.
3. Open the latest successful run.
4. Download **Danzku-Link-debug-apk**.

## Test checklist

- [ ] Install the same APK on two Android 12+ phones.
- [ ] Turn Wi-Fi on on both phones.
- [ ] On Host, tap **Bagikan Internet** and allow Nearby Wi-Fi Devices (Android 13+) or Location (Android 12).
- [ ] Wait for the QR code to appear.
- [ ] On Client, tap **Terima Internet**, scan the QR, and allow the permission.
- [ ] Confirm the system reports a Wi-Fi Direct connection on both devices.
- [ ] Confirm disconnect removes the group.

Wi-Fi Direct availability and behavior vary by device vendor. The app must be tested on real hardware.

## Technical limitation and next milestone

A Wi-Fi Direct group is a local link, not an internet-sharing mechanism. Android's ordinary app sandbox cannot simply enable kernel IP forwarding/NAT. The next milestone needs a user-space forwarding design, including a host-side proxy/server and a receiver-side VPN/tunnel or explicit proxy setup. TCP, UDP, DNS, IPv4/IPv6, lifecycle, battery use, and Android vendor compatibility all need testing.

## Roadmap

- [x] Native Android project skeleton
- [x] Host/Client mode-selection UI
- [x] GitHub Actions debug APK workflow
- [x] Wi-Fi Direct Host group creation
- [x] QR pairing payload and Client join request
- [ ] Validate real-device QR pairing on Android 12 and Android 13+
- [ ] Host-side traffic forwarding
- [ ] Client-side VPN/tunnel integration
- [ ] TCP/UDP/DNS/IPv6 handling and reconnect behavior
- [ ] Release signing and optimized release APK
