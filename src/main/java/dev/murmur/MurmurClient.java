package dev.murmur;

import com.mojang.blaze3d.platform.InputConstants;
import dev.murmur.chat.ChatUi;
import dev.murmur.chat.IncomingHandler;
import dev.murmur.chat.MurmurState;
import dev.murmur.chat.OutgoingHandler;
import dev.murmur.command.MurmurCommands;
import dev.murmur.config.ConfigStore;
import dev.murmur.gui.MenuScreen;
import dev.murmur.gui.Screens;
import dev.murmur.gui.StatusHud;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MurmurClient implements ClientModInitializer {
	public static final String MOD_ID = "murmur";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static MurmurState instance;

	/** The running state (for the client game test). */
	public static MurmurState state() {
		return instance;
	}

	@Override
	public void onInitializeClient() {
		Path configDir = FabricLoader.getInstance().getConfigDir();
		MurmurState state = instance = new MurmurState(new ConfigStore(configDir.resolve("murmur.json")),
				configDir.resolve("murmur-keystore.dat"));
		OutgoingHandler outgoing = new OutgoingHandler(state);
		IncomingHandler incoming = new IncomingHandler(state);

		ClientSendMessageEvents.ALLOW_CHAT.register(outgoing::allowSendChatMessage);
		ClientSendMessageEvents.ALLOW_COMMAND.register(outgoing::allowSendCommand);
		ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, receptionTimestamp) ->
				incoming.allowChat(message, signed, sender));
		ClientReceiveMessageEvents.ALLOW_GAME.register(incoming::allowGame);

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
				MurmurCommands.register(dispatcher, state));

		// Both unbound by default to avoid clashing with other mods; set them in Options > Controls.
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		KeyMapping toggleKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.murmur.toggle", InputConstants.UNKNOWN.getValue(), category));
		KeyMapping menuKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.murmur.menu", InputConstants.UNKNOWN.getValue(), category));

		StatusHud.register(state);

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggleKey.consumeClick()) {
				MurmurCommands.setMode(state, !state.encryptAll());
			}
			while (menuKey.consumeClick()) {
				Screens.open(new MenuScreen(null, state));
			}
			Screens.tick();
			state.sendQueue().tick();
			incoming.tick();
		});

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			if (!state.keystoreExists()) {
				ChatUi.info("Encrypted chat is installed. Type /murmur setup to create your keys.");
			} else if (!state.isUnlocked()) {
				ChatUi.info("Murmur is locked. Type /murmur unlock to read and send encrypted messages.");
			}
			if (state.encryptAll()) {
				ChatUi.info("Encrypt-all is still ON from before. /murmur off turns it off.");
			}
		});
		// Never carry queued lines or partial messages over to another server. Encrypt-all stays on, so
		// reconnecting (or a proxy moving you between servers) can't silently switch you to plain text.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			state.sendQueue().clear();
			state.reassembler().clear();
		});

		LOGGER.info("Murmur initialized");
	}
}
