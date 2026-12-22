package dev.murmur.chat;

import com.mojang.authlib.GameProfile;
import dev.murmur.codec.ChatText;
import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.Reassembler;
import dev.murmur.config.MurmurConfig.DisplayMode;
import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.MessageCrypto;
import dev.murmur.crypto.ReplayGuard;
import dev.murmur.storage.Vault;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.PlayerChatMessage;

/**
 * Hooked to Fabric's {@code ClientReceiveMessageEvents.ALLOW_CHAT} (player chat) and {@code ALLOW_GAME}
 * (system lines, used by servers whose plugins reformat chat). Returning true shows the original line.
 * Nothing here throws into the game.
 */
public final class IncomingHandler {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final int MAX_SENDER_CANDIDATES = 1000;

	private enum Trust { VERIFIED, KNOWN, SELF, UNVERIFIED }

	private final MurmurState state;
	private long lastWarningAt;

	public IncomingHandler(MurmurState state) {
		this.state = state;
	}

	public boolean allowChat(Component message, PlayerChatMessage signed, GameProfile sender) {
		try {
			String raw = signed != null ? signed.signedContent() : message.getString();
			return handle(raw, sender != null ? sender.id() : null, sender != null ? sender.name() : null);
		} catch (RuntimeException e) {
			return true;
		}
	}

	public boolean allowGame(Component message, boolean overlay) {
		if (overlay) {
			return true;
		}
		try {
			return handle(message.getString(), null, null);
		} catch (RuntimeException e) {
			return true;
		}
	}

	/** Called every client tick: reports multi-line messages that never completed. */
	public void tick() {
		List<Reassembler.Key> expired = state.reassembler().expire(System.currentTimeMillis());
		if (!expired.isEmpty()) {
			warn("An encrypted message was incomplete (some lines never arrived) and was dropped.");
		}
	}

	private boolean handle(String raw, UUID transportSender, String transportName) {
		Optional<Vault> vaultOpt = state.vault();
		if (vaultOpt.isEmpty() || raw == null) {
			return true;
		}
		Vault vault = vaultOpt.get();
		Optional<MessageCodec.FrameHit> hit = MessageCodec.findFrame(vault.receiveChannels(), raw);
		if (hit.isEmpty()) {
			return true;
		}
		boolean showOriginal = state.config().displayMode == DisplayMode.BOTH;
		ChannelKeys channel = hit.get().channel();
		Reassembler.Key key = new Reassembler.Key(channel.idHex(),
				transportSender != null ? transportSender.toString() : "?", hit.get().frame().msgId());
		Reassembler.Result result = state.reassembler().accept(key, hit.get().frame(), System.currentTimeMillis());
		if (!(result instanceof Reassembler.Result.Complete complete)) {
			return showOriginal; // partial or duplicate frame: hidden in replace mode
		}
		Optional<MessageCodec.Message> msg = MessageCodec.open(channel, complete.blob(), senderCandidates(vault, transportSender));
		if (msg.isEmpty()) {
			// Recognised but undecryptable: wrong sender binding or tampering. Show the raw line for single frames.
			if (hit.get().frame().total() > 1) {
				warn("An encrypted message was damaged or changed on the way and was dropped.");
				return showOriginal;
			}
			return true;
		}
		MessageCrypto.Opened opened = msg.get().opened();
		Optional<Vault.ChannelInfo> info = vault.channelInfo(channel);
		if (info.isEmpty()) {
			return true;
		}
		Optional<Trust> trust = authenticate(vault, info.get(), opened);
		if (trust.isEmpty()) {
			warn("Rejected a message claiming to be from " + displayName(opened.sender(), transportName, vault)
					+ ": its signature is invalid (possible impersonation).");
			return showOriginal;
		}
		// Checked after the signature, so a forged message can't trigger the clock notice below.
		long now = System.currentTimeMillis();
		ReplayGuard.Verdict verdict = state.replayGuard().check(opened.nonce(), opened.timestampMs(), now);
		if (verdict == ReplayGuard.Verdict.STALE) {
			long minutes = Math.max(1, Math.abs(now - opened.timestampMs()) / 60_000);
			warn("Ignored a message from " + displayName(opened.sender(), transportName, vault) + ": its time is about "
					+ minutes + " min " + (opened.timestampMs() < now ? "behind" : "ahead of") + " your clock. Either one of your "
					+ "computer clocks is wrong, or someone re-posted an old message.");
			return showOriginal;
		}
		if (verdict == ReplayGuard.Verdict.REPLAY) {
			return showOriginal;
		}
		if (trust.get() == Trust.UNVERIFIED && info.get().group() != null && state.config().requireVerifiedSenders) {
			return showOriginal;
		}
		ChatUi.showPrivate(render(vault, info.get(), opened, msg.get().text(), trust.get(), transportSender != null,
				transportName));
		return showOriginal;
	}

	/**
	 * Signature rules. Contacts always sign; if the sender is a known contact (or ourselves), a valid
	 * signature from exactly that identity is required. Unknown senders in a group are shown as unverified.
	 * Empty result = reject.
	 */
	private Optional<Trust> authenticate(Vault vault, Vault.ChannelInfo info, MessageCrypto.Opened opened) {
		UUID self = selfUuid();
		if (opened.sender().equals(self)) {
			return opened.signed() && vault.identity().verifyOwn(opened.signedData(), opened.signature())
					? Optional.of(Trust.SELF) : Optional.empty();
		}
		Optional<Vault.Contact> contact = vault.contactForUuid(opened.sender());
		if (info.contact() != null && (contact.isEmpty() || !contact.get().equals(info.contact()))) {
			return Optional.empty(); // a pairwise channel only carries messages from that contact (or us)
		}
		if (contact.isPresent()) {
			if (!opened.signed() || !contact.get().identity().verify(opened.signedData(), opened.signature())) {
				return Optional.empty();
			}
			return Optional.of(contact.get().verified() ? Trust.VERIFIED : Trust.KNOWN);
		}
		return Optional.of(Trust.UNVERIFIED);
	}

	private static List<UUID> senderCandidates(Vault vault, UUID transportSender) {
		List<UUID> out = new ArrayList<>();
		if (transportSender != null) {
			out.add(transportSender);
			return out;
		}
		UUID self = selfUuid();
		if (self != null) {
			out.add(self);
		}
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null) {
			for (UUID id : connection.getOnlinePlayerIds()) {
				if (out.size() >= MAX_SENDER_CANDIDATES) {
					break;
				}
				if (!id.equals(self)) {
					out.add(id);
				}
			}
		}
		// Chat relayed from another server of the same network: contacts may not be in this player list.
		for (Vault.Contact c : vault.contacts()) {
			out.add(c.identity().uuid());
			out.add(c.identity().offlineUuid());
		}
		return out;
	}

	private Component render(Vault vault, Vault.ChannelInfo info, MessageCrypto.Opened opened, String text, Trust trust,
			boolean serverNamedSender, String transportName) {
		String name = displayName(opened.sender(), transportName, vault);
		String sentAt = LocalTime.ofInstant(Instant.ofEpochMilli(opened.timestampMs()), ZoneId.systemDefault()).format(TIME);
		boolean direct = info.contact() != null;
		ChatFormatting badgeColor = switch (trust) {
			case VERIFIED, SELF -> ChatFormatting.GREEN;
			case KNOWN -> ChatFormatting.AQUA;
			case UNVERIFIED -> ChatFormatting.GOLD;
		};
		String trustText = switch (trust) {
			case VERIFIED -> "Signed by a verified contact";
			case KNOWN -> "Signed by a contact (fingerprint not yet verified)";
			case SELF -> "Sent by you";
			case UNVERIFIED -> "Sender is not one of your contacts: anyone with the group key could have written this";
		};
		MutableComponent hover = Component.literal(direct ? "Private message (only you two can read it)\n"
				: "Group message (key: " + info.group().key().fingerprint() + ")\n").withStyle(ChatFormatting.AQUA)
				.append(Component.literal(trustText + "\n").withStyle(badgeColor))
				.append(Component.literal("Sent at " + sentAt + "\n").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(serverNamedSender ? "Server-reported sender matches"
						: "Server sent this as a system line").withStyle(ChatFormatting.GRAY));
		String badgeText = direct ? "[DM] " : (trust == Trust.UNVERIFIED ? "[E2E?] " : "[E2E] ");
		MutableComponent badge = Component.literal(badgeText)
				.withStyle(style -> style.withColor(badgeColor).withHoverEvent(new HoverEvent.ShowText(hover)));
		String who;
		if (direct) {
			who = trust == Trust.SELF ? "you → " + ChatText.sanitizeForDisplay(info.contact().name())
					: ChatText.sanitizeForDisplay(name) + " → you";
		} else {
			who = ChatText.sanitizeForDisplay(name);
		}
		return badge.append(Component.literal("<" + who + "> ")
				.withStyle(direct ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.AQUA))
				.append(Component.literal(ChatText.sanitizeForDisplay(text)).withStyle(ChatFormatting.WHITE));
	}

	private static String displayName(UUID sender, String transportName, Vault vault) {
		if (transportName != null) {
			return transportName;
		}
		Optional<Vault.Contact> c = vault.contactForUuid(sender);
		if (c.isPresent()) {
			return c.get().name();
		}
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null) {
			PlayerInfo info = connection.getPlayerInfo(sender);
			if (info != null) {
				return info.getProfile().name();
			}
		}
		return "?" + sender.toString().substring(0, 8);
	}

	private static UUID selfUuid() {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		return connection == null ? null : connection.getLocalGameProfile().id();
	}

	private void warn(String text) {
		long now = System.currentTimeMillis();
		if (now - lastWarningAt > 5000) {
			lastWarningAt = now;
			ChatUi.error(text);
		}
	}
}
