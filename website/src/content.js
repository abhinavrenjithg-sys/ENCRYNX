export const GITHUB_URL = "https://github.com/abhinavrenjithg-sys/ENCRYNX";
export const APK_URL = `${GITHUB_URL}/raw/main/apk/ENCRYNX.apk`;

export const NAV = [
  ["FEATURES", "#features"],
  ["SECURITY", "#security"],
  ["DOCS", "#docs"],
  ["GITHUB", GITHUB_URL],
];

export const STATS = [
  ["7", "hops across the mesh"],
  ["0", "servers or accounts"],
  ["256-bit", "AES-GCM encryption"],
  ["32", "automated tests passing"],
];

export const MODES = [
  ["Direct mode", "Pair two phones over Bluetooth Classic. A signed handshake proves identity, then every frame is sealed with fresh session keys."],
  ["Mesh mode", "No pairing. Phones find each other over Bluetooth Low Energy and relay for one another, up to seven hops, so range grows with every phone."],
  ["QR connect", "Scan the other phone’s code. You are connected and their identity is verified in person, in one step."],
];

export const FLOW = [
  ["Saved, encrypted", "Your message is stored with a Keystore key before it leaves."],
  ["Signed and sealed", "AES-256-GCM with the sender, receiver and sequence number bound in."],
  ["Hops the mesh", "Relays pass it on but can’t open it. Only verified packets travel."],
  ["Checked on arrival", "Fresh, authentic and untampered, or it is rejected and logged."],
  ["Delivered, truly", "“Delivered” appears only when the other phone confirms."],
];

export const SECURITY = [
  ["Identity", "An EC P-256 key pair lives in the Android Keystore. Your Device ID is derived from it, so it can’t be faked."],
  ["Authentication", "Every handshake and mesh packet is signed with ECDSA. Forgeries end the connection."],
  ["Confidentiality", "ECDH and HKDF create new keys for every connection. Relays carry only ciphertext."],
  ["Integrity", "The GCM tag catches any changed byte. Tampered messages are never shown."],
  ["Replay protection", "Sequence numbers and a freshness window reject old or repeated packets."],
  ["Audit trail", "A SHA-256 hash-chain ledger makes edits to the records detectable."],
];

export const DOCS = [
  ["Requirements (IEEE SRS)", "Every requirement, interface and its matching test.", `${GITHUB_URL}/blob/main/docs/SRS.md`],
  ["Test report & bug sheet", "32 unit tests, the device test plan and every bug fixed.", `${GITHUB_URL}/blob/main/docs/TEST_REPORT.md`],
  ["Security policy", "The security model, known limits and how to report issues.", `${GITHUB_URL}/blob/main/SECURITY.md`],
  ["Source code", "Java, Android Studio project, MIT licensed.", GITHUB_URL],
];

export const TEAM = ["Rishabh", "Abhinav R", "Joel", "Vaishnavi", "Yash"];
