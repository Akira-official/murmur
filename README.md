<div align="center">

<img src="src/main/resources/assets/murmur/icon.png" width="96" alt="Murmur icon: a speech bubble with a padlock">

# Murmur

**End-to-end encrypted chat for Minecraft. Client-side only, no server plugin.**

Minecraft 26.3 and 26.4 · Fabric · Java 25 · MIT · Beta

</div>

![The same chat twice: readable with the key, random characters without it](docs/images/comparison.png)

You type a normal message. Murmur encrypts it on your computer and sends random-looking text to chat. Friends with Murmur and the right key see your message. Everyone else, including the server, sees gibberish.

> [!WARNING]
> **Check the server's rules first.** Many servers ban or auto-moderate unreadable chat, and moderators can't read it when handling a report. Murmur has no features for getting around moderation.

> [!NOTE]
> **This is a beta.** The automated tests run in the real game, but it hasn't been tested between two real players or on a server that requires signed chat. The security design hasn't been reviewed by an outside expert.

## Features

- **Group chat** with a shared key, and **private messages** only one friend can read
- **Signed messages**, so nobody can fake a message from one of your contacts
- **Keys encrypted on disk** with your master password
- **Fails safe:** if a message can't be encrypted, it isn't sent
- **Two looks** for encrypted text: random characters, or made-up words like `kabo zemi rotu`
- Decrypted messages are kept out of Minecraft's log file

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer and [Fabric API](https://modrinth.com/mod/fabric-api).
2. Download the Murmur jar from this repository's **Releases** page and put it in your `mods` folder. Skip the `-sources` jar.

## Set up

1. In game, type `/murmur setup` and choose a master password. **It can't be recovered**, so don't lose it.
2. Pick how you want to talk:

**Group chat.** One person opens `/murmur menu` → **Group keys** → **Generate new key** → **Copy sending key** and sends it to friends *outside Minecraft*. Each friend copies it and clicks **Import from clipboard**. Compare the fingerprint by voice.

**Private messages.** Each of you opens **Contacts** → **Copy my identity** and sends it to the other, who clicks **Import from clipboard**. Read your fingerprints to each other on a call, and press **Verify** if they match.

<p align="center">
<img src="docs/images/menu.png" width="49%" alt="Murmur main menu">
<img src="docs/images/contacts.png" width="49%" alt="Contacts screen with a verified contact">
<img src="docs/images/keys.png" width="49%" alt="Group keys screen">
<img src="docs/images/settings.png" width="49%" alt="Settings screen">
</p>

## Chat

| Type this | Who can read it |
|---|---|
| `@e meet at spawn` | Everyone with the group key |
| `@>Alex where are you?` | Only Alex |
| anything, after `/murmur on` | Everyone with the group key |

A label at the top left shows whether your chat is being encrypted. Type `/murmur unlock` each time you start Minecraft.

If you mistype a prefix (`@ehi`), or use `/msg` while everything should be encrypted, Murmur holds the text back. Send it again within 15 seconds if you really want it in plain text.

| Badge | Meaning |
|---|---|
| 🟢 `[E2E]` / `[DM]` green | From a contact you verified, or from you |
| 🔵 `[E2E]` / `[DM]` aqua | From a contact you haven't verified yet |
| 🟡 `[E2E?]` gold | Not a contact. Anyone with the group key could have written it. |

<details>
<summary><b>All commands</b></summary>

| Command | What it does |
|---|---|
| `/murmur` | Shows the current status |
| `/murmur menu`, `settings` | Opens the main menu or settings |
| `/murmur setup`, `unlock`, `lock` | Creates, opens or closes your keystore |
| `/murmur on`, `off`, `toggle` | Encrypts everything you type, or stops |
| `/murmur key` | Opens the group keys screen. Also `generate`, `rotate`, `import`, `export`, `fingerprint` |
| `/murmur id export`, `id fingerprint` | Copies or shows your identity |
| `/murmur contacts` | Opens the contacts screen |
| `/murmur contact import`, `list`, `verify <name>`, `unverify <name>`, `remove <name>` | Manages contacts |

You can also bind keys for the menu and for encrypt-all in **Options → Controls**.

</details>

## How it works

```mermaid
flowchart LR
    A[Your message] --> B[Compress and pad]
    B --> C[Sign: Ed25519<br>Encrypt: AES-256-GCM]
    C --> D[Split and disguise]
    D --> S[(Server sees<br>only gibberish)]
    S --> E[Recognise and rejoin]
    E --> F[Decrypt, check signature<br>and freshness]
    F --> G[Friend reads it]
```

Everything is built from standard cryptography: AES-256-GCM, HKDF-SHA256, X25519 and Ed25519 from Java itself, and Argon2id from BouncyCastle.

- [Research paper (PDF, 7 pages)](docs/Murmur_Research_Paper.pdf): the full design, with plain-English summaries
- [DECISIONS.md](DECISIONS.md): why each choice was made
- [TESTING.md](TESTING.md): what is tested, and the security checklist
- [CHANGELOG.md](CHANGELOG.md)

## What it can't do

- **Hide that you're talking.** Who writes, when, how often and roughly how much is still visible.
- **Protect old messages if a key leaks.** Someone who recorded the chat could then read them.
- **Encrypt commands.** `/msg` is never encrypted; use `@>name`.
- **Protect you from your own PC.** Other installed mods can see what you type before it is encrypted.
- **Recover a forgotten master password.** You would have to set up again.

## Build it yourself

Needs JDK 25.

```
./gradlew build               # compiles and runs the unit tests; the jar lands in build/libs
./gradlew runClientGameTest   # starts the real game and tests everything end to end
```

To build against 26.3, add `-Pminecraft_version=26.3 -Pfabric_api_version=0.170.0+26.3`.

## License

[MIT](LICENSE). Not affiliated with Mojang or Microsoft.
