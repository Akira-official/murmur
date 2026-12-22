# Testing

## 1. Automated
### Unit tests: `./gradlew test` (74 tests, about 2 s)
| Area | What is covered |
|---|---|
| HKDF | RFC 5869 test vectors 1 and 3; invalid lengths |
| Argon2id | RFC 9106 §5.3 test vector; determinism; bounds on parameters |
| Message layer | Round trip; padding; sender UUID bound as AAD; every single-bit flip; wrong channel; 1000 encryptions of the same text are all different; signature data; size limits; 10k fuzz inputs; group and pair channels kept separate |
| Codec | base64url strictness; words round trip at every valid size; both styles across many message lengths; Unicode; out-of-order and duplicate frames; finding frames in decorated server lines; padding hides length; messages too long are refused; outsiders and garbage (random characters, random wordlist words) find nothing; mutated lines; no shared prefix across 1000 encryptions; chi-square byte uniformity; decompression bombs and trailing junk |
| Send routing | Prefixes in any case; mistyped prefixes held back; ordinary chat untouched; encrypt-all never yields plain text; chat commands caught |
| Reassembler | Any arrival order; late duplicates; conflicting frames; frame-count mismatch; timeouts; bounded under a 100k-frame flood; tag and mask catch every bit flip |
| Identity | Ed25519 sign and verify; pairwise channel matches on both sides; identity export checksum; stored keys checked for consistency; offline-mode UUID; **impersonation by another key holder is rejected**; **replays are rejected**; a DM can only be read by that contact |
| Keystore | Round trip; wrong password; **tamper detection** (header, salt, nonce, ciphertext); crafted KDF parameters refused; no plaintext in the file; rotation; contact rules (self, duplicate, same name, changed keys) |
| Config | **Migration** from 0.1.0; junk values fall back to defaults; overlapping prefixes repaired; non-object JSON rejected |
| Architecture | `crypto` and `codec` have no Minecraft, Fabric or logging imports; **no secrets in log calls** and no stdout prints (grep test) |

### In-game end-to-end test: `./gradlew runClientGameTest`
This boots the real client (26.4.1 by default), creates a singleplayer world, and records on the server every chat line it receives.
1. Before setup, `@e …` is blocked, and the **server never sees the plaintext**.
2. The keystore is created. Argon2id runs off-thread, and the file is written.
3. The `/murmur key generate` client command works and isn't sent to the server.
4. A compact message: the server gets exactly 1 line of base64url, and the client shows `[E2E] <Player0> …`.
5. A long message in words mode: it goes out as several throttled lines, each made only of wordlist words, and is reassembled and shown.
6. Encrypt-all mode encrypts plain typing.
7. **Replay:** re-broadcasting an earlier ciphertext as a system line doesn't show it again.
8. **Impersonation:** a forged message claiming to be from us, signed by another identity, is rejected with a warning and never shown.
9. A tampered line is ignored, with no crash.
10. Lock: sending is blocked and nothing leaks.
11. Unlock: a wrong password is rejected, and the right one restores the keys.
12. The keystore file contains no readable key or identity strings.
13. **GUI:** menu, keys (rotate plus confirm), contacts (import from clipboard, verify plus confirm), settings (toggle plus save) and the password screen all work. Screenshots are saved to `build/run/clientGameTest/screenshots/`. Contacts and rotated keys survive a lock/unlock cycle.

14. **Private message out:** `@>Alex …` shows as `[DM]`. Alex's keys open what the server received, and the group key doesn't.
15. **Private message in:** a reply from Alex, relayed as a system line, is decrypted and shown.
16. **Clock difference:** a message with a time 20 minutes off isn't shown, and the player is told why.
17. **Rejoining:** encrypt-all is still on after leaving and joining a world, and typed text is encrypted.
18. **Log file:** the test reads the real `latest.log` and fails if any decrypted text is in it.

Steps 6 and 10 also cover `/msg` in encrypt-all mode, mistyped prefixes, and typing while locked. "Alex" is simulated by the test, not a second game client.

To run on 26.3, add `-Pminecraft_version=26.3 -Pfabric_api_version=0.170.0+26.3`.

Last run: 2026-12-22 on 26.3 and 26.4.1. Every step passed on both.

## 2. Manual tests (need several real accounts)
These can't be automated in a dev environment, which uses offline accounts that can't sign chat.
- [ ] A and B share a group key. A sends `@e hi`. B sees `[E2E] <A> hi`, and C (no Murmur) sees gibberish.
- [ ] A and B exchange identities and verify each other. `@>B secret` reaches only B, with a `[DM]` badge and a purple name.
- [ ] C holds the group key but isn't A's contact, and tries to impersonate A. B sees a red "Rejected… impersonation" warning.
- [ ] On an online-mode server with `enforce-secure-profile=true` (signed chat), messages work. Record the result: ____
- [ ] With `enforce-secure-profile=false`, messages work. Record the result: ____
- [ ] On a server with a chat-format plugin (chat relayed as system lines), messages work and show "Server sent this as a system line" in the hover.
- [ ] On a clean machine (a fresh `.minecraft` with only Fabric Loader, Fabric API and the Murmur jar), the game starts, `/murmur setup` works, and messages send.
- [ ] A long 8-line message on a busy server: no spam kick, at the default 1100 ms delay.

## 3. Security checklist (plan §8)
| | Item | How it is verified |
|---|---|---|
| ✅ | No custom ciphers; only vetted primitives | JDK AES-GCM/HMAC/X25519/Ed25519 and BouncyCastle Argon2id; RFC test vectors (D3) |
| ✅ | A unique random nonce for every message, never reused or derived from plaintext | `SecureRandom` 96-bit nonce per seal; test: 1000 seals give 1000 distinct outputs |
| ✅ | Authenticated encryption; any failure means silent discard | GCM plus zero-padding check; bit-flip, truncation and fuzz tests; invalid lines are left untouched in chat |
| ✅ | Sub-keys separated with HKDF | `ChannelKeys`: enc, tag, mask and id each under its own label |
| ✅ | AAD binds sender UUID, counter/timestamp and version | AAD = label (version) + channel + sender UUID; the timestamp is authenticated inside the ciphertext and signed |
| ✅ | Replay protection with bounded memory | `ReplayGuard` (±5 min, 4096 nonces) plus the reassembler's finished-set; unit and in-game replay tests |
| ✅ | Constant-time comparison of tags and signatures | `MessageDigest.isEqual` for tags and checksums; JDK Ed25519 verification |
| ✅ | Keys never sent in chat; no secrets in logs or crash reports | Clipboard/screen-only key handling; grep test; record `toString()`s redact secrets; chat-log mixin; in-game log check |
| ✅ | Reassembler bounded (max frames, max bytes, timeouts) | 16 frames, 64 partial messages, 64 KiB, 60 s; flood test |
| ✅ | Malformed input never crashes the client | Every parser returns `Optional`; handlers catch everything; fuzz tests; tampered line in the game test |
| ✅ | Keystore encrypted at rest | Argon2id plus AES-GCM with an authenticated header; tamper and plaintext-absence tests |
