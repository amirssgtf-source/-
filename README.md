# NET SAVE

NET SAVE is an Android application for sharing files and messages over a private local Wi-Fi network without requiring internet access.

## First milestone
- Phones join the same Wi-Fi access point (the Mobinnet router can operate as a LAN access point even when WAN is unavailable, if its Wi-Fi remains enabled).
- Each phone can host a local HTTP/WebSocket service.
- Nearby peers are discovered with Android Network Service Discovery (NSD).
- File sharing is permission-based.
- Message and file encryption are planned with authenticated encryption (AES-256-GCM) and secure key establishment.

## Requirements
- Android Studio
- JDK 17
- Android SDK 35
- Minimum Android version: 8.0 (API 26)

## Build
Open this repository in Android Studio and let Gradle sync. Then run the `app` configuration on an Android device connected to the same Wi-Fi network as another test device.

## Security status
This repository is the initial project scaffold. Do not use it for sensitive data until secure pairing, key verification, encrypted transfer, and security tests are implemented. Never commit passwords, private keys, or real user data.
