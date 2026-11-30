# ENCRYNX — Phase 1 (local branch, not on GitHub)

This copy of the project holds the Phase 1 roadmap work. It lives on the local `phase1` branch
and has **no GitHub remote**, so it cannot be pushed by accident. The project as it was before
Phase 1 is kept separately in `ENCRYNX_backup_before_phase1.zip`.

Version: **0.3.0-phase1** (versionCode 3). Database schema: **v3** (upgrades v2 automatically).

## What is new

### 1. Encrypted photos and voice notes (direct Bluetooth chat)
- New buttons in the chat bar: **photo** (pick from gallery) and **microphone**
  (tap to record, tap ■ to send, up to 60 s).
- Photos are resized to 1280 px, re-encoded as JPEG (this also strips GPS/EXIF data) and kept
  under ~350 KB. Voice notes are AAC, mono, 32 kbps.
- Sent as `MEDIA_START` + `MEDIA_CHUNK` frames, each inside the existing AES-256-GCM `SEC`
  envelope, so every chunk is encrypted, authenticated and replay-checked. The receiver also
  checks the SHA-256 of the whole file before accepting it.
- Files are stored **encrypted at rest** (`MediaVault`, Keystore AES-256-GCM bound to the
  message ID). Photos are decrypted in memory to display; voice notes play straight from memory.
- Tap a photo to view it, tap a voice note to play/stop, **long-press** any message for its
  security details.
- Code: `bluetooth/MediaTransfer.java`, `security/MediaVault.java`, `ui/MediaHelper.java`,
  `ui/ImageViewActivity.java`, `ui/ChatActivity.java`, `bluetooth/BluetoothChatService.java`.

### 2. Group chat over the mesh
- **Chat with a person → New group chat**: name the group and tick people who are nearby.
- Up to 8 members. Each message is encrypted **separately to every member** with that member's
  mesh key (new packet type `GROUP` = 5, its own AAD label), so relaying phones and non-members
  only carry ciphertext.
- A phone accepts a group message only if the sender and the phone itself are members. Once a
  group is saved, its stored member list is used — a later message cannot add members.
- Groups appear under *Previous chats* with how many members are reachable now; the chat menu
  shows the member list.
- Code: `mesh/MeshGroups.java`, `mesh/MeshPayloads.java`, `mesh/MeshPacket.java`,
  `mesh/MeshCrypto.java`, `mesh/BleMeshService.java`, `ui/PeopleActivity.java`,
  `ui/MeshChatActivity.java`, `data/EncrynxRepository.java` (ChatGroup table).

### 3. Battery optimisation for the mesh
- **App open:** balanced scanning, announce every 20 s (as before).
- **Background, active in the last 2 min:** low-power scanning, announce every 20 s.
- **Background, idle:** low-power scanning in a 10 s on / 20 s off cycle, announce every 60 s.
- No announcements at all while there are no links.
- The Mesh screen shows the current battery mode.
- Code: `mesh/MeshPowerPolicy.java`, `mesh/BleMeshService.java`, `EncrynxApp.java`.

## Tests
`52 / 52` JVM unit tests pass (32 existing + 8 `MediaTransferTest` + 12 `Phase1MeshTest`).

## Still to do in Phase 1
- Run the two-phone tests (PT-01 to PT-09) on real phones, plus new ones for photos, voice notes
  and groups.
- Photos and voice notes work in **direct Bluetooth** chats only. BLE mesh links are too slow for
  files; mesh chats stay text-only for now.
- Group messages show *Sent* but not per-member *Delivered/Read* yet.

## Build
Open this folder in Android Studio → **Build → Generate Signed App Bundle / APK → APK → release**
(copy your `keystore.properties` and `.jks` into this folder first; they are not included).
The new microphone permission is requested the first time you record a voice note.
