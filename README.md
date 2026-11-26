# Murmur: client-side encrypted chat (Fabric, Minecraft 26.3)

You type a normal message. Murmur encrypts it and sends random-looking text to global chat. Friends who have Murmur and the right key see your original message with an **[E2E]** badge. Everyone else, including the server, only sees gibberish.

The server needs no plugin.

> ⚠️ **Check the server's rules before you use this.** Many servers ban or auto-moderate obfuscated chat, and anti-spam can trigger on gibberish. Moderators reviewing a report will only see gibberish too. Murmur has no features for getting around moderation.

## Install
1. Install Fabric Loader 0.20.1 or newer for Minecraft **26.3**, plus **Fabric API**.
2. Put `murmur-1.0.0.jar` into your `mods/` folder. Murmur needs Java 25, which the 26.3 launcher already provides.

## First-time setup (about 2 minutes)
1. **Create your keystore.** In game, type `/murmur setup` and choose a master password (at least 8 characters). This password encrypts your keys on disk. **It can't be recovered**, so don't forget it.
2. **Choose how to talk:**
   - **Group chat** (everyone who has the group key can read it):
     1. One person opens `/murmur menu`, then **Group keys → Generate new key → Copy sending key**.
     2. Send that key to friends **outside Minecraft**, for example in a private DM.
     3. Each friend copies the key, then clicks **Import from clipboard** in their own Group keys screen.
     4. Everyone compares the key fingerprint by voice.
   - **Contacts** (you verify each other personally, and you can send private messages):
     1. Open **Contacts → Copy my identity** and send it to a friend. Your identity isn't secret.
     2. Your friend copies it and clicks **Import from clipboard**.
     3. You both read your fingerprints aloud on a call. If they match, press **Verify**.
3. **Chat.**

| What you type | Who can read it |
|---|---|
| `@e meet at spawn` | Everyone with the group key |
| `@>Steve where are you?` | Only Steve (he must be one of your contacts) |
| anything, with **encrypt-all ON** (`/murmur on` or a key you bind) | Everyone with the group key |

Each time you start Minecraft, type `/murmur unlock`, or open the menu, and enter your master password.

## What the badges mean
Hover over a badge for details.

| Badge | Meaning |
|---|---|
| green `[E2E]` | Signed by a contact you verified, or sent by you |
| aqua `[E2E]` | Signed by a contact you haven't verified yet |
| gold `[E2E?]` | The sender isn't one of your contacts. Anyone with the group key could have written it. |
| purple `[DM]` | A private message between you and one contact |

You'll also see red warnings when Murmur rejects something:
- an impersonation attempt (a bad signature)
- a message that was incomplete or tampered with

## Commands
All of these run on your computer. Nothing is sent to the server.
| Command | |
|---|---|
| `/murmur` | Shows the current status |
| `/murmur menu` | Opens the main screen (keys, contacts, settings, lock) |
| `/murmur setup`, `unlock`, `lock` | Creates, opens, or closes your keystore |
| `/murmur on`, `off`, `toggle` | Turns encrypt-all on or off. It always starts off. |
| `/murmur key` (`generate`, `rotate`, `import`, `export`, `fingerprint`) | Manages group keys. Import and export use the clipboard. |
| `/murmur id export`, `/murmur id fingerprint` | Shares or shows your identity |
| `/murmur contacts` | Opens the contacts screen |
| `/murmur contact import`, `list`, `verify <name>`, `unverify <name>`, `remove <name>` | Manages contacts |
| `/murmur settings` | Changes display, look, prefixes, delay and line limit |

Two key bindings, both unbound by default, can be set in **Options → Controls → Murmur**: *Toggle encrypt-all* and *Open Murmur menu*.

## Settings
- **Display:** either *replace the gibberish* (the default) or *show the decrypted message below the gibberish*.
- **Look:** *random characters* (the default, fewer lines) or *random words*. Words mode takes about 2.5× more lines. Friends can read either style no matter which one you pick.
- **Delay between lines:** default 1100 ms. Long messages are split into several lines, and this delay keeps you under spam limits.
- **Max lines per message:** default 8.
- **Group messages from non-contacts:** show them (marked) or hide them.

## Security model
- **Encryption:** AES-256-GCM with a fresh random nonce for every message. Keys are separated by purpose with HKDF-SHA256. Key agreement uses X25519 and signatures use Ed25519. The keystore password is hashed with Argon2id. All of these are standard, vetted building blocks from the JDK or BouncyCastle; nothing is custom-made.
- **Disguise:** no fixed prefix or marker. The same message looks different every time, and lines are padded to fixed sizes.
- **Integrity:** every message is authenticated. Anything modified, replayed, older than 5 minutes, or carrying a bad signature is discarded.
- **Identity:** the sender's UUID is bound into the encryption, and contacts' messages must carry their Ed25519 signature. That stops anyone from impersonating a verified contact, even someone else who holds the group key.
- **No accidental plaintext:** if anything goes wrong while sending (locked, no key, too long, an error), **nothing is sent** and you see why.
- **Keys at rest:** stored in `config/murmur-keystore.dat`, encrypted with your master password. They're never sent in chat, never typed as command arguments, and never written to logs. Decrypted messages are kept out of `latest.log` as well.
- **No lag:** each chat line costs one fast hash check, and the slow password hashing runs in the background.

## Known limitations
- **Metadata is visible:** who sends messages, when, how often, and roughly how long they are (partly hidden by padding).
- **No forward secrecy:** if a key leaks, an attacker who recorded past messages can read them.
- **Group-key holders can read every group message.** They can't impersonate *contacts*, but they can write as an unknown sender (the gold `[E2E?]` badge). For private conversations, use `@>name`.
- **Both sides need Murmur** plus the shared key, or each other's identities.
- **Servers can still act on the gibberish:** a server that blocks or rewrites it will break messages, and anti-spam may act on it.
- **Losing your master password means losing your keys.** You'd have to set up again and share new keys.
- **Supported version:** Minecraft 26.3 only.

## Building from source
```
./gradlew build             # compiles, runs 67 unit tests, builds build/libs/murmur-1.0.0.jar
./gradlew runClientGameTest # boots the real game and runs the end-to-end test (see TESTING.md)
```
Design notes are in `DECISIONS.md`, the version history is in `CHANGELOG.md`, and the test plan and security checklist are in `TESTING.md`.

License: MIT.
