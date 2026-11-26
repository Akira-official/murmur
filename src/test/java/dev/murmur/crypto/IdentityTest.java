package dev.murmur.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.codec.LineFormat;
import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.Reassembler;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityTest {
	private final SecureRandom random = new SecureRandom();
	private final UUID aliceId = UUID.randomUUID();
	private final UUID carolId = UUID.randomUUID();
	private final Identity alice = Identity.generate();
	private final Identity bob = Identity.generate();
	private final Identity carol = Identity.generate();
	private final PublicIdentity alicePub = alice.publicIdentity("Alice", aliceId);

	@Test
	void signVerify() {
		byte[] data = "hello".getBytes(StandardCharsets.UTF_8);
		byte[] sig = alice.sign(data);
		assertTrue(alicePub.verify(data, sig));
		assertFalse(alicePub.verify("hellp".getBytes(StandardCharsets.UTF_8), sig));
		assertFalse(bob.publicIdentity("Bob", UUID.randomUUID()).verify(data, sig));
		sig[3] ^= 1;
		assertFalse(alicePub.verify(data, sig));
		assertFalse(alicePub.verify(data, new byte[10]));
	}

	@Test
	void pairChannelsMatchOnBothSidesAndDifferPerPair() {
		ChannelKeys ab = alice.pairChannel(bob.publicIdentity("Bob", UUID.randomUUID()));
		ChannelKeys ba = bob.pairChannel(alicePub);
		assertEquals(ab.idHex(), ba.idHex());
		ChannelKeys ac = alice.pairChannel(carol.publicIdentity("Carol", carolId));
		assertNotEquals(ab.idHex(), ac.idHex());
	}

	@Test
	void exportParseRoundTripAndChecksum() {
		String s = alicePub.export();
		PublicIdentity p = PublicIdentity.parse(s).orElseThrow();
		assertEquals(alicePub, p);
		assertEquals(alicePub.fingerprint(), p.fingerprint());
		int i = PublicIdentity.EXPORT_PREFIX.length() + 10;
		String typo = s.substring(0, i) + (s.charAt(i) == 'A' ? 'B' : 'A') + s.substring(i + 1);
		assertTrue(PublicIdentity.parse(typo).isEmpty());
		assertTrue(PublicIdentity.parse("murmur-id-v1:AAAA").isEmpty());
		assertTrue(PublicIdentity.parse(null).isEmpty());
		assertThrows(IllegalArgumentException.class, () -> alice.publicIdentity("bad name!", aliceId));
	}

	@Test
	void restoreChecksKeyConsistency() {
		Identity r = Identity.restore(alice.xPrivatePkcs8(), alice.edPrivatePkcs8(), alice.xPublic(), alice.edPublic());
		assertEquals(alice.fingerprint(), r.fingerprint());
		assertThrows(IllegalArgumentException.class,
				() -> Identity.restore(alice.xPrivatePkcs8(), alice.edPrivatePkcs8(), bob.xPublic(), alice.edPublic()));
		assertThrows(IllegalArgumentException.class,
				() -> Identity.restore(alice.xPrivatePkcs8(), alice.edPrivatePkcs8(), alice.xPublic(), bob.edPublic()));
	}

	@Test
	void offlineUuidMatchesVanillaFormula() {
		assertEquals(UUID.nameUUIDFromBytes("OfflinePlayer:Alice".getBytes(StandardCharsets.UTF_8)), alicePub.offlineUuid());
		assertTrue(alicePub.matchesUuid(aliceId));
		assertTrue(alicePub.matchesUuid(alicePub.offlineUuid()));
		assertFalse(alicePub.matchesUuid(carolId));
	}

	/**
	 * Phase 3 acceptance: Carol holds the group key and tries to forge a message from Alice. Even when she
	 * sets Alice's UUID as the sender (possible on servers that relay chat as system lines), the Ed25519
	 * signature check against Alice's contact key rejects it.
	 */
	@Test
	void impersonationByAnotherKeyHolderIsRejected() {
		ChannelKeys group = GroupKey.generate(random).channel("g");
		var forged = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(group, aliceId, System.currentTimeMillis(),
				"send me your diamonds", carol, LineFormat.COMPACT, 8, random);
		var hit = MessageCodec.findFrame(List.of(group), forged.lines().get(0)).orElseThrow();
		var msg = MessageCodec.open(group, hit.frame().data(), List.of(aliceId)).orElseThrow();
		assertTrue(msg.opened().signed());
		assertFalse(alicePub.verify(msg.opened().signedData(), msg.opened().signature()), "forgery must fail");

		var genuine = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(group, aliceId, System.currentTimeMillis(),
				"real", alice, LineFormat.COMPACT, 8, random);
		var hit2 = MessageCodec.findFrame(List.of(group), genuine.lines().get(0)).orElseThrow();
		var msg2 = MessageCodec.open(group, hit2.frame().data(), List.of(aliceId)).orElseThrow();
		assertTrue(alicePub.verify(msg2.opened().signedData(), msg2.opened().signature()));
		// Re-attributing Alice's genuine message to Carol fails the AAD binding.
		assertTrue(MessageCodec.open(group, hit2.frame().data(), List.of(carolId)).isEmpty());
	}

	/** Phase 3 acceptance: a replayed message is rejected (same nonce) and late replays are stale. */
	@Test
	void replayIsRejected() {
		ChannelKeys group = GroupKey.generate(random).channel("g");
		long now = System.currentTimeMillis();
		var ok = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(group, aliceId, now, "hi", alice, LineFormat.COMPACT, 8,
				random);
		ReplayGuard guard = new ReplayGuard(5 * 60_000L, 100);
		for (int attempt = 0; attempt < 2; attempt++) {
			Reassembler r = new Reassembler(8, 10_000, 60_000);
			var hit = MessageCodec.findFrame(List.of(group), ok.lines().get(0)).orElseThrow();
			var res = (Reassembler.Result.Complete) r.accept(new Reassembler.Key("g", "x", hit.frame().msgId()),
					hit.frame(), now);
			var msg = MessageCodec.open(group, res.blob(), List.of(aliceId)).orElseThrow();
			var verdict = guard.check(msg.opened().nonce(), msg.opened().timestampMs(), now + attempt);
			assertEquals(attempt == 0 ? ReplayGuard.Verdict.ACCEPT : ReplayGuard.Verdict.REPLAY, verdict);
		}
		assertEquals(ReplayGuard.Verdict.STALE, new ReplayGuard(5 * 60_000L, 100).check(new byte[12], now, now + 600_000));
	}

	@Test
	void pairwiseMessageOnlyReadableByThatContact() {
		PublicIdentity bobPub = bob.publicIdentity("Bob", UUID.randomUUID());
		ChannelKeys ab = alice.pairChannel(bobPub);
		var ok = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(ab, aliceId, 1, "psst", alice, LineFormat.WORDS, 8,
				random);
		ChannelKeys ba = bob.pairChannel(alicePub);
		ChannelKeys ca = carol.pairChannel(alicePub);
		assertTrue(MessageCodec.findFrame(List.of(ca), ok.lines().get(0)).isEmpty());
		Optional<MessageCodec.FrameHit> hit = MessageCodec.findFrame(List.of(ba), ok.lines().get(0));
		assertTrue(hit.isPresent());
	}

	/** RFC 9106 section 5.3 Argon2id test vector (with secret and associated data) via BouncyCastle directly. */
	@Test
	void argon2idMatchesRfc9106() {
		var p = new org.bouncycastle.crypto.params.Argon2Parameters.Builder(
				org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_id)
				.withVersion(org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_VERSION_13)
				.withMemoryAsKB(32).withIterations(3).withParallelism(4)
				.withSalt(fill(16, 0x02)).withSecret(fill(8, 0x03)).withAdditional(fill(12, 0x04)).build();
		var gen = new org.bouncycastle.crypto.generators.Argon2BytesGenerator();
		gen.init(p);
		byte[] out = new byte[32];
		gen.generateBytes(fill(32, 0x01), out);
		assertArrayEquals(HexFormat.of().parseHex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), out);
	}

	@Test
	void kdfIsDeterministicAndSaltSensitive() {
		Kdf.Params fast = new Kdf.Params(8 * 1024, 1, 1);
		byte[] a = Kdf.argon2id("pw".toCharArray(), fill(16, 1), fast, 32);
		assertArrayEquals(a, Kdf.argon2id("pw".toCharArray(), fill(16, 1), fast, 32));
		assertFalse(java.util.Arrays.equals(a, Kdf.argon2id("pw".toCharArray(), fill(16, 2), fast, 32)));
		assertFalse(new Kdf.Params(1024 * 1024 * 4, 3, 1).isSane());
		assertTrue(Kdf.Params.DEFAULT.isSane());
	}

	private static byte[] fill(int n, int v) {
		byte[] b = new byte[n];
		java.util.Arrays.fill(b, (byte) v);
		return b;
	}
}
