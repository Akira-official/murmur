package dev.murmur.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.codec.SendRouter.Kind;
import org.junit.jupiter.api.Test;

class SendRouterTest {
	private static SendRouter.Route route(String message) {
		return SendRouter.route(message, "@e ", "@>", false);
	}

	@Test
	void exactPrefixesInAnyCaseOrIndentAreEncrypted() {
		for (String m : new String[] {"@e hi", "@E hi", "  @e hi", "@e   hi "}) {
			assertEquals(Kind.GROUP, route(m).kind(), m);
			assertEquals("hi", route(m).text(), m);
		}
		assertEquals(Kind.DIRECT, route("@>Steve hi").kind());
		assertEquals("Steve hi", route(" @> Steve hi").text());
	}

	@Test
	void mistypedPrefixesAreHeldBack() {
		for (String m : new String[] {"@ehi", "@e", "@Ehi", "@ e hi", "@ >Steve hi", "@everyone hi"}) {
			assertEquals(Kind.SUSPICIOUS, route(m).kind(), m);
		}
	}

	@Test
	void ordinaryChatIsUntouched() {
		for (String m : new String[] {"hello", "e hi", "mail me @e now", "@Steve hi", "> quote", ""}) {
			assertEquals(Kind.PLAIN, route(m).kind(), m);
			assertEquals(m, route(m).text());
		}
	}

	@Test
	void encryptAllNeverYieldsPlainOrSuspicious() {
		for (String m : new String[] {"hello", "@ehi", "@e", "@ e hi"}) {
			assertEquals(Kind.GROUP, SendRouter.route(m, "@e ", "@>", true).kind(), m);
		}
		assertEquals(Kind.DIRECT, SendRouter.route("@>Steve hi", "@e ", "@>", true).kind());
	}

	@Test
	void wordLikePrefixesDoNotFlagOrdinaryWords() {
		assertEquals(Kind.PLAIN, SendRouter.route("encore!", "enc ", "@>", false).kind());
		assertEquals(Kind.GROUP, SendRouter.route("enc hi", "enc ", "@>", false).kind());
	}

	@Test
	void chatCommandsAreCaughtWhenEncryptionIsExpected() {
		for (String c : new String[] {"msg Steve hi", "w Steve hi", "minecraft:tell Steve hi", "R hi", "me waves"}) {
			assertTrue(SendRouter.isPlaintextChatCommand(c, "@e ", "@>", true), c);
			assertFalse(SendRouter.isPlaintextChatCommand(c, "@e ", "@>", false), c);
		}
		assertTrue(SendRouter.isPlaintextChatCommand("msg Steve @e hi", "@e ", "@>", false));
		for (String c : new String[] {"gamemode creative", "home base", "msg", "murmur on", "tp Steve"}) {
			assertFalse(SendRouter.isPlaintextChatCommand(c, "@e ", "@>", true), c);
		}
	}

	@Test
	void routeNeverPrintsText() {
		assertFalse(route("@e secret").toString().contains("secret"));
	}
}
