# ENCRYNX – Test Report and Bug Sheet

| | |
|---|---|
| **Version tested** | 0.2.0 (`apk/ENCRYNX.apk`) |
| **Report date** | 30 November 2026 |
| **Team** | Rishabh, Abhinav R, Joel, Vaishnavi, Yash |

## 1. Summary

| Test level | Cases | Passed | Failed | Not run |
|---|---|---|---|---|
| Unit tests (JUnit, JVM) | 32 | 32 | 0 | 0 |
| Build tests | 2 | 2 | 0 | 0 |
| Emulator smoke tests | 3 | 3 | 0 | 0 |
| Device tests (real phones) | 13 | – | – | 13 (planned, weeks 7–8) |

**How to run the unit tests:** `./gradlew test`, or in Android Studio right-click `app/src/test` → *Run Tests*.

Emulators have no Bluetooth radio, so Bluetooth connections can only be tested on physical phones. Section 4 lists those tests.

## 2. Unit tests

### 2.1 `SecurityModuleTest` (15 tests) – direct-mode cryptography

| # | Test | What it checks | Result |
|---|---|---|---|
| U1 | messageRoundTripsBothDirections | A→B and B→A messages decrypt correctly | Pass |
| U2 | ciphertextDoesNotContainPlaintext | Encrypted bytes do not reveal the text | Pass |
| U3 | sequenceNumbersIncrease | Each sent frame gets the next sequence number | Pass |
| U4 | tamperedCiphertextIsRejected | One flipped bit is rejected; the genuine frame still works | Pass |
| U5 | alteredSequenceNumberIsRejected | Changing the sequence number breaks authentication | Pass |
| U6 | replayedFrameIsRejected | Re-sending the same frame is refused | Pass |
| U7 | reorderedOlderFrameIsRejected | An older frame after a newer one is refused | Pass |
| U8 | reflectedFrameIsRejected | A frame bounced back to its sender is refused | Pass |
| U9 | thirdPartySessionCannotDecrypt | An eavesdropper without the keys cannot decrypt | Pass |
| U10 | selfIdentityIsRefused | A peer claiming this phone's own ID is refused | Pass |
| U11 | handshakeSignatureBindsEphemeralKey | A swapped ephemeral key or false ID breaks the signature | Pass |
| U12 | deviceIdAndFingerprintAreDerivedFromKey | ID and fingerprint are stable and unique per key | Pass |
| U13 | ledgerChainDetectsTampering | Editing a ledger entry changes the chain hashes | Pass |
| U14 | framedHashAvoidsConcatenationAmbiguity | ("ab","c") and ("a","bc") hash differently | Pass |
| U15 | isoTimestampsRoundTrip | Timestamps format and parse consistently | Pass |

### 2.2 `MeshCoreTest` (13 tests) – BLE mesh

| # | Test | What it checks | Result |
|---|---|---|---|
| U16 | packetRoundTrips | Packets encode and decode without loss | Pass |
| U17 | malformedPacketsAreRejected | Truncated or wrong-version packets are rejected | Pass |
| U18 | relayKeepsSignatureValidButTamperingBreaksIt | TTL changes keep the signature valid; content or recipient changes break it | Pass |
| U19 | fragmentsReassembleOutOfOrderAtMinimumMtu | 700-byte packet over 23-byte MTU, reversed order, reassembles | Pass |
| U20 | duplicateChunksAreHarmless | Repeated chunks don't corrupt the packet | Pass |
| U21 | staleFragmentsExpire | Partial packets are dropped after 30 s | Pass |
| U22 | routerSuppressesDuplicatesAndOwnPackets | Seen and own packets are not processed again | Pass |
| U23 | routerRejectsReplaysOutsideFreshnessWindow | Too-old and too-future packets are rejected | Pass |
| U24 | relayRulesRespectTtlAndRecipient | No relay at TTL 1 or by the final recipient | Pass |
| U25 | directMessageEncryptsEndToEnd | Mesh DM decrypts only for the recipient | Pass |
| U26 | relayOrWrongRecipientCannotDecrypt | A relaying phone cannot read the DM | Pass |
| U27 | ciphertextCannotBeMovedToAnotherPacket | Ciphertext is bound to its packet header | Pass |
| U28 | payloadsRoundTrip | Announce/chat/ack payloads, including Unicode, round-trip; malformed ones are rejected | Pass |

### 2.3 `QrIdentityTest` (4 tests) – QR connect

| # | Test | What it checks | Result |
|---|---|---|---|
| U29 | roundTrips | QR payload encodes and decodes all fields | Pass |
| U30 | fitsInAQrCode | Payload is under 500 characters | Pass |
| U31 | rejectsIdThatDoesNotMatchKey | A forged Device ID is rejected | Pass |
| U32 | rejectsOtherQrCodes | Empty, URL and malformed codes are rejected | Pass |

## 3. Build and smoke tests

| # | Test | Expected | Result |
|---|---|---|---|
| B1 | Debug build in Android Studio | Build succeeds | Pass |
| B2 | Signed release build | APK signed with the project key (v2 scheme), not debuggable | Pass |
| S1 | Launch on emulator (Android API 37) | App opens without crashing | Pass |
| S2 | Home screen | Device name, ID, status pills, tiles and options list shown | Pass |
| S3 | Device Discovery | Permission flow completes; screen shows "Scanning for nearby devices…" | Pass |

## 4. Device test plan (real phones)

To be run on two or three physical Android 8.0+ phones. Record the date, phone models and result for each test.

| # | Test | Steps | Expected result | Result |
|---|---|---|---|---|
| T1 | Install | Install `ENCRYNX.apk` on each phone | App opens; Home shows Device ID | |
| T2 | Permissions | Deny, then retry | Explanation shown; retry or settings path works | |
| T3 | Discovery | Phone B discoverable; Phone A scans | Phone B listed | |
| T4 | Handshake | A connects to B; accept pairing | Chat opens; "HANDSHAKE — OK" in security events | |
| T5 | Messaging | Send A→B and B→A | Text arrives; status Sent → Delivered → Read | |
| T6 | Fingerprints | Open Security & identity on both | Each shows the other's fingerprint exactly | |
| T7 | Link loss | Turn off Bluetooth mid-chat | "Connection lost"; chat becomes read-only history | |
| T8 | Ledger | Tap Verify ledger integrity | "Intact · N entries" | |
| T9 | Mesh discovery | Chat with a person on 2 phones | Each lists the other within ~20 s | |
| T10 | Public room | Send in public room | Message appears on all phones | |
| T11 | Encrypted mesh DM | Tap a person, send | Delivered, then Read; details say end-to-end encrypted | |
| T12 | Multi-hop | 3 phones; A and C out of range, B between | A ↔ C works; shows "2 hops" | |
| T13 | QR connect | Scan the other phone's QR | Chat opens; peer marked verified | |

## 5. Bug sheet

| ID | Bug | Found by | Severity | Status | Resolution |
|---|---|---|---|---|---|
| B-01 | "Open chat" on Home did nothing unless phones were already paired | User testing | High | Fixed | Replaced with **Chat with a person**, which finds peers over the mesh without pairing |
| B-02 | Build failed: styles `Encrynx.*` implied a missing parent style | First build | High | Fixed | Gave each style an explicit empty parent |
| B-03 | QR scanner would crash: AndroidX Core helpers missing from the APK | Inspecting the APK | High | Fixed | Added `androidx.core`; launch the scanner screen directly |
| B-04 | Mesh relayed packets from senders it could not verify | Code review against the README's claims | Medium (security) | Fixed | Relay only packets whose signature was verified |
| B-05 | A peer added by QR was never treated as "newly seen" | Code review | Medium | Fixed | Check the "never seen" state before updating last-seen |
| B-06 | Google Play Protect warned about the debug-signed APK | User install | Medium | Mitigated | Signed release build; sideloaded apps may still be scanned |
| B-07 | Compile error: `State` clashed with `Thread.State` inside a thread class | Compile check | Low | Fixed | Used the fully qualified `Models.State` |
| B-08 | Gradle downloads sometimes failed with "unable to find valid certification path" | Build on team PC | Low (environment) | Workaround | Retry the sync or build |
| B-09 | Presentation slides showed a raw icon name instead of an icon | Presentation review | Low (docs) | Fixed | Replaced with a drawn arrow |

## 6. Known limitations
- The direct-mode link drops if Android stops the app in the background (no foreground service yet).
- Messages are not queued for offline peers.
- Mesh DMs do not provide full forward secrecy (long-term mesh key).
- No independent security audit or penetration test has been done.
