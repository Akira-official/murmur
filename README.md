# Murmur: client-side encrypted chat (Fabric, Minecraft 26.3)

You type a normal message. Murmur encrypts it and sends random-looking text to global chat. Friends who have Murmur and your key see the original message, marked with an **[E2E]** badge. Everyone else just sees gibberish. There's no server plugin; the server only ever sees ordinary chat text.

> ⚠️ **Check the server's rules first.** Many servers ban or auto-moderate obfuscated chat, and moderators who review reports will only see gibberish. Murmur has no features meant to get around moderation.

## Install
1. Install Fabric Loader 0.20.1 or newer for Minecraft 26.3, plus Fabric API.
2. Put `murmur-<version>.jar` in your `mods/` folder.

## Quick start
1. One friend runs `/murmur key generate`, then `/murmur key export`. The key is now on their clipboard.
2. They send it to the others **outside Minecraft**, for example in a private DM. Never send it in game chat.
3. Each friend copies the key and runs `/murmur key import`.
4. Everyone compares the fingerprint from `/murmur key fingerprint` by voice. If they all match, you're set up.
5. Chat:
   - `@e hello` encrypts just that one message.
   - `/murmur on` (or your bound toggle key) encrypts everything; `/murmur off` turns it back off.

| Command | What it does |
|---|---|
| `/murmur` | Shows the current status |
| `/murmur on`, `off`, `toggle` | Turns encrypt-every-message mode on or off. It always starts off when you launch the game. |
| `/murmur display replace` or `both` | `replace` hides the gibberish line; `both` keeps it |
| `/murmur key generate [confirm]` | Creates a new random 256-bit key |
| `/murmur key import [confirm]` | Imports a key from your clipboard, then clears the clipboard |
| `/murmur key export` | Copies your key to the clipboard |
| `/murmur key fingerprint` | Shows a short code you can safely compare with friends |
| `/murmur key remove confirm` | Deletes the key from this computer |

The toggle key is unbound by default. Set it in **Options → Controls → Murmur**.

## Security model
- **Encryption:** AES-256-GCM with a fresh random nonce for every message. Sub-keys are derived with HKDF-SHA256. Everything uses only the JDK's built-in crypto, with no custom ciphers.
- **Disguise:** the output has no fixed prefix or marker. Even the same message encrypts differently every time.
- **Tampering:** any change to a message, or the wrong key, means it's silently ignored and the original line stays.
- **Sender check:** the author's identity is inside the encrypted message, and it must match the sender the server reports. Messages older than 5 minutes, and replays of earlier messages, are rejected.
- **No accidental plaintext:** if a message can't be encrypted (no key, too long, an error), **nothing is sent**.
- Keys are never sent in chat and never written to logs.

## Known limitations (v0.1)
- **Message length:** at most **135 bytes** of text per message. Longer messages are refused, not sent. Multi-part messages are coming in v0.2.
- **Shared key:** everyone shares one group key, so any key holder could pretend to be another key holder. Per-person signatures are coming in v0.3.
- **Plugin-reformatted chat:** on some servers, plugins resend chat as system lines and the server doesn't say who sent it. Those messages get an orange badge.
- **Key storage:** the key is stored unencrypted in `config/murmur.json` for now. An encrypted keystore is coming in v0.4. Keep that file private.
- **Metadata is visible:** who talks, when, how often, and roughly how long each message is.
- **No forward secrecy:** if the key leaks, past captured messages can be read.
- **Both sides need it:** everyone needs the mod and the same key.

## Building
```
./gradlew build      # also runs the unit tests
./gradlew runClient  # dev client
```
Requires JDK 25. Design notes are in `DECISIONS.md`, and the manual test checklist is in `TESTING.md`.
