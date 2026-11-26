package dev.murmur.crypto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.crypto.ReplayGuard.Verdict;
import org.junit.jupiter.api.Test;

class ReplayGuardTest {
	private static final long WINDOW = 5 * 60_000L;

	private static byte[] nonce(int i) {
		byte[] n = new byte[12];
		n[0] = (byte) i;
		n[1] = (byte) (i >> 8);
		n[2] = (byte) (i >> 16);
		return n;
	}

	@Test
	void acceptsOnceThenRejectsReplay() {
		ReplayGuard g = new ReplayGuard(WINDOW, 100);
		long now = 1_000_000_000L;
		assertEquals(Verdict.ACCEPT, g.check(nonce(1), now, now));
		assertEquals(Verdict.REPLAY, g.check(nonce(1), now, now + 1000));
		assertEquals(Verdict.ACCEPT, g.check(nonce(2), now, now + 1000));
	}

	@Test
	void rejectsStaleAndFutureTimestamps() {
		ReplayGuard g = new ReplayGuard(WINDOW, 100);
		long now = 1_000_000_000L;
		assertEquals(Verdict.STALE, g.check(nonce(1), now - WINDOW - 1, now));
		assertEquals(Verdict.STALE, g.check(nonce(2), now + WINDOW + 1, now));
		assertEquals(Verdict.ACCEPT, g.check(nonce(3), now - WINDOW, now));
	}

	@Test
	void replayAfterExpiryIsStillRejectedAsStale() {
		ReplayGuard g = new ReplayGuard(WINDOW, 100);
		long t = 1_000_000_000L;
		long ts = t + WINDOW; // worst case: sender clock ahead by the full window
		assertEquals(Verdict.ACCEPT, g.check(nonce(1), ts, t));
		long later = t + 2 * WINDOW + 1;
		assertEquals(Verdict.STALE, g.check(nonce(1), ts, later));
	}

	@Test
	void memoryIsBounded() {
		ReplayGuard g = new ReplayGuard(WINDOW, 50);
		long now = 1_000_000_000L;
		for (int i = 0; i < 10_000; i++) {
			g.check(nonce(i), now, now);
		}
		assertTrue(g.size() <= 50);
	}

	@Test
	void expiredEntriesArePruned() {
		ReplayGuard g = new ReplayGuard(WINDOW, 100);
		long now = 1_000_000_000L;
		for (int i = 0; i < 10; i++) {
			g.check(nonce(i), now, now);
		}
		g.check(nonce(99), now + 3 * WINDOW, now + 3 * WINDOW);
		assertEquals(1, g.size());
	}
}
