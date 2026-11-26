package dev.murmur.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MessageCryptoTest {
	private final SecureRandom random = new SecureRandom();
	private final ChannelKeys channel = GroupKey.generate(random).channel("test");
	private final UUID alice = UUID.randomUUID();
	private final UUID bob = UUID.randomUUID();
	private final byte[] body = "hello there".getBytes(StandardCharsets.UTF_8);

	private byte[] seal(byte[] b, int size) {
		return MessageCrypto.seal(channel, alice, 1234L, b, false, null, size, random);
	}

	@Test
	void roundTripWithPadding() {
		byte[] blob = seal(body, 128);
		assertEquals(128, blob.length);
		MessageCrypto.Opened o = MessageCrypto.open(channel, blob, List.of(alice)).orElseThrow();
		assertArrayEquals(body, o.body());
		assertEquals(alice, o.sender());
		assertEquals(1234L, o.timestampMs());
		assertTrue(!o.signed() && !o.compressed());
	}

	@Test
	void senderUuidIsBoundAsAad() {
		byte[] blob = seal(body, 64);
		assertTrue(MessageCrypto.open(channel, blob, List.of(bob)).isEmpty(), "wrong sender must fail");
		assertEquals(alice, MessageCrypto.open(channel, blob, List.of(bob, alice)).orElseThrow().sender());
	}

	@Test
	void everyBitFlipRejected() {
		byte[] blob = seal(body, 64);
		for (int i = 0; i < blob.length; i++) {
			for (int bit = 0; bit < 8; bit++) {
				byte[] t = blob.clone();
				t[i] ^= (byte) (1 << bit);
				assertTrue(MessageCrypto.open(channel, t, List.of(alice)).isEmpty());
			}
		}
	}

	@Test
	void wrongChannelRejected() {
		ChannelKeys other = GroupKey.generate(random).channel("other");
		assertTrue(MessageCrypto.open(other, seal(body, 64), List.of(alice)).isEmpty());
	}

	@Test
	void samePlaintextDifferentBlobs() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			seen.add(Arrays.toString(seal(body, 64)));
		}
		assertEquals(1000, seen.size());
	}

	@Test
	void signatureIsCarriedAndCoversContent() {
		MessageCrypto.Signer fake = data -> {
			byte[] s = new byte[64];
			s[0] = (byte) data.length;
			return s;
		};
		byte[] blob = MessageCrypto.seal(channel, alice, 99L, body, true, fake, 128, random);
		MessageCrypto.Opened o = MessageCrypto.open(channel, blob, List.of(alice)).orElseThrow();
		assertTrue(o.signed() && o.compressed());
		assertArrayEquals(MessageCrypto.signedData(channel.id(), alice, 3, 99L, body), o.signedData());
		assertNotEquals(Arrays.toString(MessageCrypto.signedData(channel.id(), bob, 3, 99L, body)),
				Arrays.toString(o.signedData()));
	}

	@Test
	void sizeLimitsEnforced() {
		assertThrows(IllegalArgumentException.class, () -> seal(body, MessageCrypto.minBlobSize(body.length, false) - 1));
		assertEquals(MessageCrypto.minBlobSize(body.length, false), seal(body, MessageCrypto.minBlobSize(body.length, false)).length);
	}

	@Test
	void fuzzNeverThrows() {
		Random r = new Random(5);
		for (int i = 0; i < 10_000; i++) {
			byte[] junk = new byte[r.nextInt(300)];
			r.nextBytes(junk);
			assertTrue(MessageCrypto.open(channel, junk, List.of(alice)).isEmpty());
		}
		assertTrue(MessageCrypto.open(channel, null, List.of(alice)).isEmpty());
	}

	@Test
	void groupAndPairChannelsAreSeparated() {
		byte[] secret = new byte[32];
		random.nextBytes(secret);
		ChannelKeys g = ChannelKeys.group(secret, "g");
		ChannelKeys p = ChannelKeys.pair(secret, new byte[0], "p");
		assertNotEquals(g.idHex(), p.idHex());
		byte[] blob = MessageCrypto.seal(g, alice, 1, body, false, null, 64, random);
		assertTrue(MessageCrypto.open(p, blob, List.of(alice)).isEmpty());
	}
}
