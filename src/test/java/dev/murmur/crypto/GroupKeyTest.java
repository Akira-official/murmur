package dev.murmur.crypto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GroupKeyTest {
	private final SecureRandom random = new SecureRandom();

	@Test
	void exportParseRoundTrip() {
		GroupKey key = GroupKey.generate(random);
		String exported = key.export();
		assertTrue(exported.startsWith(GroupKey.EXPORT_PREFIX));
		Optional<GroupKey> parsed = GroupKey.parse(exported);
		assertTrue(parsed.isPresent());
		assertTrue(parsed.get().sameKeyAs(key));
		assertEquals(key.fingerprint(), parsed.get().fingerprint());
	}

	@Test
	void parseToleratesWhitespace() {
		GroupKey key = GroupKey.generate(random);
		String exported = key.export();
		String spaced = "  " + exported.substring(0, 20) + "\n " + exported.substring(20) + "\t";
		assertTrue(GroupKey.parse(spaced).map(k -> k.sameKeyAs(key)).orElse(false));
	}

	@Test
	void parseRejectsTyposAndGarbage() {
		String exported = GroupKey.generate(random).export();
		int i = GroupKey.EXPORT_PREFIX.length() + 5;
		char c = exported.charAt(i);
		String typo = exported.substring(0, i) + (c == 'A' ? 'B' : 'A') + exported.substring(i + 1);
		assertTrue(GroupKey.parse(typo).isEmpty(), "checksum must catch a single-character typo");
		assertTrue(GroupKey.parse(exported.substring(0, exported.length() - 2)).isEmpty());
		assertTrue(GroupKey.parse(exported.replace(GroupKey.EXPORT_PREFIX, "")).isEmpty());
		assertTrue(GroupKey.parse("").isEmpty());
		assertTrue(GroupKey.parse(null).isEmpty());
		assertTrue(GroupKey.parse(GroupKey.EXPORT_PREFIX + "!!!!").isEmpty());
	}

	@Test
	void fingerprintsDifferAndHaveStableShape() {
		GroupKey a = GroupKey.generate(random);
		GroupKey b = GroupKey.generate(random);
		assertNotEquals(a.fingerprint(), b.fingerprint());
		assertTrue(a.fingerprint().matches("[0-9A-F]{4}(-[0-9A-F]{4}){4}"), a.fingerprint());
		assertFalse(a.toString().contains(a.export().substring(GroupKey.EXPORT_PREFIX.length())));
	}

	@Test
	void closedKeyRefusesUse() {
		GroupKey key = GroupKey.generate(random);
		key.close();
		assertTrue(key.isDestroyed());
		assertThrows(IllegalStateException.class, key::export);
	}

	@Test
	void rejectsWrongRawLength() {
		assertThrows(IllegalArgumentException.class, () -> GroupKey.fromRaw(new byte[16]));
	}
}
