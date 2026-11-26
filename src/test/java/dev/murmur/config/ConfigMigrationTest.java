package dev.murmur.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.murmur.codec.LineFormat;
import org.junit.jupiter.api.Test;

/** Phase 4 acceptance: config migration. */
class ConfigMigrationTest {
	@Test
	void v1ConfigFrom010Migrates() {
		String v1 = """
				{ "configVersion": 1, "prefix": "!e ", "displayMode": "BOTH", "groupKey": "murmur-key-v1:abc" }
				""";
		MurmurConfig c = ConfigStore.parse(v1);
		assertEquals(MurmurConfig.CURRENT_VERSION, c.configVersion);
		assertEquals("!e ", c.prefix);
		assertEquals(MurmurConfig.DisplayMode.BOTH, c.displayMode);
		assertEquals("murmur-key-v1:abc", c.groupKey, "legacy key kept for one-time keystore import");
		assertEquals(LineFormat.COMPACT, c.style);
		assertEquals(MurmurConfig.DEFAULT_THROTTLE_MS, c.throttleMs);
		assertEquals(MurmurConfig.DEFAULT_DIRECT_PREFIX, c.directPrefix);
	}

	@Test
	void missingVersionAndJunkValuesFallBackToDefaults() {
		MurmurConfig c = ConfigStore.parse("""
				{ "displayMode": "SIDEWAYS", "style": 7, "throttleMs": 5, "maxFrames": 999, "prefix": "/x", "groupKey": "  " }
				""");
		assertEquals(MurmurConfig.DisplayMode.REPLACE, c.displayMode);
		assertEquals(LineFormat.COMPACT, c.style);
		assertEquals(MurmurConfig.MIN_THROTTLE_MS, c.throttleMs);
		assertEquals(16, c.maxFrames);
		assertEquals(MurmurConfig.DEFAULT_PREFIX, c.prefix, "prefixes may not start with / (would become a command)");
		assertEquals(null, c.groupKey);
	}

	@Test
	void conflictingPrefixesAreRepaired() {
		MurmurConfig c = ConfigStore.parse("{ \"prefix\": \"@\", \"directPrefix\": \"@>\" }");
		assertFalse(c.directPrefix.startsWith(c.prefix) || c.prefix.startsWith(c.directPrefix));
	}

	@Test
	void nonObjectRootIsRejected() {
		assertThrows(IllegalStateException.class, () -> ConfigStore.parse("[1,2,3]"));
	}
}
