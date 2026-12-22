# Changelog

## 1.1.0-beta.1
Messages are compatible with 1.0.0.

### Fixed: text could be sent unencrypted by accident
- `@E hi` and ` @e hi` are now encrypted. Mistyped prefixes such as `@ehi` are held back instead of being sent as normal chat.
- With encrypt-all on, `/msg`, `/tell`, `/r` and similar commands are held back, because commands can't be encrypted.
- Encrypt-all stays on when you disconnect, change servers or lock. Before, it switched off silently.

### Fixed: messages could vanish
- If a friend's clock is more than 5 minutes off, Murmur now says so instead of silently hiding the message.
- A damaged multi-line message is now reported.

### Added
- Minecraft 26.4 support. One jar runs on 26.3 and 26.4.x.
- An on-screen label showing whether chat is being encrypted.
- Private messages relayed from another server of the same network can be read even if the contact isn't in your player list.
- A mod icon.
- The in-game test now covers private messages, rejoining and clock differences, and reads `latest.log` itself. GitHub runs the tests on every push.

### Changed
- The license is now Apache 2.0 instead of MIT.
- The settings screen keeps what you typed when the window is resized.
- Corrected the docs and the paper: the log check was manual before this version, the test doesn't click every button, `[DM]` badges aren't purple, and one-line messages have a few fixed sizes rather than one.

## 1.0.0: Phases 2–5
Messages from 0.1.0 can't be read by 1.0.0. The message format changed (Envelope v1 became message layer v2 plus frames), and 0.1.0 was never released.

### Phase 2: disguise and transport
- A new frame format. A keyed HMAC tag lets key holders recognize frames, and the message ID, index and count are hidden by HMAC masking. There is no fixed marker or prefix.
- Two line styles: **compact** (base64url, up to 192 bytes per line) and **words** (a bundled, pinned wordlist of 4096 four-letter words, 12 bits each). Receivers accept both.
- Raw DEFLATE compression with a hard cap on decompressed size.
- Padding buckets: short messages pad to a fixed size, and multi-line messages always fill every frame.
- Chunking up to 16 lines, with a bounded reassembler. It handles out-of-order, duplicate and conflicting frames, and has a timeout and memory limits.
- A throttled send queue: 1100 ms between lines plus jitter by default. It's cleared on disconnect.

### Phase 3: contacts and identity
- Each player has an identity: X25519 (key agreement) and Ed25519 (signatures).
- Identities are exported as `murmur-id-v1:…` with a fingerprint.
- Contacts are bound to a player's online-mode UUID or their offline-mode UUID.
- Private messages use `@>name text` over a pairwise channel derived with X25519 and HKDF.
- Every message is signed, and the signature sits inside the ciphertext. A contact's messages must carry a valid signature from that contact; otherwise they're rejected with an impersonation warning.
- The sender UUID is authenticated as AAD. On servers that relay chat as system lines, Murmur tries each online player as the possible sender.
- Replay protection across the whole pipeline.
- A contacts screen: import and export, verify and unverify, remove, and a warning when a contact's keys change.

### Phase 4: hardening and UX
- An encrypted keystore (`murmur-keystore.dat`):
  - Argon2id (64 MiB, t=3) and AES-256-GCM. The header is authenticated and the KDF parameters are bounds-checked.
  - Password hashing runs off-thread, so it never freezes the game.
  - Lock and unlock, and changing the master password.
- Group key rotation: the newest key sends, and older keys stay readable until removed.
- Screens: menu, setup/unlock/change-password, group keys, contacts, settings. A key binding opens the menu.
- Config migration from 0.1.0. The old plaintext group key is moved into the keystore, then removed from `murmur.json`.
- Decrypted messages are no longer written to `latest.log`. A one-method mixin skips vanilla's chat logging for those lines only.
- Clearer errors explain why a message wasn't sent.

### Phase 5: release
- README covering install, setup, badges, the threat model and limitations. Also updated DECISIONS, and TESTING with the full security checklist.
- Tests:
  - 67 unit tests, including RFC 5869 and RFC 9106 test vectors, fuzzing, tamper and replay checks, impersonation, config migration and keystore tamper tests.
  - An automated in-game end-to-end test (`runClientGameTest`) with a server-side recorder that proves the server never receives plaintext.

## 0.1.0: Phase 0 and Phase 1
- Fabric scaffold for Minecraft 26.3.
- AES-256-GCM Envelope v1 with HKDF sub-keys and an HMAC disguise tag.
- base64url transport.
- A single group key stored in the config (temporary).
- `/murmur` commands. Sending fails closed.
