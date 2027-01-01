# DARK NET

DARK NET is an Android application for sharing messages and files over a private local Wi-Fi network without requiring internet access.

## Smart Zone
- Friend radar: Android location updates are shared with members of the same room through the host's local API. The UI calculates approximate distance and relative bearing from GPS coordinates.
- Live room map: shows members that have reported a location within the last 45 seconds, using a host-centred room topology.
- Encrypted vault: encrypts selected files with AES-256-GCM and stores the key in Android Keystore.

## How to use Smart Zone
1. Connect both phones to the same Wi-Fi network.
2. On the host phone, start the DARK NET host and create a room.
3. On the second phone, join that room using its room ID and invitation code.
4. Open **SMART ZONE** on both phones. Enter the same host address and room ID, and enter each phone's exact room member ID.
5. Grant location permission on both phones. The radar and map refresh approximately every six seconds.

The radar requires both devices to be in the same local room and able to reach the host. GPS does not provide a remote phone's location by itself; each phone must share its location through the room API. Indoor GPS accuracy may be poor.

## Security and privacy notes
- Location coordinates are sent to the room host over the local HTTP connection. This implementation does not yet encrypt location presence end-to-end. Use only a trusted local network and share room invitation codes privately.
- The vault currently supports encryption and deletion. Decryption/export and authenticated cross-device vault migration are not implemented.
- The host's room and presence state are in memory and are lost when the host service stops.
- This is an early implementation and has not yet been built or tested on physical devices. Do not treat it as a security-audited product.

## Requirements
- Android Studio
- JDK 17
- Android SDK 35
- Minimum Android version: 8.0 (API 26)

## Build
Open the project in Android Studio, allow Gradle sync, and run the `app` configuration on an Android device.
## App navigation
The main app is organized into five bottom-navigation sections:
- Home: network status and Smart Zone shortcuts.
- Connection: local host controls, room creation and joining.
- Chat: encrypted room messages and file sharing.
- Profile: display name, short bio and member identifier.
- Settings: selectable visual themes (Minimal, Cyberpunk, Military, Space and Dark Net) and compact layout preference.

Profile and settings preferences are stored locally on the device.
