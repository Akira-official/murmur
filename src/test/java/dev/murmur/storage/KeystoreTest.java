package dev.murmur.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.Kdf;
import dev.murmur.crypto.PublicIdentity;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KeystoreTest {
	private static final Kdf.Params FAST = new Kdf.Params(8 * 1024, 1, 1);
	private final SecureRandom random = new SecureRandom();

	private Vault populated() {
		Vault v = Vault.createNew();
		v.addGroupKey(GroupKey.generate(random), true, 1);
		PublicIdentity friend = dev.murmur.crypto.Identity.generate().publicIdentity("Friend", UUID.randomUUID());
		assertEquals(Vault.AddResult.ADDED, v.addContact(friend, 2));
		v.setVerified("friend", true);
		return v;
	}

	@Test
	void roundTripPreservesEverything() throws Exception {
		Vault v = populated();
		Keystore.FileKey fk = Keystore.deriveNew("correct horse".toCharArray(), FAST, random);
		byte[] file = Keystore.seal(v.toData(), fk, random);
		Keystore.Unlocked u = Keystore.open(file, "correct horse".toCharArray());
		Vault r = Vault.fromData(u.data());
		assertEquals(v.identity().fingerprint(), r.identity().fingerprint());
		assertEquals(v.primaryGroup().orElseThrow().key().fingerprint(), r.primaryGroup().orElseThrow().key().fingerprint());
		assertTrue(r.contactByName("FRIEND").orElseThrow().verified());
		assertEquals(v.receiveChannels().size(), r.receiveChannels().size());
		// Re-sealing with the cached key works and uses a fresh nonce.
		byte[] again = Keystore.seal(r.toData(), u.fileKey(), random);
		assertFalse(java.util.Arrays.equals(file, again));
		Keystore.open(again, "correct horse".toCharArray());
	}

	@Test
	void wrongPasswordFails() throws Exception {
		byte[] file = Keystore.seal(populated().toData(), Keystore.deriveNew("pw1".toCharArray(), FAST, random), random);
		var e = assertThrows(Keystore.KeystoreException.class, () -> Keystore.open(file, "pw2".toCharArray()));
		assertEquals(Keystore.Failure.WRONG_PASSWORD_OR_TAMPERED, e.failure());
	}

	/** Phase 4 acceptance: any modified byte is detected; crafted KDF parameters are refused. */
	@Test
	void tamperingIsDetected() throws Exception {
		byte[] file = Keystore.seal(populated().toData(), Keystore.deriveNew("pw".toCharArray(), FAST, random), random);
		int[] positions = {0, 8, 9, 14, 20, 30, Keystore.HEADER_BYTES + 3, Keystore.HEADER_BYTES + 20, file.length / 2,
				file.length - 1};
		for (int pos : positions) {
			byte[] t = file.clone();
			t[pos] ^= 0x01;
			assertThrows(Keystore.KeystoreException.class, () -> Keystore.open(t, "pw".toCharArray()), "byte " + pos);
		}
		byte[] huge = file.clone();
		huge[10] = 0x7f; // memoryKiB high byte -> absurd memory demand
		var e = assertThrows(Keystore.KeystoreException.class, () -> Keystore.open(huge, "pw".toCharArray()));
		assertEquals(Keystore.Failure.MALFORMED, e.failure());
		assertThrows(Keystore.KeystoreException.class, () -> Keystore.open(new byte[5], "pw".toCharArray()));
		assertThrows(Keystore.KeystoreException.class, () -> Keystore.open(null, "pw".toCharArray()));
	}

	@Test
	void fileContainsNoPlaintextSecrets() throws Exception {
		Vault v = populated();
		String exported = v.primaryGroup().orElseThrow().key().export();
		byte[] file = Keystore.seal(v.toData(), Keystore.deriveNew("pw".toCharArray(), FAST, random), random);
		String asText = new String(file, StandardCharsets.ISO_8859_1);
		assertFalse(asText.contains("murmur-key-v1"));
		assertFalse(asText.contains(exported.substring(20, 40)));
		assertFalse(asText.contains("Friend"));
	}

	@Test
	void rotationKeepsOldKeysForReading() {
		Vault v = Vault.createNew();
		GroupKey k1 = GroupKey.generate(random);
		GroupKey k2 = GroupKey.generate(random);
		v.addGroupKey(k1, true, 1);
		String k1fp = k1.fingerprint();
		v.addGroupKey(k2, true, 2);
		assertEquals(k2.fingerprint(), v.primaryGroup().orElseThrow().key().fingerprint());
		assertEquals(2, v.groups().size());
		assertEquals(2, v.receiveChannels().size(), "old key still readable");
		assertFalse(v.addGroupKey(GroupKey.parse(k2.export()).orElseThrow(), true, 3), "duplicate refused");
		assertEquals(1, v.removeOldGroupKeys());
		assertTrue(v.groups().stream().noneMatch(g -> g.key().fingerprint().equals(k1fp)));
	}

	@Test
	void contactRulesHold() {
		Vault v = Vault.createNew();
		var self = v.identity().publicIdentity("Me", UUID.randomUUID());
		assertEquals(Vault.AddResult.IS_SELF, v.addContact(self, 0));
		var a = dev.murmur.crypto.Identity.generate().publicIdentity("Ann", UUID.randomUUID());
		assertEquals(Vault.AddResult.ADDED, v.addContact(a, 0));
		assertEquals(Vault.AddResult.ALREADY_PRESENT, v.addContact(a, 0));
		var impostor = dev.murmur.crypto.Identity.generate().publicIdentity("ann", UUID.randomUUID());
		assertEquals(Vault.AddResult.NAME_TAKEN, v.addContact(impostor, 0));
		var rekeyed = dev.murmur.crypto.Identity.generate().publicIdentity("Ann", a.uuid());
		assertEquals(Vault.AddResult.KEYS_CHANGED, v.addContact(rekeyed, 0));
		v.setVerified("Ann", true);
		v.replaceContact(rekeyed, 1);
		assertFalse(v.contactByName("Ann").orElseThrow().verified(), "new keys must be re-verified");
		assertTrue(v.removeContact("ANN"));
		assertTrue(v.contacts().isEmpty());
	}
}
