package dev.murmur.chat;

import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.MessageCodec.EncodeResult;
import dev.murmur.config.MurmurConfig;
import dev.murmur.crypto.ChannelKeys;
import dev.murmur.storage.Vault;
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
 * <p>Fail-closed: once a message is meant to be encrypted (group prefix, direct prefix, or encrypt-all
 * mode) the plaintext is cancelled no matter what. On any problem nothing is sent and the player sees why.
 */
public final class OutgoingHandler {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");

	private final MurmurState state;

	public OutgoingHandler(MurmurState state) {
		this.state = state;
	}

	/** @return true to let the message through unchanged, false to cancel it. */
	public boolean allowSendChatMessage(String message) {
		if (state.sendQueue().isSendingCiphertext()) {
			return true;
		}
		MurmurConfig cfg = state.config();
		boolean direct = message.startsWith(cfg.directPrefix);
		boolean group = !direct && message.startsWith(cfg.prefix);
		if (!direct && !group && !state.encryptAll()) {
			return true;
		}
		try {
			if (direct) {
				sendDirect(message.substring(cfg.directPrefix.length()));
			} else {
				sendGroup(group ? message.substring(cfg.prefix.length()).strip() : message);
			}
		} catch (RuntimeException e) {
			LOGGER.error("Murmur: encryption failed ({}); message was not sent", e.getClass().getSimpleName());
			ChatUi.error("Encryption failed. Your message was NOT sent.");
		}
		return false;
	}

	private void sendGroup(String text) {
		Optional<Vault> vault = state.vault();
		if (vault.isEmpty()) {
			ChatUi.error("Not sent. " + state.lockedHint());
			return;
		}
		Optional<ChannelKeys> channel = vault.get().primaryGroupChannel();
		if (channel.isEmpty()) {
			ChatUi.error("Not sent: you have no group key. Use /murmur key generate or /murmur key import, "
					+ "or message a contact with " + state.config().directPrefix + "name text.");
			return;
		}
		send(vault.get(), channel.get(), text);
	}

	private void sendDirect(String rest) {
		Optional<Vault> vault = state.vault();
		if (vault.isEmpty()) {
			ChatUi.error("Not sent. " + state.lockedHint());
			return;
		}
		String trimmed = rest.strip();
		int space = trimmed.indexOf(' ');
		if (space <= 0) {
			ChatUi.error("Not sent. Usage: " + state.config().directPrefix + "name your message");
			return;
		}
		String name = trimmed.substring(0, space);
		Optional<Vault.Contact> contact = vault.get().contactByName(name);
		if (contact.isEmpty()) {
			ChatUi.error("Not sent: \"" + name + "\" is not one of your contacts (/murmur contacts).");
			return;
		}
		Optional<ChannelKeys> channel = vault.get().pairChannel(contact.get());
		if (channel.isEmpty()) {
			ChatUi.error("Not sent: that contact's key is unusable. Re-import their identity.");
			return;
		}
		if (!contact.get().verified()) {
			ChatUi.info("Tip: you haven't verified " + contact.get().name() + "'s fingerprint yet (/murmur contacts).");
		}
		send(vault.get(), channel.get(), trimmed.substring(space + 1).strip());
	}

	private void send(Vault vault, ChannelKeys channel, String text) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null) {
			return;
		}
		UUID self = connection.getLocalGameProfile().id();
		MurmurConfig cfg = state.config();
		EncodeResult result = MessageCodec.encode(channel, self, System.currentTimeMillis(), text, vault.identity(),
				cfg.style, cfg.maxFrames, state.random());
		switch (result) {
			case EncodeResult.Ok ok -> {
				if (!state.sendQueue().enqueue(ok.lines())) {
					ChatUi.error("Not sent: still sending your previous messages. Wait a few seconds.");
				}
			}
			case EncodeResult.TooLong tooLong -> ChatUi.error("Message too long: it needs " + tooLong.framesNeeded()
					+ " chat lines, the limit is " + tooLong.maxFrames() + ". It was NOT sent (press Up to edit it).");
			case EncodeResult.Empty empty -> {
				// Nothing to send.
			}
		}
	}
}
