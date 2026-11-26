# Changelog

## 0.1.0 (Phase 0 + Phase 1)
- Fabric mod scaffold for Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.167.0 and Java 25. The mod is client-only and uses no mixins.
- Pure-Java `crypto` package:
  - HKDF-SHA256, tested against RFC 5869 vectors
  - Group keys with purpose-separated sub-keys
  - AES-256-GCM Envelope v1 with random nonces and an HMAC disguise tag, so there are no fixed bytes on the wire
  - A bounded replay guard
- `codec` package:
  - Strict canonical base64url encoding
  - Finding encrypted tokens inside decorated server chat lines
  - A display sanitizer
- Chat integration:
  - The `@e ` prefix encrypts one message, and encrypt-all mode encrypts everything (`/murmur on|off|toggle`, or a key you bind)
  - Sending is fail-closed
  - Decrypted messages show with an `[E2E]` badge and hover details, in replace mode or both mode
- `/murmur key generate|import|export|fingerprint|remove`. Keys move through the clipboard only.
- 33 unit tests:
  - Round trip, wrong key, every single-bit flip, truncation and fuzzing
  - 1000 encryptions of the same message produce 1000 different outputs with no shared prefix
  - Replay and freshness checks, bounded memory
  - Architecture rules: no Minecraft imports in crypto/codec, and no logging of secrets
