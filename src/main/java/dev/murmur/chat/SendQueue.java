package dev.murmur.chat;

import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/**
 * Sends encrypted lines one by one with a delay, so multi-line messages stay under server spam limits.
 * Driven by the client tick. Cleared on disconnect so nothing leaks to the next server.
 */
public final class SendQueue {
	public static final int MAX_QUEUED_LINES = 48;

	private final MurmurState state;
	private final ArrayDeque<String> queue = new ArrayDeque<>();
	private long nextSendAt;
	private boolean sendingCiphertext;

	SendQueue(MurmurState state) {
		this.state = state;
	}

	/** True while our own ciphertext is passing through the send event (so it isn't encrypted again). */
	public boolean isSendingCiphertext() {
		return sendingCiphertext;
	}

	public boolean enqueue(List<String> lines) {
		if (queue.size() + lines.size() > MAX_QUEUED_LINES) {
			return false;
		}
		queue.addAll(lines);
		tick();
		return true;
	}

	public int size() {
		return queue.size();
	}

	public void clear() {
		queue.clear();
	}

	public void tick() {
		if (queue.isEmpty()) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now < nextSendAt) {
			return;
		}
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			queue.clear();
			return;
		}
		String line = queue.poll();
		sendingCiphertext = true;
		try {
			connection.sendChat(line);
		} finally {
			sendingCiphertext = false;
		}
		nextSendAt = now + state.config().throttleMs + state.random().nextInt(250);
	}
}
