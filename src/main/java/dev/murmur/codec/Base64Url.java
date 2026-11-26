package dev.murmur.codec;

import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/**
 * Strict, canonical base64url without padding (RFC 4648 section 5). Alphabet: A-Z a-z 0-9 - _
 * All of these are legal Minecraft chat characters and contain no spaces, so the server never alters them.
 * Temporary v0.1 transport encoding; v0.2 replaces it with a wordlist codec.
 */
public final class Base64Url {
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private Base64Url() {
	}

	public static String encode(byte[] data) {
		return ENCODER.encodeToString(data);
	}

	/** Number of characters needed to encode {@code bytes} bytes. */
	public static int encodedLength(int bytes) {
		return (bytes * 4 + 2) / 3;
	}

	/** Largest byte count whose encoding fits in {@code chars} characters. */
	public static int maxBytesFor(int chars) {
		return (chars * 3) / 4;
	}

	public static boolean isAlphabet(char c) {
		return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_';
	}

	/** Decodes; rejects padding, foreign characters, impossible lengths and non-canonical encodings. */
	public static Optional<byte[]> decode(String text) {
		if (text == null || text.isEmpty() || text.length() % 4 == 1) {
			return Optional.empty();
		}
		for (int i = 0; i < text.length(); i++) {
			if (!isAlphabet(text.charAt(i))) {
				return Optional.empty();
			}
		}
		try {
			byte[] out = DECODER.decode(text);
			// Reject encodings with non-zero unused trailing bits, so each byte string has one text form.
			if (!ENCODER.encodeToString(out).equals(text)) {
				Arrays.fill(out, (byte) 0);
				return Optional.empty();
			}
			return Optional.of(out);
		} catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}
}
