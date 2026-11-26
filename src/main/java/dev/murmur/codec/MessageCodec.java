package dev.murmur.codec;

import dev.murmur.crypto.ChatPayload;
import dev.murmur.crypto.Envelope;
import dev.murmur.crypto.GroupKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;

/**
 * Turns a plaintext message into one chat line and back. v0.1: a single base64url token per message.
 * Pure Java, unit-tested without the game.
 */
public final class MessageCodec {
	/** Max wire bytes such that the encoded token fits in one chat message. */
	public static final int MAX_WIRE_BYTES = Base64Url.maxBytesFor(ChatText.MAX_CHAT_LENGTH);
	/** Max UTF-8 bytes of plaintext per message in v0.1. */
	public static final int MAX_TEXT_BYTES = Envelope.maxTextBytes(MAX_WIRE_BYTES);
	public static final int MIN_TOKEN_CHARS = Base64Url.encodedLength(Envelope.MIN_WIRE_BYTES);
	public static final int MAX_TOKEN_CHARS = ChatText.MAX_CHAT_LENGTH;

	public sealed interface EncodeResult {
		record Ok(String line) implements EncodeResult {
		}

		record TooLong(int textBytes, int maxBytes) implements EncodeResult {
		}

		record Empty() implements EncodeResult {
		}
	}

	/** A successfully decoded message plus the nonce used for replay protection. */
	public record Decoded(ChatPayload payload, byte[] nonce) {
	}

	private MessageCodec() {
	}

	public static EncodeResult encode(GroupKey key, ChatPayload payload, SecureRandom random) {
		if (payload.text().isBlank()) {
			return new EncodeResult.Empty();
		}
		int textBytes = payload.text().getBytes(StandardCharsets.UTF_8).length;
		if (textBytes > MAX_TEXT_BYTES) {
			return new EncodeResult.TooLong(textBytes, MAX_TEXT_BYTES);
		}
		byte[] wire = Envelope.seal(key, payload, random);
		String line = Base64Url.encode(wire);
		if (line.length() > ChatText.MAX_CHAT_LENGTH) {
			// Cannot happen given the checks above; fail closed rather than send something the server trims.
			throw new IllegalStateException("encoded message exceeds chat limit");
		}
		return new EncodeResult.Ok(line);
	}

	/** Scans a chat line for an envelope readable with {@code key}. Never throws. */
	public static Optional<Decoded> decode(GroupKey key, String line) {
		try {
			for (String token : ChatText.candidateTokens(line, MIN_TOKEN_CHARS, MAX_TOKEN_CHARS)) {
				Optional<byte[]> wire = Base64Url.decode(token);
				if (wire.isEmpty() || !Envelope.tagMatches(key, wire.get())) {
					continue;
				}
				Optional<ChatPayload> payload = Envelope.open(key, wire.get());
				if (payload.isPresent()) {
					return Optional.of(new Decoded(payload.get(), Envelope.nonceOf(wire.get())));
				}
			}
		} catch (RuntimeException e) {
			// Defensive: malformed input must never propagate.
		}
		return Optional.empty();
	}
}
