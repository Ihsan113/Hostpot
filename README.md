# Danzku Link

**Danzku Link** is a lightweight Android app prototype for sharing one phone's internet connection with another phone using the same app on both devices.

> Current status: Android project foundation and CI build pipeline. Wi-Fi Direct pairing, QR scanning, and the internet-forwarding tunnel are not implemented yet, so this first build is a UI prototype—not a working tethering release.

## Project goals

- One APK with **Share internet (Host)** and **Receive internet (Client)** modes.
- Android 12+ (API 31+) baseline.
- No root requirement as a design goal.
- QR-based pairing so the receiver does not need to type connection details.
- Lightweight native Kotlin implementation, with no ads or analytics SDKs.

## Important technical note

Joining a Wi-Fi Direct group does not automatically share the Host phone's mobile-data connection. A later networking milestone must implement and test the forwarding path (including DNS and HTTPS traffic) and the receiver-side tunnel/proxy. Android's normal app sandbox does not grant unrestricted IP forwarding or NAT control. Device compatibility and Android-version limitations must be tested on real phones.

## Build

GitHub Actions builds a debug APK on pushes to main, pull requests, or manual workflow dispatch.

1. Open the **Actions** tab.
2. Select **Android CI**.
3. Run the workflow or open the latest successful run.
4. Download the **Danzku-Link-debug-apk** artifact.

The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Gradle 8.9, JDK 17, and Android SDK 35.

## Roadmap

- [x] Native Android project skeleton
- [x] Host/Client mode-selection UI
- [x] GitHub Actions debug APK workflow
- [ ] Wi-Fi Direct permissions, discovery, and group lifecycle
- [ ] Secure QR pairing payload and QR scanner
- [ ] Host-side forwarding service
- [ ] Client-side VPN/tunnel integration
- [ ] Real-device tests on Android 12 and Android 13+
- [ ] Release signing and optimized release APK

## Package

id.danzku.link
