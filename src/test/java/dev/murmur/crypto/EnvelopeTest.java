package dev.murmur.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EnvelopeTest {
	private final SecureRandom random = new SecureRandom();
	private final GroupKey key = GroupKey.generate(random);
	private final UUID alice = UUID.randomUUID();

	private ChatPayload payload(String text) {
		return new ChatPayload(alice, 1_700_000_000_000L, text);
	}

	@Test
	void roundTrip() {
		for (String text : new String[] {"", "hi", "héllo wörld ✓ 日本語 🙂", "x".repeat(135)}) {
			byte[] wire = Envelope.seal(key, payload(text), random);
			assertEquals(Envelope.OVERHEAD_BYTES + text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, wire.length);
			ChatPayload out = Envelope.open(key, wire).orElseThrow();
			assertEquals(text, out.text());
			assertEquals(alice, out.sender());
			assertEquals(1_700_000_000_000L, out.timestampMs());
		}
	}

	@Test
	void everySingleBitFlipIsRejected() {
		byte[] wire = Envelope.seal(key, payload("attack at dawn"), random);
		for (int i = 0; i < wire.length; i++) {
			for (int bit = 0; bit < 8; bit++) {
				byte[] tampered = wire.clone();
				tampered[i] ^= (byte) (1 << bit);
				assertTrue(Envelope.open(key, tampered).isEmpty(), "flip at byte " + i + " bit " + bit);
			}
		}
	}

	@Test
	void truncationAndExtensionAreRejected() {
		byte[] wire = Envelope.seal(key, payload("hello"), random);
		for (int len = 0; len < wire.length; len++) {
			assertTrue(Envelope.open(key, Arrays.copyOf(wire, len)).isEmpty(), "truncated to " + len);
		}
		assertTrue(Envelope.open(key, Arrays.copyOf(wire, wire.length + 1)).isEmpty());
	}

	@Test
	void wrongKeyIsRejectedAtTagAndAtDecrypt() {
		GroupKey other = GroupKey.generate(random);
		byte[] wire = Envelope.seal(key, payload("secret"), random);
		assertFalse(Envelope.tagMatches(other, wire));
		assertTrue(Envelope.open(other, wire).isEmpty());
	}

	@Test
	void samePlaintextGivesDifferentCiphertextAndNonce() {
		Set<String> wires = new HashSet<>();
		Set<String> nonces = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			byte[] wire = Envelope.seal(key, payload("same message"), random);
			wires.add(Arrays.toString(wire));
			nonces.add(Arrays.toString(Envelope.nonceOf(wire)));
		}
		assertEquals(1000, wires.size());
		assertEquals(1000, nonces.size());
	}

	@Test
	void forgedTagWithoutKeyCannotDecrypt() {
		// An attacker who copies a valid header onto different ciphertext still fails GCM.
		byte[] a = Envelope.seal(key, payload("aaaa"), random);
		byte[] b = Envelope.seal(key, payload("bbbb"), random);
		byte[] spliced = a.clone();
		System.arraycopy(b, Envelope.HEADER_BYTES, spliced, Envelope.HEADER_BYTES, b.length - Envelope.HEADER_BYTES);
		assertTrue(Envelope.tagMatches(key, spliced));
		assertTrue(Envelope.open(key, spliced).isEmpty());
	}

	@Test
	void fuzzRandomInputNeverThrows() {
		Random fuzz = new Random(12345);
		for (int i = 0; i < 20_000; i++) {
			byte[] junk = new byte[fuzz.nextInt(300)];
			fuzz.nextBytes(junk);
			assertTrue(Envelope.open(key, junk).isEmpty());
		}
		assertTrue(Envelope.open(key, null).isEmpty());
	}

	@Test
	void nonceIsCopied() {
		byte[] wire = Envelope.seal(key, payload("x"), random);
		byte[] nonce = Envelope.nonceOf(wire);
		assertArrayEquals(Arrays.copyOf(wire, Envelope.NONCE_BYTES), nonce);
		nonce[0] ^= 1;
		assertTrue(Envelope.open(key, wire).isPresent());
	}

	@Test
	void destroyedKeyFailsClosed() {
		GroupKey k = GroupKey.generate(random);
		byte[] wire = Envelope.seal(k, payload("x"), random);
		k.close();
		assertEquals(Optional.empty(), Envelope.open(k, wire));
	}

	@Test
	void payloadToStringRedactsText() {
		assertFalse(payload("top secret").toString().contains("top secret"));
	}
}
