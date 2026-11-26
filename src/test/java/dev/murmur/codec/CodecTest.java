package dev.murmur.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.GroupKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CodecTest {
	private final SecureRandom random = new SecureRandom();
	private final ChannelKeys channel = GroupKey.generate(random).channel("group");
	private final UUID sender = UUID.randomUUID();

	private List<String> encodeOk(String text, LineFormat format) {
		var result = MessageCodec.encode(channel, sender, System.currentTimeMillis(), text, null, format, 16, random);
		return assertInstanceOf(MessageCodec.EncodeResult.Ok.class, result).lines();
	}

	/** Full receive path through the reassembler, frames possibly shuffled. */
	private Optional<String> receive(List<String> lines) {
		Reassembler r = new Reassembler(64, 65536, 60_000);
		for (String line : lines) {
			var hit = MessageCodec.findFrame(List.of(channel), line);
			if (hit.isEmpty()) {
				return Optional.empty();
			}
			var res = r.accept(new Reassembler.Key(channel.idHex(), sender.toString(), hit.get().frame().msgId()),
					hit.get().frame(), 0);
			if (res instanceof Reassembler.Result.Complete c) {
				return MessageCodec.open(channel, c.blob(), List.of(sender)).map(MessageCodec.Message::text);
			}
		}
		return Optional.empty();
	}

	@Test
	void base64RoundTripAndStrictness() {
		Random r = new Random(7);
		for (int len = 1; len < 200; len++) {
			byte[] data = new byte[len];
			r.nextBytes(data);
			String s = Base64Url.encode(data);
			assertEquals(Base64Url.encodedLength(len), s.length());
			assertArrayEquals(data, Base64Url.decode(s).orElseThrow());
		}
		assertTrue(Base64Url.decode("AAA=").isEmpty());
		assertTrue(Base64Url.decode("AA+A").isEmpty());
		assertTrue(Base64Url.decode("A").isEmpty());
		assertTrue(Base64Url.decode("AB").isEmpty(), "non-canonical trailing bits");
	}

	@Test
	void wordsRoundTripForValidSizes() {
		Random r = new Random(3);
		for (int n = 1; n <= 76; n++) {
			if (n % 3 == 2) {
				continue;
			}
			byte[] data = new byte[n];
			r.nextBytes(data);
			String text = LineFormat.encodeWords(data);
			assertTrue(text.matches("[a-z]{4}( [a-z]{4})*"));
			assertArrayEquals(data, LineFormat.decodeWords(List.of(text.split(" "))).orElseThrow());
		}
		byte[] full = new byte[76];
		r.nextBytes(full);
		assertTrue(LineFormat.encodeWords(full).length() <= ChatText.MAX_CHAT_LENGTH);
	}

	@Test
	void roundTripBothFormatsAllLengths() {
		Random r = new Random(11);
		for (LineFormat f : LineFormat.values()) {
			for (int len : new int[] {1, 5, 20, 60, 120, 200, 256}) {
				StringBuilder sb = new StringBuilder();
				for (int i = 0; i < len; i++) {
					sb.append((char) ('a' + r.nextInt(26)));
				}
				String text = sb.toString();
				List<String> lines = encodeOk(text, f);
				for (String line : lines) {
					assertTrue(line.length() <= ChatText.MAX_CHAT_LENGTH, f + " line too long");
				}
				assertEquals(Optional.of(text), receive(lines), f + " len " + len);
			}
		}
	}

	@Test
	void unicodeAndCompressionRoundTrip() {
		String text = "héllo wörld ✓ 日本語 🙂 ".repeat(5).strip();
		for (LineFormat f : LineFormat.values()) {
			assertEquals(Optional.of(text), receive(encodeOk(text, f)));
		}
	}

	@Test
	void outOfOrderAndDuplicateFramesReassemble() {
		String text = "x".repeat(10) + "the quick brown fox jumps over the lazy dog 0123456789".repeat(4);
		List<String> lines = new ArrayList<>(encodeOk(text, LineFormat.WORDS));
		assertTrue(lines.size() > 1, "should need several frames");
		Collections.shuffle(lines, new Random(1));
		List<String> withDupes = new ArrayList<>(lines);
		withDupes.add(1, lines.get(0));
		assertEquals(Optional.of(text), receive(withDupes));
	}

	@Test
	void decodesFromDecoratedServerLines() {
		for (LineFormat f : LineFormat.values()) {
			String line = encodeOk("meet at spawn", f).get(0);
			for (String decorated : List.of(line, "<Steve> " + line, "[VIP] Steve » " + line, "babe " + line,
					"<baba> " + line + " ")) {
				assertEquals(Optional.of("meet at spawn"), receive(List.of(decorated)), f + ": " + decorated);
			}
		}
	}

	@Test
	void paddingBucketsHideLength() {
		Set<Integer> sizes = new HashSet<>();
		for (int len = 1; len <= 20; len++) {
			sizes.add(encodeOk("y".repeat(len) + "z", LineFormat.COMPACT).get(0).length());
		}
		assertEquals(1, sizes.size(), "short messages must all pad to the same line length");
	}

	@Test
	void tooLongIsRefused() {
		var result = MessageCodec.encode(channel, sender, 0, randomText(3000), null, LineFormat.WORDS, 4, random);
		assertInstanceOf(MessageCodec.EncodeResult.TooLong.class, result);
		assertInstanceOf(MessageCodec.EncodeResult.Empty.class,
				MessageCodec.encode(channel, sender, 0, "  ", null, LineFormat.WORDS, 4, random));
	}

	@Test
	void outsidersAndGarbageFindNothing() {
		ChannelKeys other = GroupKey.generate(random).channel("other");
		for (LineFormat f : LineFormat.values()) {
			String line = encodeOk("hidden", f).get(0);
			assertTrue(MessageCodec.findFrame(List.of(other), line).isEmpty());
		}
		Random r = new Random(99);
		for (int i = 0; i < 3000; i++) {
			StringBuilder sb = new StringBuilder();
			int len = r.nextInt(300);
			for (int j = 0; j < len; j++) {
				sb.append((char) (32 + r.nextInt(95)));
			}
			assertTrue(MessageCodec.findFrame(List.of(channel), sb.toString()).isEmpty());
		}
		Wordlist wl = Wordlist.get();
		for (int i = 0; i < 2000; i++) {
			StringBuilder sb = new StringBuilder();
			int words = 30 + r.nextInt(25);
			for (int j = 0; j < words; j++) {
				sb.append(j == 0 ? "" : " ").append(wl.word(r.nextInt(Wordlist.SIZE)));
			}
			assertTrue(MessageCodec.findFrame(List.of(channel), sb.toString()).isEmpty());
		}
		assertTrue(MessageCodec.findFrame(List.of(channel), null).isEmpty());
	}

	@Test
	void mutatedLinesAreRejected() {
		String line = encodeOk("hidden", LineFormat.COMPACT).get(0);
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			String m = line.substring(0, i) + (c == 'a' ? 'b' : 'a') + line.substring(i + 1);
			assertTrue(receive(List.of(m)).isEmpty(), "mutation at " + i);
		}
	}

	@Test
	void identicalMessagesShareNoVisibleStructure() {
		for (LineFormat f : LineFormat.values()) {
			Set<String> prefixes = new HashSet<>();
			Set<String> lines = new HashSet<>();
			for (int i = 0; i < 1000; i++) {
				String line = encodeOk("same text every time", f).get(0);
				prefixes.add(line.substring(0, f == LineFormat.WORDS ? 9 : 3));
				lines.add(line);
			}
			assertEquals(1000, lines.size());
			assertTrue(prefixes.size() > 950, f + " distinct prefixes: " + prefixes.size());
		}
	}

	@Test
	void byteFrequenciesLookUniform() {
		// Chi-square sanity on frame bytes of 1000 identical messages (255 dof; 99.9% critical ~ 330).
		long[] counts = new long[256];
		long total = 0;
		for (int i = 0; i < 1000; i++) {
			byte[] frame = Base64Url.decode(encodeOk("aaaaaaaa", LineFormat.COMPACT).get(0)).orElseThrow();
			for (byte b : frame) {
				counts[b & 0xFF]++;
				total++;
			}
		}
		double expected = total / 256.0;
		double chi = 0;
		for (long c : counts) {
			chi += (c - expected) * (c - expected) / expected;
		}
		assertTrue(chi < 360, "chi-square " + chi);
	}

	@Test
	void compressorIsStrictAndBounded() {
		byte[] data = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa".repeat(100).getBytes(StandardCharsets.UTF_8);
		byte[] z = Compressor.deflate(data);
		assertArrayEquals(data, Compressor.inflate(z, data.length).orElseThrow());
		assertTrue(Compressor.inflate(z, data.length - 1).isEmpty(), "output cap enforced");
		byte[] trailing = java.util.Arrays.copyOf(z, z.length + 1);
		assertTrue(Compressor.inflate(trailing, 1 << 20).isEmpty(), "trailing junk rejected");
		Random r = new Random(4);
		for (int i = 0; i < 2000; i++) {
			byte[] junk = new byte[r.nextInt(200)];
			r.nextBytes(junk);
			Compressor.inflate(junk, 4096);
		}
	}

	@Test
	void candidateTokensBounded() {
		assertEquals(List.of("abcdef"), ChatText.candidateTokens("<a> abcdef !", 4, 10));
		assertTrue(ChatText.candidateTokens("x".repeat(5000), 1, 10).isEmpty());
	}

	@Test
	void sanitizerStripsFormattingAndControls() {
		assertEquals("credtext", ChatText.sanitizeForDisplay("§cred\u0000text\u007f"));
		assertEquals("ok ✓ 🙂", ChatText.sanitizeForDisplay("  ok ✓ 🙂\n"));
	}

	private static String randomText(int n) {
		Random r = new Random(n);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < n; i++) {
			sb.append((char) (0x4E00 + r.nextInt(2000)));
		}
		return sb.toString();
	}
}
