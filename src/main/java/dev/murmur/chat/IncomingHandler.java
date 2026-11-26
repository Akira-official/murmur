package dev.murmur.chat;

import com.mojang.authlib.GameProfile;
import dev.murmur.codec.ChatText;
import dev.murmur.codec.MessageCodec;
import dev.murmur.config.MurmurConfig.DisplayMode;
import dev.murmur.crypto.ChatPayload;
import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.ReplayGuard;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
 * Hooked to Fabric's {@code ClientReceiveMessageEvents.ALLOW_CHAT} (player chat, signed or not) and
 * {@code ALLOW_GAME} (system messages, used by servers whose plugins reformat chat).
 *
 * <p>Every failure path returns true, i.e. the original line is shown untouched. Nothing here throws.
 */
public final class IncomingHandler {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final MurmurState state;

	public IncomingHandler(MurmurState state) {
		this.state = state;
	}

	public boolean allowChat(Component message, PlayerChatMessage signed, GameProfile sender) {
		try {
			String raw = signed != null ? signed.signedContent() : message.getString();
			UUID transportSender = sender != null ? sender.id() : null;
			String transportName = sender != null ? sender.name() : null;
			return handle(raw, transportSender, transportName);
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

	private boolean handle(String raw, UUID transportSender, String transportName) {
		Optional<GroupKey> key = state.key();
		if (key.isEmpty() || raw == null) {
			return true;
		}
		Optional<MessageCodec.Decoded> decoded = MessageCodec.decode(key.get(), raw);
		if (decoded.isEmpty()) {
			return true;
		}
		ChatPayload payload = decoded.get().payload();
		// Sender binding: if the server told us who sent this line, it must be the author inside the
		// authenticated payload. Stops non-key-holders from re-posting someone else's ciphertext as theirs.
		if (transportSender != null && !transportSender.equals(payload.sender())) {
			return true;
		}
		ReplayGuard.Verdict verdict = state.replayGuard().check(decoded.get().nonce(), payload.timestampMs(),
				System.currentTimeMillis());
		if (verdict != ReplayGuard.Verdict.ACCEPT) {
			return true;
		}
		ChatUi.show(render(payload, transportSender != null, transportName, key.get().fingerprint()));
		return state.config().displayMode == DisplayMode.BOTH;
	}

	private static Component render(ChatPayload payload, boolean senderVerified, String transportName,
			String fingerprint) {
		String name = transportName != null ? transportName : lookupName(payload.sender());
		String sentAt = LocalTime.ofInstant(Instant.ofEpochMilli(payload.timestampMs()), ZoneId.systemDefault()).format(TIME);
		MutableComponent hover = Component.literal("Decrypted by Murmur\n").withStyle(ChatFormatting.AQUA)
				.append(Component.literal("Key fingerprint: " + fingerprint + "\n").withStyle(ChatFormatting.GRAY))
				.append(Component.literal("Sent at: " + sentAt + "\n").withStyle(ChatFormatting.GRAY))
				.append(senderVerified
						? Component.literal("Sender matches the server's chat sender").withStyle(ChatFormatting.GREEN)
						: Component.literal("Sender taken from the message (server sent it as a system line)")
								.withStyle(ChatFormatting.YELLOW));
		MutableComponent badge = Component.literal("[E2E] ")
				.withStyle(style -> style.withColor(senderVerified ? ChatFormatting.DARK_AQUA : ChatFormatting.GOLD)
						.withHoverEvent(new HoverEvent.ShowText(hover)));
		return badge
				.append(Component.literal("<" + ChatText.sanitizeForDisplay(name) + "> ").withStyle(ChatFormatting.AQUA))
				.append(Component.literal(ChatText.sanitizeForDisplay(payload.text())).withStyle(ChatFormatting.WHITE));
	}

	private static String lookupName(UUID uuid) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null) {
			PlayerInfo info = connection.getPlayerInfo(uuid);
			if (info != null) {
				return info.getProfile().name();
			}
		}
		return "?" + uuid.toString().substring(0, 8);
	}
}
