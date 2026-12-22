package dev.murmur.chat;

import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.MessageCodec.EncodeResult;
import dev.murmur.codec.SendRouter;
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
 * Text that only looks like it was meant to be encrypted ({@link SendRouter}) is held back until the player
 * sends it a second time.
 */
public final class OutgoingHandler {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");

	/** Sending the same held-back text again within this time means "yes, send it as plain text". */
	private static final long CONFIRM_WINDOW_MS = 15_000;

	private final MurmurState state;
	private String heldBack;
	private long heldBackAt;

	public OutgoingHandler(MurmurState state) {
		this.state = state;
	}

	/** @return true to let the message through unchanged, false to cancel it. */
	public boolean allowSendChatMessage(String message) {
		if (state.sendQueue().isSendingCiphertext()) {
			return true;
		}
		MurmurConfig cfg = state.config();
		SendRouter.Route route = SendRouter.route(message, cfg.prefix, cfg.directPrefix, state.encryptAll());
		try {
			switch (route.kind()) {
				case PLAIN -> {
					return true;
				}
				case SUSPICIOUS -> {
					return confirmedPlain(message, "That looks like a mistyped \"" + cfg.prefix + "\" or \"" + cfg.directPrefix
							+ "\", so it was NOT sent. To encrypt, put a space after the prefix.");
				}
				case DIRECT -> sendDirect(route.text());
				case GROUP -> sendGroup(route.text());
			}
		} catch (RuntimeException e) {
			LOGGER.error("Murmur: encryption failed ({}); message was not sent", e.getClass().getSimpleName());
			ChatUi.error("Encryption failed. Your message was NOT sent.");
		}
		return false;
	}

	/**
	 * Slash commands are never encrypted, so /msg and friends would send readable text even in encrypt-all
	 * mode. Hooked to {@code ClientSendMessageEvents.ALLOW_COMMAND}; {@code command} has no leading slash.
	 */
	public boolean allowSendCommand(String command) {
		MurmurConfig cfg = state.config();
		if (!SendRouter.isPlaintextChatCommand(command, cfg.prefix, cfg.directPrefix, state.encryptAll())) {
			return true;
		}
		return confirmedPlain("/" + command, "Commands can't be encrypted, so that was NOT sent. For a private message use "
				+ cfg.directPrefix + "name text.");
	}

	/** Holds text back the first time; lets it through if the player repeats it on purpose. */
	private boolean confirmedPlain(String text, String why) {
		long now = System.currentTimeMillis();
		if (text.equals(heldBack) && now - heldBackAt <= CONFIRM_WINDOW_MS) {
			heldBack = null;
			return true;
		}
		heldBack = text;
		heldBackAt = now;
		ChatUi.error(why);
		ChatUi.info("To send it as plain, readable text anyway, press Up and Enter within 15 seconds.");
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
