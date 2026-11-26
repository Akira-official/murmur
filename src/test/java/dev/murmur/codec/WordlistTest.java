package dev.murmur.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WordlistTest {
	@Test
	void wordlistIsPinnedUniqueAndWellFormed() {
		Wordlist wl = Wordlist.get();
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < Wordlist.SIZE; i++) {
			String w = wl.word(i);
			assertTrue(w.matches("[a-z]{4}"), w);
			assertTrue(seen.add(w));
			assertEquals(i, wl.indexOf(w));
		}
		assertEquals(-1, wl.indexOf("Babe"));
		assertEquals(-1, wl.indexOf("nazi"));
		assertEquals(-1, wl.indexOf("rape"));
	}
}
