# ENCRYNX – Secure Bluetooth-Based Offline Messaging (Android prototype)

This Android Studio project is written in Java. It implements the design in the CA2 progress report: direct Phone A ↔ Phone B text messaging over Bluetooth, with no Internet or cellular connection needed, plus local SQLite storage and cryptographic protection of messages.

It has **two transports**:

1. **Direct mode**: Bluetooth Classic (RFCOMM) between two paired phones. This is the report's core prototype.
2. **Mesh mode**: a Bluetooth Low Energy mesh where messages hop through nearby phones (up to 7 hops), with a public room and end-to-end encrypted direct messages. The mesh has its own packet format and cryptography (see "Mesh mode" below).

## Download the app

A signed, ready-to-install build is in [`apk/ENCRYNX.apk`](apk/ENCRYNX.apk) (Android 8.0+, version **0.3.0 — Phase 1**). Open it on the phone and allow **Install unknown apps**. Because the app is not from the Play Store, Play Protect may ask to scan it: tap **Scan app** (or **More details → Install anyway**).

If an older ENCRYNX test build is installed, uninstall it first, because the new build is signed with a different key.

**Windows laptop?** The Windows version lives in its own repo, [ENCRYNX-laptop](https://github.com/abhinavrenjithg-sys/ENCRYNX-laptop). It chats with the phone app over Bluetooth, and with other laptops.

![ENCRYNX home screen](docs/screenshot-home.png)

## New in Phase 1 (version 0.3.0)

- **Encrypted photos and voice notes** in direct Bluetooth chats (photos resized and stripped of location data; voice notes up to 60 s; stored encrypted on the phone).
- **Group chats** over the mesh, up to 8 people, each member getting their own end-to-end encrypted copy.
- **Rooms with a 4-digit code:** *Create room* or *Join room* under Chat with a person. Anyone nearby with the code can join, so use direct or group chats for private messages.
- **Invite links:** *Connect with QR code → Share invite link*. People added from a link start as not verified until you compare fingerprints.
- **Notifications** for new messages (text hidden on the lock screen).
- **Battery saver** for the mesh when the app is idle in the background.

Details of every change are in [PHASE1.md](PHASE1.md).

## Quick start: chat with a person (no pairing)

1. Install the app on both phones and open it. Allow the Bluetooth permissions.
2. On both phones, tap **Chat with a person**. Nearby ENCRYNX phones appear automatically.
3. Tap the other person's name to open an end-to-end encrypted chat.

### Connect with QR code

1. On both phones, tap **Connect with QR code**. Each phone shows its own QR code.
2. On one phone, tap **Scan the other phone's QR** and point the camera at the other screen.
3. The chat opens straight away. The scanned person is saved as **verified ✓**, because scanning in person checks their identity key directly (the same idea as comparing fingerprints).

A QR code contains only public information: the device ID, the name and two public keys. The scanner rejects any QR code whose device ID does not match its key.

## Requirements

- Android Studio (Koala or newer) with **JDK 17** (bundled with Android Studio)
- Android SDK Platform **34**
- **Two physical Android phones** running Android 8.0 (API 26) or newer. Emulators do not support Bluetooth.

## Build and install

1. In Android Studio, choose **File → Open** and select the `ENCRYNX` folder. Let Gradle sync finish. The first sync downloads Gradle 8.7 and AGP 8.5.2.
2. On both phones, turn on **Developer options → USB debugging**.
3. Connect one phone and click **Run ▶**. Then connect the second phone and run the app again.
   From the command line, run `./gradlew installDebug` instead. To run the security unit tests, use `./gradlew test`.

## Demo: two-phone message exchange (milestone M4)

| Step | Phone A | Phone B |
|---|---|---|
| 1 | Open ENCRYNX and allow the Bluetooth permissions | Same |
| 2 | — | Tap **Make this phone discoverable** and accept the prompt |
| 3 | Tap **Discover devices**, wait for Phone B, select it, then tap **Connect** | — |
| 4 | If a pairing dialog appears, accept it | Accept the pairing dialog |
| 5 | The chat opens once the secure handshake succeeds | Tap **Open chat** on Home |
| 6 | Send a message. Its status changes from *Sent* → *Delivered* → *Read* | The message appears |
| 7 | On both phones, open **⋮ → Security & identity**. Check that each phone shows the other's fingerprint, then tap **mark verified** | Same |

Tap any message to open **Message Details**. It shows the ID, sender, receiver, timestamp, sequence number, delivery state and security verification result.

## Demo: BLE mesh (3+ phones recommended)

1. On every phone, open ENCRYNX and tap **Mesh network (BLE, multi-hop)**. The mesh starts automatically. No pairing is needed.
2. Within about 20 seconds, each phone lists the others under **Peers on the mesh**, with hop counts ("direct", "2 hops", …).
3. Tap **Open public room** and send a message. Every phone on the mesh receives it.
4. Tap a peer to open an **end-to-end encrypted direct chat**. Statuses go Sent → Delivered → Read.
5. **Multi-hop test:** place Phone A and Phone C out of each other's range (for example, different rooms) with Phone B in between. A ↔ C messages then show "2 hops".

## Mesh mode: how it works

| Piece | Implementation (package `mesh/`) |
|---|---|
| Transport | Every phone is both a BLE GATT **peripheral** (advertises the ENCRYNX service UUID; others write packets and subscribe to notifications) and a **central** (scans and connects to up to 6 phones). `BleMeshService` |
| Packet format | Compact binary: version, type, TTL, timestamp, 8-byte packet ID, sender ID, recipient ID (or broadcast), payload, ECDSA signature. `MeshPacket` |
| Fragmentation | Packets are split to the negotiated BLE MTU (down to the 23-byte minimum) and reassembled per link. `Fragmenter` |
| Routing | Controlled flood: each phone relays each packet once to all other links while TTL > 1. Duplicate packet IDs are suppressed, which also prevents loops. `MeshRouter` |
| Authenticity | Every packet is signed by the origin's Android Keystore identity key. The signature excludes the TTL, so relays can decrement it but cannot change anything else. Only packets whose signature has been verified are relayed. Packets with invalid signatures are dropped and logged. |
| Peer discovery | Signed ANNOUNCE packets every 20 s carry the name, identity key and mesh encryption key. The Device ID must equal SHA-256(identity key). |
| DM privacy | End-to-end encryption to the recipient's mesh key: ephemeral ECDH P-256 → HKDF-SHA256 → AES-256-GCM, with the packet header bound as associated data. Relaying phones carry only ciphertext. `MeshCrypto` |
| Replay protection | Packets older than 15 minutes or more than 5 minutes in the future are rejected. Packet IDs are remembered for 20 minutes, which is longer than that window. Message IDs are unique in SQLite. |
| Public room | **Signed but not encrypted.** The UI states this plainly. |
| Storage | Same SQLite schema. `Message.transport` (`DIRECT`/`MESH`) and `Message.hop_count` were added in DB version 2 (with a migration). Public-room messages are addressed to the pseudo-device `FFFFFFFFFFFFFFFF`. |

**Forward secrecy:** mesh DMs use a one-shot ECIES-style construction with P-256 and AES-GCM. A new ephemeral key is used per message, but the recipient's static mesh key is long-lived, so mesh DMs **do not have full forward secrecy**. A compromised mesh key would expose past DMs. Direct (RFCOMM) mode *does* use fresh keys per connection. A Noise-based handshake is a sensible future upgrade.

## How the code maps to the report

| Report section | Where it lives |
|---|---|
| §4 Android UI (5 screens, §6 wireframes) | `ui/MainActivity` (Home), `DeviceDiscoveryActivity`, `ChatActivity`, `MessageDetailsActivity`, `SecurityActivity` |
| §4 Application / Message Manager + Bluetooth Communication Layer | `bluetooth/BluetoothChatService` (Bluetooth Classic **RFCOMM**, listen/connect/handshake/read threads) |
| §4 Security Layer | `security/SecureSession`, `IdentityCrypto`, `LedgerHasher` |
| §4 Android Keystore | `security/IdentityManager` (EC P-256 identity key), `security/LocalVault` (AES-256-GCM storage key) |
| §7 SQLite database | `data/EncrynxDatabase` (schema), `data/EncrynxRepository` (all queries and transactions) |
| §5.3 Failure handling | Permission denial with retry or app settings, empty scan state with rescan, connection failure with retry, rejected tampered/replayed frames, save failures reported to the user |

## Security design (as implemented)

1. **Device identity.** Each phone generates an EC P-256 signing key inside the Android Keystore. The private key is never exported, displayed or stored in SQLite. The Device ID is the first 64 bits of SHA-256(public key), so an ID cannot be claimed without the matching key.
2. **Handshake.** Each side sends `HELLO {device id, name, identity public key, fresh ephemeral ECDH key, signature}`. The receiving side checks that the ID matches the key and that the signature covers the ephemeral key. If either check fails, the connection is rejected and the event is logged.
3. **Session keys.** ECDH P-256 runs between the ephemeral keys, then HKDF-SHA256 derives a separate AES-256 key for each direction. New keys are created on every connection.
4. **Confidentiality and integrity.** Every frame after the handshake is AES-256-GCM encrypted with a random 96-bit nonce. The sender ID, receiver ID and sequence number are bound into the frame as associated data.
5. **Replay protection.** Sequence numbers must strictly increase in each direction. Replayed, reordered and tampered frames are rejected and written to `SecurityLog`; their contents are never displayed.
6. **Honest delivery status.** *Sent* means only that the frame was written to the Bluetooth link. *Delivered* and *Read* are set only when an authenticated acknowledgement arrives from the peer (report §7.4).
7. **Encryption at rest.** Message text is stored in `Message.ciphertext` and `Message.nonce`, encrypted with a Keystore AES-GCM key. The message ID is bound to the ciphertext as associated data.
8. **Tamper-evident ledger.** Message and security events are appended to `LedgerEntry` as a hash chain that contains digests only, never plaintext. The **Verify ledger integrity** button recomputes the whole chain.
9. **Peer verification.** The user compares fingerprints on both phones and marks the peer as verified. The verification is tied to that peer's fingerprint, so a different key never shows as verified.

Only established platform cryptography is used (ECDSA, ECDH, HKDF/HMAC-SHA256, AES-GCM). There are no custom algorithms.

## Deviations from the report's illustrative design

- **`LedgerEntry.subject_digest`** is an added column. It stores the SHA-256 digest of the event each entry records, so that verification can recompute each entry's hash (report §7 allows this kind of adjustment).
- **Peer "verified" flags** are kept in private SharedPreferences rather than a new table, so the §7.3 schema stays unchanged.
- **`minSdk 26`** (Android 8.0) is required for `java.util.Base64` and reliable Keystore EC/AES support.

## Release signing

`app/build.gradle` signs release builds with the key described in `keystore.properties` (project root). The key file (`*.jks`) and `keystore.properties` are kept out of git on purpose. Without them, release builds are simply unsigned.

## Tests

- `./gradlew test` runs **59 JVM unit tests** (Phase 1 added `MediaTransferTest` 8, `Phase1MeshTest` 12 and `Phase1RoomLinkTest` 7). `QrIdentityTest` (4 tests) covers QR encode/decode, size limits, and rejection of forged or foreign QR codes. `MeshCoreTest` (13 tests) covers packet encode/decode, signatures surviving relays but breaking on tampering or redirection, fragmentation at the minimum MTU (including out-of-order and duplicate chunks), duplicate/stale/future/own-packet routing verdicts, TTL relay rules, DM encryption that relays cannot decrypt, and ciphertext bound to its header. `SecurityModuleTest` (15 tests) covers the round trip in both directions, tamper rejection, altered-sequence rejection, replay and reordering rejection, reflection rejection, an eavesdropper being unable to decrypt, handshake signature binding, ID/fingerprint derivation, ledger tamper detection and timestamps.
- Bluetooth, Keystore and SQLite behaviour must be tested on **two real phones**. Record each run in a table like this:

| # | Test | Expected | Result | Notes |
|---|---|---|---|---|
| T1 | Install on both phones | App opens; Home shows the Device ID | | |
| T2 | Deny permission, then retry | An explanation appears and the retry/settings path works | | |
| T3 | Discovery | Phone B is listed (paired or nearby) | | |
| T4 | Connect + handshake | Chat opens; *HANDSHAKE — OK* appears in the security events | | |
| T5 | Send A→B and B→A | Text appears; status reaches Delivered, then Read | | |
| T6 | Fingerprint comparison | Each phone shows the other's fingerprint exactly | | |
| T7 | Turn off Bluetooth mid-chat | "Connection lost"; the chat becomes read-only history | | |
| T8 | Ledger verification | "Intact · N entries" | | |
| T9 | Mesh: start on 2 phones | Each lists the other as "direct" within about 20 s | | |
| T10 | Mesh: public room | Message appears on all phones | | |
| T11 | Mesh: encrypted DM | Delivered, then Read; Message Details says end-to-end encrypted | | |
| T12 | Mesh: 3 phones, A and C out of range | A ↔ C works and shows "2 hops" | | |

## Known limitations (prototype)

- The connection lives in the app process. If Android kills the app in the background, the link drops. A foreground service would fix this.
- Direct mode supports one peer at a time. Mesh mode supports many peers, but each phone keeps at most 6 outgoing BLE connections.
- The mesh is not optimised for battery: it scans continuously while running.
- Mesh DMs lack full forward secrecy (see "Forward secrecy" under Mesh mode).
- Messages cannot be queued while disconnected.
- The protocol and implementation have not had an independent security review or a full penetration test (see report §1.5).

## Documentation

- [Software Requirements Specification (IEEE format)](docs/SRS.md)
- [Test report and bug sheet](docs/TEST_REPORT.md)
- [Security policy](SECURITY.md)

## License

ENCRYNX is released under the [MIT License](LICENSE).

It uses third-party libraries under their own licenses: ZXing (`com.google.zxing:core`, `com.journeyapps:zxing-android-embedded`) under the Apache License 2.0, and AndroidX Core under the Apache License 2.0.
