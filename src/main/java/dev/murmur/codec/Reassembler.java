package dev.murmur.codec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Collects frames of multi-line messages. Strictly bounded so hostile input can't use memory:
 * at most {@code maxPending} partial messages, {@code maxBytes} buffered bytes, and a timeout.
 * Out-of-order and duplicate frames are fine; conflicting frames discard the message.
 */
public final class Reassembler {
	/** Identifies one message: channel + who the server said sent it + random message id. */
	public record Key(String channelId, String sender, int msgId) {
	}

	public sealed interface Result {
		record Complete(Key key, byte[] blob) implements Result {
		}

		record Pending() implements Result {
		}

		record Rejected() implements Result {
		}
	}

	private static final class Entry {
		final int total;
		final byte[][] parts;
		final long expiresAt;
		int received;
		int bytes;

		Entry(int total, long expiresAt) {
			this.total = total;
			this.parts = new byte[total][];
			this.expiresAt = expiresAt;
		}
	}

	private final int maxPending;
	private final int maxBytes;
	private final long timeoutMs;
	private final LinkedHashMap<Key, Entry> pending = new LinkedHashMap<>();
	/** Recently finished keys, so late duplicates don't start a new partial message. */
	private final LinkedHashSet<Key> finished = new LinkedHashSet<>();
	private int bufferedBytes;

	public Reassembler(int maxPending, int maxBytes, long timeoutMs) {
		this.maxPending = maxPending;
		this.maxBytes = maxBytes;
		this.timeoutMs = timeoutMs;
	}

	public synchronized Result accept(Key key, FrameCodec.Frame frame, long now) {
		Objects.requireNonNull(key);
		if (finished.contains(key)) {
			return new Result.Rejected();
		}
		if (frame.total() == 1) {
			remember(key);
			return new Result.Complete(key, frame.data());
		}
		Entry e = pending.get(key);
		if (e == null) {
			while (pending.size() >= maxPending) {
				evictOldest();
			}
			e = new Entry(frame.total(), now + timeoutMs);
			pending.put(key, e);
		} else if (e.total != frame.total()) {
			drop(key);
			return new Result.Rejected();
		}
		byte[] existing = e.parts[frame.index()];
		if (existing != null) {
			if (Arrays.equals(existing, frame.data())) {
				return new Result.Pending();
			}
			drop(key);
			return new Result.Rejected();
		}
		while (bufferedBytes + frame.data().length > maxBytes && !pending.isEmpty()) {
			Key oldest = pending.keySet().iterator().next();
			if (oldest.equals(key)) {
				drop(key);
				return new Result.Rejected();
			}
			drop(oldest);
		}
		e.parts[frame.index()] = frame.data().clone();
		e.received++;
		e.bytes += frame.data().length;
		bufferedBytes += frame.data().length;
		if (e.received < e.total) {
			return new Result.Pending();
		}
		byte[] blob = new byte[e.bytes];
		int off = 0;
		for (byte[] part : e.parts) {
			System.arraycopy(part, 0, blob, off, part.length);
			off += part.length;
		}
		drop(key);
		remember(key);
		return new Result.Complete(key, blob);
	}

	/** Removes and returns partial messages that timed out. */
	public synchronized List<Key> expire(long now) {
		List<Key> expired = new ArrayList<>();
		Iterator<Map.Entry<Key, Entry>> it = pending.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Key, Entry> me = it.next();
			if (me.getValue().expiresAt <= now) {
				bufferedBytes -= me.getValue().bytes;
				expired.add(me.getKey());
				it.remove();
			}
		}
		return expired;
	}

	public synchronized void clear() {
		pending.clear();
		finished.clear();
		bufferedBytes = 0;
	}

	public synchronized int pendingCount() {
		return pending.size();
	}

	public synchronized int bufferedBytes() {
		return bufferedBytes;
	}

	private void remember(Key key) {
		finished.add(key);
		if (finished.size() > 512) {
			Iterator<Key> it = finished.iterator();
			it.next();
			it.remove();
		}
	}

	private void evictOldest() {
		drop(pending.keySet().iterator().next());
	}

	private void drop(Key key) {
		Entry e = pending.remove(key);
		if (e != null) {
			bufferedBytes -= e.bytes;
		}
	}
}
