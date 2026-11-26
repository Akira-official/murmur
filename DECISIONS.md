# Design Decisions

## D1. Target versions (checked 2026-11-26 against meta.fabricmc.net and the official Fabric template)
| Item | Version |
|---|---|
| Minecraft | **26.3** (latest stable). It ships unobfuscated, so it uses official Mojang names and Yarn isn't needed |
| Fabric Loader | 0.20.1 |
| Fabric API | 0.167.0+26.3 |
| Fabric Loom | 1.19.4 (stable release, not the template's `-SNAPSHOT`) |
| Gradle | 9.8.2. The wrapper jar SHA-256 matches services.gradle.org, and the distribution checksum is pinned |
| Java | 25 |

Porting: all game-specific code is in `chat/`, `command/` and `MurmurClient`. Every hook goes through Fabric API events, so a port mostly needs version bumps.

## D2. Hooks: Fabric API events only, no mixins
Checked with `javap` against fabric-message-api-v1 7.1.1:
- **Outgoing:** `ClientSendMessageEvents.ALLOW_CHAT` (`boolean allowSendChatMessage(String)`). Fabric injects it at the HEAD of `ClientPacketListener.sendChat(String)`. We cancel the plaintext and call `sendChat(ciphertext)` ourselves. A re-entrancy flag lets the nested call through.
- **Incoming player chat:** `ClientReceiveMessageEvents.ALLOW_CHAT(Component, PlayerChatMessage?, GameProfile?, ChatType.Bound, Instant)`. If a `PlayerChatMessage` is present, we read `signedContent()`, which is the exact text the sender typed. Servers can't change that text, however they decorate it.
- **Incoming system chat:** `ClientReceiveMessageEvents.ALLOW_GAME(Component, boolean overlay)`. Some servers' plugins resend chat as system lines. We skip action-bar (overlay) messages.
- **Local display:** `Minecraft.gui.hud.getChat().addClientSystemMessage(Component)`.
- **Commands:** `ClientCommandRegistrationCallback` (fabric-command-api-v2 3.1.3). **Key:** `KeyMappingHelper.registerKeyMapping` (fabric-key-mapping-api-v1 2.1.0). **Tick:** `ClientTickEvents.END_CLIENT_TICK`.
- No mixins means fewer chances to break other mods or future versions.

## D3. Cipher: AES-256-GCM from the JDK
It has no third-party dependency and nothing to bundle, so there's no supply-chain risk. Every nonce is 96 random bits from `SecureRandom`, and the GCM tag is 128 bits. With random nonces, NIST says to stay under 2^32 messages per key, which is far beyond any chat use. XChaCha20 would need a native or BouncyCastle dependency, so it was rejected for now.

## D4. Key derivation: HKDF-SHA256 (RFC 5869)
The HKDF code is about 40 lines on top of the JDK's `HmacSHA256` and is tested against RFC test vectors 1 and 3. It uses the fixed salt `murmur/v1/hkdf-salt` and one label per purpose: `murmur/v1/enc`, `murmur/v1/tag` and `murmur/v1/fingerprint`. The master key is never used directly.

## D5. Envelope v1 layout (implemented in `crypto/Envelope.java`)
```
wire:      nonce(12) | tag(4) = HMAC(K_tag, nonce)[0..4] | AES-GCM ciphertext + 16-byte GCM tag
AAD:       "murmur/v1/envelope" | nonce | tag
plaintext: type(1)=0x01 | sender UUID(16) | timestamp ms(8, big-endian) | UTF-8 text
```
- **There are no fixed bytes on the wire.** We don't send a version byte or a key ID in the clear. A future version would use new HKDF labels, so its tag simply won't match v1 keys. To an outsider, every byte looks random.
- **The sender UUID and timestamp are inside the encrypted part, not in the AAD.** GCM authenticates them either way, and this also hides them from outsiders. The fixed version label in the AAD binds the format.
- **The 4-byte tag is a cheap pre-filter.** A false match has odds of 2^-32 per line, and GCM then rejects it anyway. It means we never run a full decrypt on unrelated chat.
- **Overhead:** 57 bytes. The chat limit is 256 chars, which fits 192 bytes of base64url, so **v0.1 allows at most 135 bytes of UTF-8 text per message**. Longer messages are refused, never sent as plaintext. Chunking comes in v0.2.

## D6. Transport encoding (v0.1): base64url without padding
Every base64url character is legal in chat, with no spaces, so servers don't touch it. Decoding is strict and canonical: no padding, no foreign characters, no stray bits. To find a message in a decorated line like `[VIP] Name » <token>`, we look for runs of base64url characters of the right length, examining at most 64 per line. v0.2 replaces this with a wordlist.

## D7. Sender binding and replay protection
- If the server names the sender (player chat), that UUID must equal the UUID inside the payload. Otherwise we drop the message silently and the original line stays. This stops someone without the key from reposting a friend's ciphertext under their own name.
- **Freshness:** the timestamp must be within ±5 minutes of our clock. **Replay:** we remember each nonce for 10 minutes, up to 4096 entries. Why 10 minutes is enough is explained in `ReplayGuard`. If chat floods past 4096 entries, the oldest are dropped. That's a deliberate trade-off to keep memory bounded.
- **Limit (group key):** anyone holding the key can claim to be any key holder. Real per-sender authentication needs Ed25519 signatures, planned for v0.3. For lines that arrive as system messages, the server doesn't tell us the sender, so the message is shown with an orange badge and a hover note saying so.

## D8. Fail-closed sending
Once a message is meant to be encrypted (it starts with the prefix, or encrypt-all mode is on), the plaintext is always cancelled. This holds even with no key, a message that's too long, or an exception. The player sees a red error, and the text stays in chat history (Up arrow).

## D9. Key handling (v0.1)
- Keys are 256-bit random, from `SecureRandom`. The export format is `murmur-key-v1:` + base64url(key + 4-byte checksum). The checksum only catches typos.
- **Keys move only through the clipboard.** Fabric forwards client commands it can't parse to the server, so a key typed as an argument could leak if the command had a typo. Importing a key clears the clipboard.
- For now the key is stored in `config/murmur.json`, as the plan allows for v0.1. The file is written atomically, and on POSIX systems its permissions are rw-------. An unreadable config is moved aside, never overwritten, because it may contain the key. **v0.4 moves the key to an encrypted keystore.**
- Key bytes are wiped when replaced. This is best effort: the JVM may keep transient copies.
- The fingerprint is 10 HKDF-derived bytes shown as `XXXX-XXXX-XXXX-XXXX-XXXX`. It's safe to say aloud.

## D10. Display safety
Decrypted text and names go through a sanitizer. It removes `§` (formatting codes), control characters and DEL, which is the same character set Minecraft itself rejects, and caps the length at 256. Text is shown with `Component.literal`, so key holders can't inject click events or formatting.

## D11. Encrypt-all mode isn't saved
Each session starts in plain mode. That way, nobody is surprised by sending gibberish after restarting the game. The toggle key is unbound by default to avoid conflicts. Set it in Options > Controls.

## D12. Deferred to later phases
- Passphrase-derived keys with Argon2id need BouncyCastle or a native library, so they come in v0.4 with the keystore.
- Wordlist encoding, compression, padding buckets and chunking come in v0.2. Contacts, X25519 and Ed25519 come in v0.3.
