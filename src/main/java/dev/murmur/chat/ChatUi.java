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

	/** Test hook (used by the client game test only); null in normal play. */
	private static java.util.function.Consumer<Component> observer;

	public static void setObserver(java.util.function.Consumer<Component> o) {
		observer = o;
	}

	public static void show(Component message) {
		if (observer != null) {
			observer.accept(message);
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui != null) {
			mc.gui.hud.getChat().addClientSystemMessage(message);
		}
	}

	private static boolean addingPrivateLine;

	/** True while a decrypted line is being added; the chat log mixin then skips writing it to latest.log. */
	public static boolean isAddingPrivateLine() {
		return addingPrivateLine;
	}

	/** Shows a decrypted message without it being written to log files. */
	public static void showPrivate(Component message) {
		addingPrivateLine = true;
		try {
			show(message);
		} finally {
			addingPrivateLine = false;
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
