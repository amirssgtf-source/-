# NET SAVE

NET SAVE is an Android application for sharing files and messages over a private local Wi-Fi network without requiring internet access.

## First milestone
- Phones join the same Wi-Fi access point (the Mobinnet router can operate as a LAN access point even when WAN is unavailable, if its Wi-Fi remains enabled).
- Each phone can host a local HTTP/WebSocket service.
- Nearby peers are discovered with Android Network Service Discovery (NSD).
- File sharing is permission-based.
- Message and file encryption are planned with authenticated encryption (AES-256-GCM) and secure key establishment.

## Smart Zone (early implementation)
- A separate Smart Zone launcher entry contains the friend-radar, encrypted-vault, and network-map screens.
- The local vault encrypts files with AES-256-GCM and stores its key in Android Keystore.
- The radar and network-map screens currently contain UI prototypes. Live GPS exchange, authenticated peer presence, and real packet-route telemetry are not connected yet.
- The vault currently supports encrypting and deleting stored items. Restore/decrypt and export workflows are not yet implemented.

## Requirements
- Android Studio
- JDK 17
- Android SDK 35
- Minimum Android version: 8.0 (API 26)

## Build
Open this repository in Android Studio and let Gradle sync. Then run the `app` configuration on an Android device connected to the same Wi-Fi network as another test device.

## Security status
This repository is an early project scaffold. Do not use it for sensitive data until secure pairing, key verification, encrypted transfer, and security tests are implemented. The local vault key is device-bound; encrypted vault files will not be recoverable on another device unless an authenticated key-migration feature is added. Never commit passwords, private keys, or real user data.
