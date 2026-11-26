package dev.murmur.chat;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Local-only chat output. Nothing here is ever sent to the server. */
public final class ChatUi {
	private ChatUi() {
	}

	public static MutableComponent tag() {
		return Component.literal("[Murmur] ").withStyle(ChatFormatting.DARK_AQUA);
	}

	public static void show(Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui != null) {
			mc.gui.hud.getChat().addClientSystemMessage(message);
		}
	}

	public static void info(String text) {
		show(tag().append(Component.literal(text).withStyle(ChatFormatting.GRAY)));
	}

	public static void success(String text) {
		show(tag().append(Component.literal(text).withStyle(ChatFormatting.GREEN)));
	}

	public static void error(String text) {
		show(tag().append(Component.literal(text).withStyle(ChatFormatting.RED)));
	}

	public static void actionBar(Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.sendOverlayMessage(message);
		}
	}
}
