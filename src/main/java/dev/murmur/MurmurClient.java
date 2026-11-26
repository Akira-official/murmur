package dev.murmur;

import com.mojang.blaze3d.platform.InputConstants;
import dev.murmur.chat.IncomingHandler;
import dev.murmur.chat.MurmurState;
import dev.murmur.chat.OutgoingHandler;
import dev.murmur.command.MurmurCommands;
import dev.murmur.config.ConfigStore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MurmurClient implements ClientModInitializer {
	public static final String MOD_ID = "murmur";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		MurmurState state = new MurmurState(new ConfigStore(FabricLoader.getInstance().getConfigDir().resolve("murmur.json")));
		OutgoingHandler outgoing = new OutgoingHandler(state);
		IncomingHandler incoming = new IncomingHandler(state);

		ClientSendMessageEvents.ALLOW_CHAT.register(outgoing::allowSendChatMessage);
		ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, receptionTimestamp) ->
				incoming.allowChat(message, signed, sender));
		ClientReceiveMessageEvents.ALLOW_GAME.register(incoming::allowGame);

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
				MurmurCommands.register(dispatcher, state));

		// Unbound by default to avoid clashing with other mods; set it in Options > Controls.
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		KeyMapping toggleKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.murmur.toggle", InputConstants.UNKNOWN.getValue(), category));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggleKey.consumeClick()) {
				MurmurCommands.setMode(state, !state.encryptAll());
			}
		});

		LOGGER.info("Murmur initialized");
	}
}
