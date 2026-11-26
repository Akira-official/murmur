package dev.murmur.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.crypto.ChatPayload;
import dev.murmur.crypto.GroupKey;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CodecTest {
	private final SecureRandom random = new SecureRandom();
	private final GroupKey key = GroupKey.generate(random);
	private final UUID sender = UUID.randomUUID();

	private String encodeOk(String text) {
		var result = MessageCodec.encode(key, new ChatPayload(sender, System.currentTimeMillis(), text), random);
		return assertInstanceOf(MessageCodec.EncodeResult.Ok.class, result).line();
	}

	@Test
	void base64RoundTripAndStrictness() {
		Random r = new Random(7);
		for (int len = 0; len < 200; len++) {
			byte[] data = new byte[len];
			r.nextBytes(data);
			String s = Base64Url.encode(data);
			assertEquals(Base64Url.encodedLength(len), s.length());
			if (len > 0) {
				assertArrayEquals(data, Base64Url.decode(s).orElseThrow());
			}
		}
		assertTrue(Base64Url.decode("AAA=").isEmpty(), "padding rejected");
		assertTrue(Base64Url.decode("AA+A").isEmpty(), "non-url alphabet rejected");
		assertTrue(Base64Url.decode("A").isEmpty(), "impossible length rejected");
		assertTrue(Base64Url.decode("AB").isEmpty(), "non-canonical trailing bits rejected");
		assertTrue(Base64Url.decode("AQ").isPresent());
	}

	@Test
	void maxSizesFitTheChatLimit() {
		assertEquals(192, MessageCodec.MAX_WIRE_BYTES);
		assertEquals(135, MessageCodec.MAX_TEXT_BYTES);
		String line = encodeOk("x".repeat(MessageCodec.MAX_TEXT_BYTES));
		assertTrue(line.length() <= ChatText.MAX_CHAT_LENGTH);
		var tooLong = MessageCodec.encode(key, new ChatPayload(sender, 0, "x".repeat(MessageCodec.MAX_TEXT_BYTES + 1)), random);
		assertInstanceOf(MessageCodec.EncodeResult.TooLong.class, tooLong);
		var empty = MessageCodec.encode(key, new ChatPayload(sender, 0, "   "), random);
		assertInstanceOf(MessageCodec.EncodeResult.Empty.class, empty);
	}

	@Test
	void decodesFromDecoratedServerLines() {
		String line = encodeOk("meet at spawn");
		for (String decorated : List.of(line, "<Steve> " + line, "[VIP] Steve » " + line, "Steve: " + line + " ",
				"[12:00] <Steve_99> " + line)) {
			var decoded = MessageCodec.decode(key, decorated).orElseThrow(() -> new AssertionError(decorated));
			assertEquals("meet at spawn", decoded.payload().text());
			assertEquals(sender, decoded.payload().sender());
		}
	}

	@Test
	void outsidersAndGarbageDecodeToNothing() {
		String line = encodeOk("hidden");
		assertTrue(MessageCodec.decode(GroupKey.generate(random), line).isEmpty());
		assertTrue(MessageCodec.decode(key, "hello everyone, how are you?").isEmpty());
		assertTrue(MessageCodec.decode(key, "").isEmpty());
		assertTrue(MessageCodec.decode(key, null).isEmpty());
		Random r = new Random(99);
		for (int i = 0; i < 5000; i++) {
			StringBuilder sb = new StringBuilder();
			int len = r.nextInt(300);
			for (int j = 0; j < len; j++) {
				sb.append((char) (32 + r.nextInt(95)));
			}
			assertTrue(MessageCodec.decode(key, sb.toString()).isEmpty());
		}
		// Mutated real tokens.
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			String mutated = line.substring(0, i) + (c == 'a' ? 'b' : 'a') + line.substring(i + 1);
			assertTrue(MessageCodec.decode(key, mutated).isEmpty(), "mutation at " + i);
		}
	}

	@Test
	void identicalMessagesShareNoVisiblePrefix() {
		// Statistical sanity: with no fixed marker, 3-char prefixes of 1000 encodings should be almost all distinct.
		Set<String> prefixes = new HashSet<>();
		Set<String> lines = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			String line = encodeOk("same text every time");
			prefixes.add(line.substring(0, 3));
			lines.add(line);
		}
		assertEquals(1000, lines.size());
		assertTrue(prefixes.size() > 950, "distinct prefixes: " + prefixes.size());
	}

	@Test
	void candidateTokensBoundsWork() {
		assertEquals(List.of("abcdef"), ChatText.candidateTokens("<a> abcdef !", 4, 10));
		assertTrue(ChatText.candidateTokens("x".repeat(5000), 1, 10).isEmpty());
		assertTrue(ChatText.candidateTokens(" ".repeat(10000), 1, 10).isEmpty());
	}

	@Test
	void sanitizerStripsFormattingAndControls() {
		// The section sign is removed, so "c" is left as plain text instead of becoming a color code.
		assertEquals("credtext", ChatText.sanitizeForDisplay("§cred\u0000text\u007f"));
		assertEquals("ok ✓ 🙂", ChatText.sanitizeForDisplay("  ok ✓ 🙂\n"));
		assertTrue(ChatText.sanitizeForDisplay("y".repeat(1000)).length() <= ChatText.MAX_CHAT_LENGTH);
	}
}
