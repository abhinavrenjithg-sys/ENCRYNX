# Software Requirements Specification

## ENCRYNX – A Secure Bluetooth-Based Offline Messaging System

| | |
|---|---|
| **Version** | 1.0 |
| **Date** | 30 November 2026 |
| **Course** | CAP205 – CA2 Project |
| **Team** | Rishabh, Abhinav R, Joel, Vaishnavi, Yash |
| **Format** | IEEE Std 830-1998 / ISO/IEC/IEEE 29148 layout |

### Revision history

| Version | Date | Description |
|---|---|---|
| 0.1 | 04 Nov 2026 | Project plan and initial scope (CA2 progress report) |
| 1.0 | 30 Nov 2026 | Full SRS covering direct mode, BLE mesh and QR connect |

---

## 1. Introduction

### 1.1 Purpose
This document specifies the requirements for ENCRYNX, an Android application that lets nearby phones exchange end-to-end encrypted text messages over Bluetooth without the Internet or a mobile network. It is written for the project team, the course evaluators and anyone who builds, tests or extends the app.

### 1.2 Document conventions
- Requirements use **"shall"** for mandatory behaviour and **"should"** for desirable behaviour.
- Functional requirements are numbered **FR-x.y** (feature x, requirement y). Non-functional requirements are numbered **NFR-n**.
- Priority is **High** (needed for the core demo), **Medium** (part of this release) or **Low** (nice to have).

### 1.3 Intended audience and reading suggestions
- **Evaluators:** read Sections 1–2 for scope, then Section 4 (features) and Appendix C (traceability).
- **Developers:** read Sections 3–6.
- **Testers:** read Section 4 together with `docs/TEST_REPORT.md`.

### 1.4 Product scope
ENCRYNX demonstrates secure device-to-device messaging for situations where network infrastructure is missing, overloaded or not trusted. Examples include disaster relief, remote treks, crowded events and privacy-sensitive conversations. The product offers:

1. **Direct mode:** two paired phones connected by Bluetooth Classic (RFCOMM).
2. **Mesh mode:** phones find each other over Bluetooth Low Energy (BLE), with no pairing, and relay messages for each other for up to 7 hops.
3. **QR connect:** scanning another phone's QR code connects to it and verifies its identity in one step.

**Out of scope for this release:** production security certification, cloud or Internet messaging, group chats, file or media transfer, iOS, and large-scale deployment.

### 1.5 Definitions, acronyms and abbreviations

| Term | Meaning |
|---|---|
| AES-256-GCM | AES block cipher with a 256-bit key in Galois/Counter Mode; provides encryption plus an authentication tag |
| BLE | Bluetooth Low Energy |
| ECDH | Elliptic-Curve Diffie–Hellman key agreement (curve P-256) |
| ECDSA | Elliptic-Curve Digital Signature Algorithm (P-256, SHA-256) |
| Fingerprint | Short hash of a public key that users compare to verify identity |
| GATT | Generic Attribute Profile, the BLE data-exchange protocol |
| HKDF | HMAC-based key derivation function (RFC 5869) |
| Hop | One transmission between two neighbouring phones |
| Keystore | Android Keystore, which holds private keys in protected (often hardware-backed) storage |
| Ledger | Append-only, hash-linked table of event digests that makes tampering detectable |
| Mesh | Network in which phones relay packets for each other |
| RFCOMM | Bluetooth Classic serial-port protocol used for the direct link |
| TTL | Time-to-live: the number of hops a mesh packet may still travel |

### 1.6 References
1. IEEE Std 830-1998, *Recommended Practice for Software Requirements Specifications*.
2. ISO/IEC/IEEE 29148:2018, *Requirements engineering*.
3. ENCRYNX Academic Project Progress Report (CA2), November 2026.
4. RFC 5869, *HMAC-based Extract-and-Expand Key Derivation Function (HKDF)*.
5. NIST SP 800-38D, *Galois/Counter Mode (GCM)*.
6. Android Developers documentation: Bluetooth, Bluetooth Low Energy and Android Keystore.

---

## 2. Overall Description

### 2.1 Product perspective
ENCRYNX is a self-contained mobile application with **no backend server**. Every phone runs the same layers:

```
Android UI  →  Message manager  →  Security layer  →  Bluetooth layer (RFCOMM / BLE mesh)
                     ↕                    ↕
              SQLite database      Android Keystore
```

The phones communicate only with each other over Bluetooth. Each phone keeps its own encrypted records.

### 2.2 Product functions
- Create and protect a per-phone cryptographic identity.
- Discover nearby phones (Bluetooth Classic scan, or BLE mesh discovery).
- Connect, authenticate the peer and derive session keys.
- Send and receive encrypted text messages with Sent → Delivered → Read status.
- Relay mesh packets for other phones.
- Connect to and verify a peer with a QR code.
- Show message details, security events, fingerprints and ledger integrity.

### 2.3 User classes and characteristics

| User class | Description |
|---|---|
| General user | Sends and receives messages. Needs no technical knowledge. |
| Security-aware user | Compares fingerprints, verifies peers and reads the security log. |
| Evaluator / tester | Installs the APK on test phones and runs the test plan. |

### 2.4 Operating environment
- Android 8.0 (API 26) or newer; target SDK 34.
- Bluetooth Classic and Bluetooth Low Energy hardware. A camera is optional and used only for QR scanning.
- No Internet, SIM card or user account is required.

### 2.5 Design and implementation constraints
- Written in **Java** with Android XML layouts, built with Android Studio and Gradle.
- Only **established cryptographic algorithms** from the platform (JCA and Android Keystore). No custom cryptography.
- Private keys shall never be exported, displayed or stored in the database.
- Third-party libraries are limited to ZXing (QR codes) and AndroidX Core, both under the Apache 2.0 licence.

### 2.6 User documentation
- `README.md`: installation, demo steps and design overview.
- In-app hints on each screen (empty states, permission explanations, security banners).

### 2.7 Assumptions and dependencies
- Users keep Bluetooth turned on and grant the Bluetooth (and, on Android 11 or older, location) permissions.
- Phones in a conversation are within Bluetooth range, directly or through relaying phones.
- Phone clocks are roughly correct, within 5 minutes, for the mesh freshness check.

---

## 3. External Interface Requirements

### 3.1 User interfaces

| Screen | Purpose |
|---|---|
| Home | Phone name, Device ID, Bluetooth and connection status; tiles for **Chat with a person** and **Connect with QR code**; options list |
| Chat with a person | Nearby people (mesh) and previous chats; one tap opens a chat |
| Connect with QR code | Shows this phone's QR code and scans another phone's |
| Device Discovery | Bluetooth scan, device list, Connect (direct mode) |
| Chat | Conversation, input box, Send; connection and delivery indicators |
| Mesh Network | Mesh status, links, peers and hop counts; public room |
| Message Details | Message ID, sender, receiver, time, transport, hops, delivery state, security result |
| Security & Identity | Device ID, fingerprint, peer verification, ledger check, security events |

### 3.2 Hardware interfaces
- Bluetooth Classic radio (RFCOMM sockets) and Bluetooth LE radio (advertising, scanning, GATT server and client).
- Camera, used only on the QR scanning screen.
- Android Keystore, hardware-backed where the phone supports it.

### 3.3 Software interfaces
- Android Bluetooth, BLE and Keystore APIs; SQLite through `SQLiteOpenHelper`.
- ZXing for generating and scanning QR codes.

### 3.4 Communication interfaces

| Interface | Specification |
|---|---|
| Direct link | RFCOMM service UUID `7f3c2a10-5b8e-4c1d-9a6f-e3b2c1d0a9f8`; frames are a 4-byte length followed by UTF-8 JSON; 64 KB maximum frame size |
| Mesh service | BLE service UUID `5c1b9e0a-7d2f-4e8b-a3c6-0f9d8e7b6a51`; packet characteristic `5c1b9e0b-7d2f-4e8b-a3c6-0f9d8e7b6a51` (write + notify) |
| Mesh packet | Binary: version, type, TTL, timestamp, 8-byte packet ID, sender ID, recipient ID, payload, ECDSA signature |
| Fragmentation | Packets split to the negotiated MTU (517 requested; 23 minimum) with a 4-byte chunk header |
| QR payload | `ENCRYNX1 \| deviceId \| name \| identity key \| mesh key` (Base64url fields) |

---

## 4. System Features

### 4.1 Setup and permissions
**Description:** On first launch the app creates the phone's identity and asks for Bluetooth access. **Priority:** High.

| ID | Requirement |
|---|---|
| FR-1.1 | The system shall generate an EC P-256 identity key pair inside the Android Keystore on first launch. |
| FR-1.2 | The system shall derive the Device ID as the first 64 bits of SHA-256 of the identity public key. |
| FR-1.3 | The system shall request the Bluetooth permissions needed for the phone's Android version. |
| FR-1.4 | If a permission is denied, the system shall explain why it is needed and offer a retry or a link to app settings. |
| FR-1.5 | If Bluetooth is off, the system shall ask the user to turn it on. |

### 4.2 Direct mode: discovery and connection
**Description:** Pairs two phones over Bluetooth Classic. **Priority:** High.

| ID | Requirement |
|---|---|
| FR-2.1 | The system shall list paired and newly discovered nearby devices. |
| FR-2.2 | The system shall show an empty state with a rescan action when no device is found. |
| FR-2.3 | The system shall let the user make the phone discoverable for 120 seconds. |
| FR-2.4 | The system shall listen for incoming connections while the app is open. |
| FR-2.5 | If a connection fails, the system shall show the error and allow a retry or a different device. |

### 4.3 Secure handshake and session
**Description:** Authenticates the peer and sets up encryption keys for each connection. **Priority:** High.

| ID | Requirement |
|---|---|
| FR-3.1 | Each side shall send a HELLO containing its Device ID, name, identity key, a fresh ephemeral ECDH key and an ECDSA signature over the ephemeral key. |
| FR-3.2 | The system shall reject the connection if the Device ID does not match the identity key or the signature is invalid, and log the event. |
| FR-3.3 | The system shall derive separate AES-256 keys for each direction with ECDH followed by HKDF-SHA256. |
| FR-3.4 | The system shall reject a peer that presents this phone's own identity. |

### 4.4 Messaging and delivery status
**Description:** Sending, receiving and tracking text messages. **Priority:** High.

| ID | Requirement |
|---|---|
| FR-4.1 | The system shall save an outgoing message, encrypted, before sending it, with status *Pending*. |
| FR-4.2 | The system shall encrypt each frame with AES-256-GCM, binding sender ID, receiver ID and sequence number as associated data. |
| FR-4.3 | The system shall reject frames whose sequence number is not newer than the last accepted one (replay protection). |
| FR-4.4 | The system shall reject frames whose authentication tag fails, and shall never display their content. |
| FR-4.5 | The system shall mark a message *Delivered* or *Read* only after an authenticated acknowledgement from the receiver. |
| FR-4.6 | The system shall limit messages to 2,000 characters in direct mode and 1,000 characters in mesh mode. |
| FR-4.7 | If a message cannot be saved, the system shall tell the user and shall not send it. |

### 4.5 Mesh mode
**Description:** Pairing-free, multi-hop messaging over BLE. **Priority:** Medium.

| ID | Requirement |
|---|---|
| FR-5.1 | The system shall advertise the ENCRYNX BLE service and scan for it, connecting to at most 6 phones as a client. |
| FR-5.2 | The system shall broadcast a signed ANNOUNCE packet (name, identity key, mesh key) every 20 seconds. |
| FR-5.3 | The system shall sign every mesh packet with the origin's identity key, excluding the TTL from the signature. |
| FR-5.4 | The system shall relay a packet at most once, only while TTL > 1, and only if its signature has been verified. |
| FR-5.5 | The system shall drop duplicate packets, and packets older than 15 minutes or more than 5 minutes in the future. |
| FR-5.6 | The system shall end-to-end encrypt direct mesh messages to the recipient's mesh key (ephemeral ECDH + HKDF + AES-256-GCM). |
| FR-5.7 | The system shall offer a public room and shall state that its messages are signed but not encrypted. |
| FR-5.8 | The system shall show each reachable peer with its hop count, and remove peers not heard from for 75 seconds. |

### 4.6 QR connect
**Description:** Connect to and verify a person by scanning their QR code. **Priority:** Medium.

| ID | Requirement |
|---|---|
| FR-6.1 | The system shall show a QR code containing only public data: Device ID, name, identity key and mesh key. |
| FR-6.2 | The system shall ask for camera permission before scanning. |
| FR-6.3 | The system shall reject a QR code that is not an ENCRYNX code or whose Device ID does not match its key. |
| FR-6.4 | After a valid scan, the system shall save the peer as verified, start the mesh and open a chat with that peer. |
| FR-6.5 | The system shall reject a later announcement that shows a different key for a verified Device ID. |

### 4.7 Message details, identity and audit
**Description:** Transparency about each message and the phone's security state. **Priority:** Medium.

| ID | Requirement |
|---|---|
| FR-7.1 | The system shall show each message's ID, sender, receiver, timestamp, transport, hop count, delivery state and security result. |
| FR-7.2 | The system shall show this phone's Device ID and public-key fingerprint, and never any private key. |
| FR-7.3 | The system shall let the user mark a peer as verified after comparing fingerprints, and tie that mark to the fingerprint. |
| FR-7.4 | The system shall record security events (handshakes, rejections, verifications) in a security log without secrets. |
| FR-7.5 | The system shall append message and security events to a SHA-256 hash-chain ledger and verify the whole chain on request. |

---

## 5. Non-Functional Requirements

### 5.1 Performance
- **NFR-1** A nearby mesh peer should appear within about 20 seconds of both phones starting the mesh. *(Design target; to be measured in device tests.)*
- **NFR-2** Sending a message shall not block the user interface; Bluetooth and storage work runs on background threads.

### 5.2 Safety
- **NFR-3** The app shall not claim a message was delivered or saved when it was not.

### 5.3 Security
- **NFR-4** Message content shall be confidential and integrity-protected in transit (AES-256-GCM) and at rest (Keystore-backed AES-256-GCM).
- **NFR-5** Private keys shall stay in the Android Keystore; the mesh key's private part shall be stored only after encryption with a Keystore key.
- **NFR-6** Only standard algorithms (ECDSA, ECDH, HKDF, AES-GCM, SHA-256) shall be used.
- **NFR-7** Message plaintext shall never appear in the ledger, the security log or Android logs.

### 5.4 Software quality attributes
- **NFR-8 Reliability:** malformed, oversized or truncated input shall be rejected without crashing (frame cap 64 KB; partial mesh packets expire after 30 seconds, with at most 16 buffered per link).
- **NFR-9 Usability:** starting a chat shall take at most two taps from Home; every screen shall have clear empty and error states.
- **NFR-10 Maintainability:** security and mesh logic shall be pure Java, separate from Android code, so that it can be unit-tested on the JVM.
- **NFR-11 Portability:** the app shall run on Android 8.0+ phones without Google accounts or Internet access.
- **NFR-12 Testability:** security properties shall be covered by automated unit tests (see `docs/TEST_REPORT.md`).

---

## 6. Other Requirements

### 6.1 Database requirements
SQLite schema (version 2), with foreign keys enabled and multi-table writes done in transactions:

| Table | Key fields |
|---|---|
| Device | device_id (PK), device_name, public_key, created_at, last_seen |
| Message | message_id (PK), sender_device_id → Device, receiver_device_id → Device, ciphertext, nonce, created_at, sequence_no, transport, hop_count |
| MessageStatus | status_id (PK), message_id → Message (unique), delivery_state, read_at, updated_at |
| SecurityLog | event_id (PK), device_id → Device (nullable), event_type, event_time, result, event_metadata |
| LedgerEntry | ledger_entry_id (PK), previous_entry_id → LedgerEntry, event_type, event_hash, previous_hash, subject_digest, created_at |

### 6.2 Legal
- ENCRYNX source code is released under the MIT License.
- ZXing and AndroidX Core are used under the Apache License 2.0.

---

## Appendix A: Analysis models
- Architecture: Section 2.1 and the project presentation.
- Message security workflow: sender saves (encrypted) → assigns sequence → encrypts → sends. The receiver checks freshness → verifies the tag and decrypts → stores and logs to the ledger → acknowledges.

## Appendix B: Requirements traceability

| Requirement | Implemented in | Verified by |
|---|---|---|
| FR-1.1, FR-1.2 | `security/IdentityManager`, `IdentityCrypto` | `deviceIdAndFingerprintAreDerivedFromKey`; device test T1 |
| FR-1.3 – FR-1.5 | `ui/Ui`, `DeviceDiscoveryActivity` | Device test T2 |
| FR-2.x | `bluetooth/BluetoothChatService`, `ui/DeviceDiscoveryActivity` | Device tests T3, T7 |
| FR-3.x | `BluetoothChatService`, `security/SecureSession` | `handshakeSignatureBindsEphemeralKey`, `selfIdentityIsRefused`; T4 |
| FR-4.2 – FR-4.4 | `security/SecureSession` | `tamperedCiphertextIsRejected`, `replayedFrameIsRejected`, `reorderedOlderFrameIsRejected`, `alteredSequenceNumberIsRejected` |
| FR-4.5 | `data/EncrynxRepository.applyAck` | Device test T5 |
| FR-5.3 – FR-5.5 | `mesh/MeshPacket`, `MeshRouter`, `BleMeshService` | `relayKeepsSignatureValidButTamperingBreaksIt`, `routerSuppressesDuplicatesAndOwnPackets`, `routerRejectsReplaysOutsideFreshnessWindow`, `relayRulesRespectTtlAndRecipient` |
| FR-5.6 | `mesh/MeshCrypto` | `directMessageEncryptsEndToEnd`, `relayOrWrongRecipientCannotDecrypt`, `ciphertextCannotBeMovedToAnotherPacket` |
| FR-6.1 – FR-6.3 | `security/QrIdentity`, `ui/QrConnectActivity` | `QrIdentityTest` (4 tests) |
| FR-7.5 | `data/EncrynxRepository.verifyLedger`, `security/LedgerHasher` | `ledgerChainDetectsTampering`; device test T8 |

## Appendix C: To be determined
- Measured discovery and delivery times on real phones (NFR-1).
- Results of device tests T1–T13 (scheduled for weeks 7–8).
