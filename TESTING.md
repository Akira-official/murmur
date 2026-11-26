# Manual in-game test checklist

Automated tests (`./gradlew test`, 33 tests) cover the crypto and codec. The checks below need real game clients.

## Setup
You need three clients: **A** and **B** have Murmur and the same key, **C** has no Murmur (or a different key). Run them on a vanilla 26.3 server.

## Phase 0
- [x] `./gradlew build` passes, including tests with `-Werror`
- [x] The dev client starts, and the log shows `Murmur initialized` (checked 2026-11-26)

## Phase 1: core loop
- [ ] A runs `/murmur key generate` and `/murmur key export`. B runs `/murmur key import`, and both see the same fingerprint.
- [ ] A sends `@e hello`. B sees `[E2E] <A> hello`, C sees one line of base64 gibberish, and A sees their own decrypted message.
- [ ] A sends the same text twice. C sees two completely different lines.
- [ ] A runs `/murmur on` and sends normal messages. They're encrypted. After `/murmur off`, messages are plain again.
- [ ] A sends 136+ bytes with `@e`. A red error appears, nothing reaches the server, and Up arrow brings the text back.
- [ ] A removes the key and sends `@e test`. A red error appears and nothing is sent.
- [ ] C pastes A's gibberish line into chat (a repost). B ignores it: the sender doesn't match, and the nonce is a replay.
- [ ] `/murmur display both` shows the gibberish line plus the decrypted line.
- [ ] Hovering over `[E2E]` shows the fingerprint, the send time, and the sender check.
- [ ] Bind the toggle key in Controls, press it, and see the action-bar ON/OFF message.
- [ ] Disconnect and reconnect, and switch between servers. No errors, and the key persists.

## Secure-chat matrix (record results here)
| Server setting | Result |
|---|---|
| `enforce-secure-profile=true` (signed chat) | _to fill in_ |
| `enforce-secure-profile=false` | _to fill in_ |
| A server with a chat-formatting plugin (system lines) | _to fill in; expect the orange badge_ |

## Robustness
- [ ] Spam normal chat and long messages from C while B is connected. No lag, no errors in the log.
- [ ] Search the logs for the key and plaintext (`grep -ri "murmur-key-v1" logs/`). Nothing should be found.
