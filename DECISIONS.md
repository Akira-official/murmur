# Design Decisions

## D1. Target versions (checked 2026-12-22 against meta.fabricmc.net and the official Fabric template)
| Item | Version |
|---|---|
| Minecraft | **26.3 and 26.4.x**, from one jar, built against 26.4.1. Both ship unobfuscated, so the code uses official Mojang names directly |
| Fabric Loader / API / Loom | 0.20.1 / 0.170.0 / 1.20.2 |
| Gradle | 9.9.4. The wrapper jar SHA-256 was checked against services.gradle.org, and the distribution checksum is pinned |
| Java | 25 |
| BouncyCastle | bcprov-jdk18on 1.87. Used only for Argon2id |

The compiled classes are the same whether built for 26.3 or 26.4.1 (compared file by file), and the in-game test passes on both. The one API difference is Fabric's `HudElement` method, handled in `StatusHud`. Everything that depends on the game lives in `chat/`, `command/`, `gui/` and `MurmurClient`, and all hooks go through Fabric API events. Porting to another version should mostly mean bumping versions and fixing GUI widget calls.

## D2. Hooks: Fabric API events, plus one mixin
Each event below was checked with `javap` against the actual game and Fabric API jars. The single mixin (`ChatComponentMixin`) keeps decrypted lines out of `latest.log`, because no event covers that.
- **Outgoing chat:** `ClientSendMessageEvents.ALLOW_CHAT`, which runs at the start of `ClientPacketListener.sendChat`. Murmur cancels the plaintext and later sends its own ciphertext through `sendChat`. A flag stops that ciphertext from being encrypted a second time when it passes back through the event.
- **Incoming player chat:** `ClientReceiveMessageEvents.ALLOW_CHAT`. Murmur reads `signedContent()`, which is the raw text the sender typed, before any server decoration.
- **Incoming system chat:** `ClientReceiveMessageEvents.ALLOW_GAME`, used when plugins resend chat as system lines. Action-bar overlay messages are ignored.
- **Commands:** `ClientCommandRegistrationCallback`.
- **Key bindings:** `KeyMappingHelper`.
- **Tick:** `ClientTickEvents.END_CLIENT_TICK`. Each tick drives the send queue, deferred screen opening and reassembly timeouts.
- **Connection:** `ClientPlayConnectionEvents.JOIN/DISCONNECT`. On disconnect, the send queue and any partly received messages are cleared, so nothing carries over to the next server.
- **Screens:** opened with `Minecraft.gui.setScreen` (26.3 moved this from `Minecraft` to `Gui`), using vanilla widgets only. A screen opened from a command is deferred by one tick, because the chat screen closes right after the command runs.

## D3. Cryptographic primitives, all vetted and none home-made
| Purpose | Primitive | Source |
|---|---|---|
| Message encryption | AES-256-GCM, 96-bit random nonce, 128-bit tag | JDK |
| Sub-key derivation | HKDF-SHA256 (RFC 5869). About 40 lines on top of JDK HMAC, tested against RFC vectors 1 and 3 | JDK HMAC |
| Pairwise key agreement | X25519 | JDK (`XDH`) |
| Signatures | Ed25519 | JDK |
| Password hashing | Argon2id (RFC 9106): 64 MiB, t=3, p=1. Tested against the RFC 9106 test vector | BouncyCastle lightweight API. It isn't registered as a JCA provider, so other mods are unaffected |
| Compression | Raw DEFLATE with a hard cap on decompressed size | JDK |

## D4. Channels and sub-keys
A **channel** is either the shared group key or a pairwise contact link. For a pairwise link, the shared secret is X25519(my private key, their public key), bound to both parties' public keys sorted in a fixed order. HKDF derives four separate values from each channel secret, with labels of the form `murmur/v2/<group|pair>/<purpose>`:
- **enc:** the AES-GCM key.
- **tag:** the frame recognition HMAC key.
- **mask:** the frame header masking HMAC key.
- **id:** a 16-byte channel ID that is bound into signatures.

No key is used for two purposes.

## D5. Message layer (`crypto/MessageCrypto`)
```
blob      = nonce(12) | AES-GCM(K_enc, nonce, plaintext, AAD) incl. 16-byte tag
AAD       = "murmur/v2/msg" | channel kind | channel id | sender UUID
plaintext = flags | timestamp(8) | len(2) | body | [Ed25519 signature(64)] | zero padding
signature over "murmur/v2/sig" | channel id | sender UUID | flags | timestamp | len | body
```
- **The sender UUID is authenticated as AAD and isn't transmitted.** The receiver uses the UUID the server reports. For system lines, where the server names no sender, the receiver tries each online player (capped at 1000), only once a message is fully reassembled.
- **The signature sits inside the ciphertext,** so outsiders can't even tell who signed a message.
- **Padding must be all zeros,** and any unknown flag bit means the message is rejected.

## D6. Transport layer: frames, disguise, padding, chunking
```
frame = T(4) | H'(4) | D       D = a slice of the blob
H     = msgId(3) | index<<4 | (total-1)       (up to 16 frames)
H'    = H XOR HMAC(K_mask, D)[0..4]
T     = HMAC(K_tag, H' | D)[0..4]
```
- **No fixed marker.** Every visible byte depends on a random nonce or a keyed HMAC. Tests encrypt the same text 1000 times and get 1000 different lines with more than 950 distinct prefixes, and a chi-square test on the bytes looks uniform.
- **The 4-byte tag is a cheap filter.** An unrelated line falsely matches about 1 time in 4 billion, which costs one HMAC per channel. Full decryption only runs after a frame matches and its message is complete.
- **Padding buckets.** A single-line message is padded to the smallest bucket that fits. A multi-line message fills every frame completely. Lines of the same kind therefore all have the same length.
- **Two line formats.** Receivers always accept both.
  - **COMPACT** (the default): base64url. A line holds up to 192 bytes, which is 256 characters. The 1-line buckets are 64/96/128/184 bytes of blob. A typical short signed message fits in 1 line.
  - **WORDS:** a bundled, versioned wordlist of 4096 pronounceable 4-letter words, so each word carries exactly 12 bits. A line holds up to 76 bytes (51 words, 254 characters). With fixed-length words, a line's capacity is always known in advance, which removes a whole class of length bugs. Words containing common filter-trigger substrings were excluded before selection, to avoid triggering server profanity filters. The list's SHA-256 is pinned in code. Frame sizes where n mod 3 = 2 are never used, because they don't decode back to the same size.
  - **Trade-off:** WORDS needs about 2.5× more lines than COMPACT, so COMPACT is the default and WORDS is optional.
- **Overhead.** Each message carries 39 bytes of blob overhead, plus 64 bytes of signature, plus padding, plus 8 bytes of header per frame. The 256-character chat input limit fits in at most about 5 COMPACT or 12 WORDS lines. The default cap is 8 lines and is configurable up to 16.
- **Sending is throttled.** Lines go out 1100 ms apart, plus 0–250 ms of random jitter. Vanilla allows about 1 message per second sustained (bursts of 10). A message waiting in the queue is never sent to a different server.
- **The reassembler is bounded:**
  - At most 64 partial messages and 64 KiB buffered, with a 60 s timeout.
  - Frames can arrive in any order. Exact duplicates are ignored. Conflicting frames, or a mismatched frame count, discard the message.
  - Message IDs that have recently completed are remembered, so late duplicates don't start a new message.

## D7. Authentication rules (`chat/IncomingHandler.authenticate`)
- **A message claiming to be from me** must carry a valid signature from my own identity. Otherwise it's rejected with a warning.
- **A pairwise channel** only carries messages from that contact (or from me), and the signature must verify against that contact's key.
- **A sender who is a known contact** must sign with exactly the identity key on file. An unsigned message or a bad signature is rejected and the player is warned of a possible impersonation. This is the Phase 3 impersonation check, and it's covered by unit tests and the in-game test.
- **An unknown sender in the group channel** is shown with a gold `[E2E?]` badge, or hidden if "hide non-contacts" is on.
- **Replay and freshness:** the timestamp must be within ±5 minutes, and nonces are remembered for 10 minutes, up to 4096. A late duplicate frame is caught by the reassembler. The check runs after the signature check. A message outside the time window is reported to the player, because the usual cause is a wrong computer clock.

## D8. Identities and contacts
- **What an identity contains:** name, UUID, X25519 public key, Ed25519 public key and a checksum, exported as `murmur-id-v1:…`. The fingerprint is SHA-256 of both public keys, shown as 5 groups of 4 hex digits.
- **UUID binding:** a contact matches a sender if the sender's UUID is either the contact's online-mode UUID or the offline-mode UUID derived from their name. That way, offline-mode servers work too.
- **Key changes are flagged.** If a contact is re-imported with the same name or UUID but different keys, Murmur shows a red warning and asks for explicit confirmation. Their verified flag is then reset.
- **Verification:** contacts start as "not verified". They become verified only once the player confirms the fingerprint they checked outside Minecraft.

## D9. Keystore and secrets at rest
- **File:** `config/murmur-keystore.dat`. Header: magic, format, KDF ID, Argon2 parameters, salt and nonce. The body is AES-GCM over the JSON contents, with the whole header as AAD. Any byte change is detected (tested).
- **Bounds on KDF parameters read from the file:** memory 8 MiB–1 GiB, at most 20 iterations, parallelism 1–8. This stops a crafted file from demanding absurd resources (tested).
- **Speed:** Argon2id takes a few hundred milliseconds, so it always runs on a `murmur-keystore` daemon thread, and results come back via `Minecraft.execute`. The game never freezes.
- **While unlocked,** the derived file key stays in memory, so saves don't re-run Argon2. Each save uses a fresh nonce. Locking (or `/murmur lock`) wipes the vault, the file key, the send queue and partly received messages.
- **Passwords:**
  - Entered only on the password screen, never in chat or command arguments.
  - The text box shows `*` instead of the characters.
  - Held in `char[]`, which is wiped after use.
  - Minimum 8 characters.
  - Writes are atomic, and on POSIX systems the file is owner-only.
- **Rotation:** the newest group key is used for sending, and older keys stay readable until "Remove old keys" is used.
- **Wiping memory is best effort.** Java `String`s and the JDK's internal key copies can't be reliably wiped.

## D10. Config migration
The 0.1.0 config (`configVersion` 1) stored the group key in plaintext. Here's how it's handled now:
- `ConfigStore.migrate` brings the config up to version 3.
- Any unknown enum value falls back to the default.
- `sanitize()` clamps numbers and refuses a prefix that starts with `/` or overlaps the other prefix.
- On the first unlock, the old group key is moved into the keystore. It's removed from `murmur.json` only once the keystore has been saved successfully (tested).

## D11. Fail-closed UX
- **Encrypted messages are never sent as plaintext.** This applies to anything with the group prefix, the direct prefix or encrypt-all mode on. If there's no vault, no key or no contact, if the message is too long, if the send queue is full or if an exception happens, nothing is sent. The player sees a red reason, and Up arrow brings back their text.
- **Encrypt-all never switches itself off mid-session.** It stays on when you disconnect, change servers or lock (locked means messages are blocked). It isn't saved, so it is off when Minecraft starts. A label on screen shows the current mode.
- **Near misses are held back** (`codec/SendRouter`). Prefixes match in any letter case. Text that starts like a prefix but is malformed (`@ehi`, `@ e hi`) isn't sent; sending it again within 15 seconds sends it as plain text. The cost is that real mentions starting with `@e`, such as `@everyone`, need a second Enter.
- **Commands are never encrypted,** so in encrypt-all mode `/msg`, `/tell`, `/r` and similar are held back the same way. The list covers vanilla and common plugin commands; an unusual custom chat command is not caught.
- **Other mods:** Fabric tells every installed mod about outgoing chat, so another mod on your own PC can see text before it is encrypted. Murmur can't prevent that.
- **No secrets in commands.** Fabric forwards client commands it can't parse to the server, so nothing secret is ever a command argument. Keys and identities move only through the clipboard, and importing a key clears the clipboard.

## D12. Display safety
Decrypted text and names are sanitized: `§`, control characters and DEL are removed, and length is capped at 256. They're then shown with `Component.literal`, so there are no click events and no formatting injection.

## D13. Not done / out of scope
- **Passphrase-derived group keys are deliberately left out.** Random 256-bit keys are strictly stronger, and keeping only one key type keeps the UX simpler.
- **No forward secrecy or ratchet.** As the plan says, this is out of scope for v1.0.
- **Not covered by automated tests:**
  - **Signed secure chat:** dev accounts are offline and can't sign chat. The signed-chat path reads `signedContent()`, which is what the sender typed.
  - **Two real players exchanging messages:** that path is covered by unit tests and by the single-client echo loop in the game test.
