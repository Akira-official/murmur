package dev.murmur.crypto;

import java.util.Objects;
import java.util.UUID;

/**
 * The authenticated inner content of an envelope.
 *
 * @param sender      UUID of the player who wrote the message (as the server knows them)
 * @param timestampMs sender's wall-clock time in epoch milliseconds
 * @param text        the message text
 */
public record ChatPayload(UUID sender, long timestampMs, String text) {
	public ChatPayload {
		Objects.requireNonNull(sender, "sender");
		Objects.requireNonNull(text, "text");
	}

	@Override
	public String toString() {
		// Never print message text (could end up in logs or crash reports).
		return "ChatPayload[sender=" + sender + ", timestampMs=" + timestampMs + ", text=<redacted>]";
	}
}
