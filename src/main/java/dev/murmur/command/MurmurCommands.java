package dev.murmur.command;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import dev.murmur.chat.ChatUi;
import dev.murmur.chat.MurmurState;
import dev.murmur.codec.MessageCodec;
import dev.murmur.config.MurmurConfig.DisplayMode;
import dev.murmur.crypto.GroupKey;
import java.util.Optional;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Client-side {@code /murmur} commands. These run locally and are never sent to the server.
 *
 * <p>Security note: keys are moved only through the clipboard, never typed as command arguments. Fabric
 * forwards client commands it cannot parse to the server, so a secret in an argument could leak on a typo.
 */
public final class MurmurCommands {
	private MurmurCommands() {
	}

	public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher, MurmurState state) {
		dispatcher.register(literal("murmur")
				.executes(ctx -> status(state))
				.then(literal("on").executes(ctx -> setMode(state, true)))
				.then(literal("off").executes(ctx -> setMode(state, false)))
				.then(literal("toggle").executes(ctx -> setMode(state, !state.encryptAll())))
				.then(literal("display")
						.then(literal("replace").executes(ctx -> setDisplay(state, DisplayMode.REPLACE)))
						.then(literal("both").executes(ctx -> setDisplay(state, DisplayMode.BOTH))))
				.then(literal("key")
						.then(literal("generate")
								.executes(ctx -> generate(state, false))
								.then(literal("confirm").executes(ctx -> generate(state, true))))
						.then(literal("import")
								.executes(ctx -> importKey(ctx, state, false))
								.then(literal("confirm").executes(ctx -> importKey(ctx, state, true))))
						.then(literal("export").executes(ctx -> exportKey(ctx, state)))
						.then(literal("fingerprint").executes(ctx -> fingerprint(state)))
						.then(literal("remove")
								.executes(ctx -> {
									ChatUi.info("This deletes your key from this computer. Type /murmur key remove confirm to proceed.");
									return 1;
								})
								.then(literal("confirm").executes(ctx -> removeKey(state))))));
	}

	public static int setMode(MurmurState state, boolean on) {
		state.setEncryptAll(on);
		Component msg = on
				? Component.literal("Encrypted chat ON").withStyle(ChatFormatting.GREEN)
				: Component.literal("Encrypted chat OFF (plain text)").withStyle(ChatFormatting.YELLOW);
		ChatUi.actionBar(msg);
		ChatUi.show(ChatUi.tag().append(msg));
		if (on && state.key().isEmpty()) {
			ChatUi.error("You have no key yet; messages will be blocked until you set one.");
		}
		return 1;
	}

	private static int status(MurmurState state) {
		ChatUi.info("Mode: " + (state.encryptAll() ? "encrypt every message" : "plain (use prefix \""
				+ state.config().prefix + "\" to encrypt one message)"));
		ChatUi.info("Key: " + state.key().map(k -> "set, fingerprint " + k.fingerprint()).orElse("none"));
		ChatUi.info("Display: " + state.config().displayMode.name().toLowerCase(java.util.Locale.ROOT)
				+ ", max " + MessageCodec.MAX_TEXT_BYTES + " bytes per message");
		ChatUi.info("Commands: on, off, toggle, display <replace|both>, key <generate|import|export|fingerprint|remove>");
		return 1;
	}

	private static int setDisplay(MurmurState state, DisplayMode mode) {
		state.config().displayMode = mode;
		if (state.save()) {
			ChatUi.success("Display mode: " + mode.name().toLowerCase(java.util.Locale.ROOT));
		} else {
			ChatUi.error("Could not save settings.");
		}
		return 1;
	}

	private static int generate(MurmurState state, boolean confirmed) {
		if (state.key().isPresent() && !confirmed) {
			ChatUi.error("You already have a key. Replacing it means you can no longer read messages sent with it.");
			ChatUi.info("Type /murmur key generate confirm to replace it.");
			return 0;
		}
		GroupKey key = GroupKey.generate(state.random());
		if (!state.setKey(key)) {
			key.close();
			ChatUi.error("Could not save the new key; nothing changed.");
			return 0;
		}
		ChatUi.success("New key created. Fingerprint: " + key.fingerprint());
		ChatUi.info("Use /murmur key export to copy it, then share it with friends OUTSIDE Minecraft "
				+ "(never in game chat).");
		return 1;
	}

	private static int importKey(CommandContext<FabricClientCommandSource> ctx, MurmurState state, boolean confirmed) {
		Minecraft mc = ctx.getSource().getClient();
		String clip = mc.keyboardHandler.getClipboard();
		Optional<GroupKey> parsed = GroupKey.parse(clip);
		if (parsed.isEmpty()) {
			ChatUi.error("Clipboard does not contain a valid Murmur key (it should start with "
					+ GroupKey.EXPORT_PREFIX + ").");
			return 0;
		}
		GroupKey key = parsed.get();
		if (state.key().map(k -> k.sameKeyAs(key)).orElse(false)) {
			key.close();
			ChatUi.info("That key is already active.");
			return 1;
		}
		if (state.key().isPresent() && !confirmed) {
			key.close();
			ChatUi.error("You already have a different key. Type /murmur key import confirm to replace it.");
			return 0;
		}
		if (!state.setKey(key)) {
			key.close();
			ChatUi.error("Could not save the key; nothing changed.");
			return 0;
		}
		mc.keyboardHandler.setClipboard("");
		ChatUi.success("Key imported and clipboard cleared. Fingerprint: " + key.fingerprint());
		ChatUi.info("Compare this fingerprint with your friend (voice or another app) to make sure it matches.");
		return 1;
	}

	private static int exportKey(CommandContext<FabricClientCommandSource> ctx, MurmurState state) {
		Optional<GroupKey> key = state.key();
		if (key.isEmpty()) {
			ChatUi.error("No key to export. Use /murmur key generate first.");
			return 0;
		}
		ctx.getSource().getClient().keyboardHandler.setClipboard(key.get().export());
		ChatUi.success("Key copied to clipboard. Fingerprint: " + key.get().fingerprint());
		ChatUi.error("Anyone with this key can read your messages. Share it privately, never in game chat, "
				+ "and clear your clipboard afterwards.");
		return 1;
	}

	private static int fingerprint(MurmurState state) {
		ChatUi.info(state.key().map(k -> "Key fingerprint: " + k.fingerprint()).orElse("No key set."));
		return 1;
	}

	private static int removeKey(MurmurState state) {
		if (state.key().isEmpty()) {
			ChatUi.info("No key set.");
			return 1;
		}
		if (state.setKey(null)) {
			state.setEncryptAll(false);
			ChatUi.success("Key removed. Encrypted mode turned off.");
			return 1;
		}
		ChatUi.error("Could not save; key not removed.");
		return 0;
	}
}
