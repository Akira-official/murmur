package dev.murmur.chat;

import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.MessageCodec.EncodeResult;
import dev.murmur.crypto.ChatPayload;
import dev.murmur.crypto.GroupKey;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hooked to Fabric's {@code ClientSendMessageEvents.ALLOW_CHAT}, which runs at the head of
 * {@code ClientPacketListener.sendChat(String)} (verified in fabric-message-api-v1 7.1.1 for 26.3).
 *
 * <p>Fail-closed rule: once a message is meant to be encrypted, the plaintext is cancelled no matter what.
 * If encryption fails for any reason, nothing is sent and the player sees an error.
 */
public final class OutgoingHandler {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");

	private final MurmurState state;
	/** True while we are sending our own ciphertext, so the nested event call lets it through. */
	private boolean sendingCiphertext;

	public OutgoingHandler(MurmurState state) {
		this.state = state;
	}

	/** @return true to let the message through unchanged, false to cancel it. */
	public boolean allowSendChatMessage(String message) {
		if (sendingCiphertext) {
			return true;
		}
		String prefix = state.config().prefix;
		boolean prefixed = prefix != null && !prefix.isEmpty() && message.startsWith(prefix);
		if (!prefixed && !state.encryptAll()) {
			return true;
		}
		String text = prefixed ? message.substring(prefix.length()).strip() : message;
		try {
			encryptAndSend(text);
		} catch (RuntimeException e) {
			LOGGER.error("Murmur: encryption failed ({}); message was not sent", e.getClass().getSimpleName());
			ChatUi.error("Encryption failed. Your message was NOT sent.");
		}
		return false;
	}

	private void encryptAndSend(String text) {
		Optional<GroupKey> key = state.key();
		if (key.isEmpty()) {
			ChatUi.error("No key set, so your message was NOT sent. Use /murmur key generate or /murmur key import.");
			return;
		}
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			return;
		}
		UUID self = connection.getLocalGameProfile().id();
		EncodeResult result = MessageCodec.encode(key.get(), new ChatPayload(self, System.currentTimeMillis(), text),
				state.random());
		switch (result) {
			case EncodeResult.Ok ok -> {
				sendingCiphertext = true;
				try {
					connection.sendChat(ok.line());
				} finally {
					sendingCiphertext = false;
				}
			}
			case EncodeResult.TooLong tooLong -> ChatUi.error("Message too long to encrypt (" + tooLong.textBytes() + "/"
					+ tooLong.maxBytes() + " bytes). It was NOT sent. Press the Up arrow to edit it.");
			case EncodeResult.Empty empty -> {
				// Nothing to send.
			}
		}
	}
}
