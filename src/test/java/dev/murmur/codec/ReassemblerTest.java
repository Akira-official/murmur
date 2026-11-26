package dev.murmur.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.GroupKey;
import java.security.SecureRandom;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ReassemblerTest {
	private static FrameCodec.Frame f(int id, int idx, int total, int size, int fill) {
		byte[] d = new byte[size];
		java.util.Arrays.fill(d, (byte) fill);
		return new FrameCodec.Frame(id, idx, total, d);
	}

	private static Reassembler.Key k(int id) {
		return new Reassembler.Key("c", "s", id);
	}

	@Test
	void assemblesInAnyOrder() {
		Reassembler r = new Reassembler(8, 10_000, 1000);
		assertInstanceOf(Reassembler.Result.Pending.class, r.accept(k(1), f(1, 2, 3, 4, 3), 0));
		assertInstanceOf(Reassembler.Result.Pending.class, r.accept(k(1), f(1, 0, 3, 4, 1), 0));
		var done = assertInstanceOf(Reassembler.Result.Complete.class, r.accept(k(1), f(1, 1, 3, 4, 2), 0));
		assertArrayEquals(new byte[] {1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3}, done.blob());
		assertEquals(0, r.pendingCount());
		assertEquals(0, r.bufferedBytes());
	}

	@Test
	void lateDuplicatesAfterCompletionAreIgnored() {
		Reassembler r = new Reassembler(8, 10_000, 1000);
		r.accept(k(1), f(1, 0, 2, 4, 1), 0);
		r.accept(k(1), f(1, 1, 2, 4, 2), 0);
		assertInstanceOf(Reassembler.Result.Rejected.class, r.accept(k(1), f(1, 0, 2, 4, 1), 0));
		assertEquals(0, r.pendingCount());
	}

	@Test
	void conflictingFramesDropMessage() {
		Reassembler r = new Reassembler(8, 10_000, 1000);
		r.accept(k(1), f(1, 0, 3, 4, 1), 0);
		assertInstanceOf(Reassembler.Result.Rejected.class, r.accept(k(1), f(1, 0, 3, 4, 9), 0));
		r.accept(k(2), f(2, 0, 3, 4, 1), 0);
		assertInstanceOf(Reassembler.Result.Rejected.class, r.accept(k(2), f(2, 1, 4, 4, 1), 0), "total mismatch");
		assertEquals(0, r.pendingCount());
	}

	@Test
	void timeoutsExpire() {
		Reassembler r = new Reassembler(8, 10_000, 1000);
		r.accept(k(1), f(1, 0, 2, 4, 1), 0);
		assertTrue(r.expire(999).isEmpty());
		assertEquals(1, r.expire(1000).size());
		assertEquals(0, r.bufferedBytes());
	}

	@Test
	void boundedUnderFlood() {
		Reassembler r = new Reassembler(16, 2000, 60_000);
		Random rnd = new Random(1);
		for (int i = 0; i < 100_000; i++) {
			int total = 2 + rnd.nextInt(15);
			r.accept(k(rnd.nextInt(1 << 24)), f(0, rnd.nextInt(total), total, 1 + rnd.nextInt(184), i), 0);
			assertTrue(r.pendingCount() <= 16);
			assertTrue(r.bufferedBytes() <= 2000);
		}
	}

	@Test
	void frameTagAndMaskHideHeader() {
		SecureRandom random = new SecureRandom();
		ChannelKeys ch = GroupKey.generate(random).channel("x");
		byte[] data = new byte[40];
		random.nextBytes(data);
		byte[] a = FrameCodec.build(ch, 1, 0, 1, data);
		var parsed = FrameCodec.parse(ch, a).orElseThrow();
		assertEquals(1, parsed.msgId());
		assertEquals(1, parsed.total());
		assertArrayEquals(data, parsed.data());
		ChannelKeys other = GroupKey.generate(random).channel("y");
		assertTrue(FrameCodec.parse(other, a).isEmpty());
		for (int i = 0; i < a.length; i++) {
			byte[] t = a.clone();
			t[i] ^= 1;
			assertTrue(FrameCodec.parse(ch, t).isEmpty(), "flip at " + i);
		}
	}
}
