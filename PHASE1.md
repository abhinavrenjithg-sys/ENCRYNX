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

### 4. Invite link to connect
- **Connect with QR code → Share invite link** sends a link over WhatsApp, SMS or e-mail.
- Tapping the link opens ENCRYNX (`encrynx://join/…`, or `https://encrynx.netlify.app/join#…`);
  if it opens in a browser instead, copy it and use **Paste invite link**.
- The person is added and the chat opens when their phone is nearby. Because a link is not an
  in-person check, they are added as **not verified** — compare fingerprints to verify.
- Code: `security/InviteLink.java`, `ui/QrConnectActivity.java`, manifest intent filters.

### 5. Rooms with a 4-digit code
- **Chat with a person → Create room** gives a random code (e.g. 4821); others tap **Join room**
  and type it. Rooms are listed under *Previous chats*; the room menu can share the code or leave.
- Messages are signed, broadcast over the mesh and encrypted with AES-256-GCM under a key
  derived from the code (new packet type `ROOM` = 6). A short tag lets phones skip rooms they
  have not joined; those packets are still relayed.
- **Honest limit:** a 4-digit code has only 10,000 possibilities, so a determined person can
  guess it. The room screen says so; use a direct or group chat for private messages.
- Code: `mesh/MeshRooms.java`, `data/RoomMembership.java`, `ui/PeopleActivity.java`,
  `ui/MeshChatActivity.java`, `mesh/BleMeshService.java`.

### 6. Notifications for new messages
- A notification appears for every new direct, mesh, group, room or public-room message, unless
  that chat is already open. Tapping it opens the chat.
- On the lock screen it only says "New encrypted message"; the text shows after unlocking.
- Android 13+ asks for notification permission the first time the app opens.
- Code: `ui/MessageNotifier.java`, `data/IncomingMessageListener.java`, both transports.

## Tests
`59 / 59` JVM unit tests pass (32 existing + 8 `MediaTransferTest` + 12 `Phase1MeshTest`
+ 7 `Phase1RoomLinkTest`).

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
