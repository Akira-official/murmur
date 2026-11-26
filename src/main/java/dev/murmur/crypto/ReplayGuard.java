package dev.murmur.crypto;

import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Rejects messages whose timestamp is outside a freshness window, and messages whose nonce was already
 * seen. Memory is bounded: at most {@code maxEntries} nonces are kept, each for {@code 2 * window}.
 *
 * <p>Why 2x window is enough: a message first accepted at time T has a timestamp of at most T + window.
 * Any replay after T + 2*window therefore has a timestamp older than now - window and fails the
 * freshness check without needing the remembered nonce.
 */
public final class ReplayGuard {
	public enum Verdict { ACCEPT, STALE, REPLAY }

	private final long windowMs;
	private final int maxEntries;
	private final LinkedHashMap<ByteBuffer, Long> seen = new LinkedHashMap<>();

	public ReplayGuard(long windowMs, int maxEntries) {
		if (windowMs <= 0 || maxEntries <= 0) {
			throw new IllegalArgumentException("window and capacity must be positive");
		}
		this.windowMs = windowMs;
		this.maxEntries = maxEntries;
	}

	/** Checks and, if accepted, records the message. */
	public synchronized Verdict check(byte[] nonce, long messageTimestampMs, long nowMs) {
		prune(nowMs);
		if (Math.abs(nowMs - messageTimestampMs) > windowMs) {
			return Verdict.STALE;
		}
		ByteBuffer id = ByteBuffer.wrap(nonce.clone());
		if (seen.containsKey(id)) {
			return Verdict.REPLAY;
		}
		if (seen.size() >= maxEntries) {
			// Flood: forget the oldest. Documented trade-off in DECISIONS.md.
			Iterator<ByteBuffer> it = seen.keySet().iterator();
			it.next();
			it.remove();
		}
		seen.put(id, nowMs + 2 * windowMs);
		return Verdict.ACCEPT;
	}

	public synchronized int size() {
		return seen.size();
	}

	public synchronized void clear() {
		seen.clear();
	}

	private void prune(long nowMs) {
		Iterator<Map.Entry<ByteBuffer, Long>> it = seen.entrySet().iterator();
		while (it.hasNext()) {
			// Insertion order == expiry order (expiry is always now + constant, and time is
			// monotonic enough for this purpose), so stop at the first live entry.
			if (it.next().getValue() <= nowMs) {
				it.remove();
			} else {
				break;
			}
		}
	}
}
