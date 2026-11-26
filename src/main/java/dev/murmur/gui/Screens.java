package dev.murmur.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Opens screens on the next client tick. Commands run while the chat screen is open, and the chat screen
 * closes right after the command, which would immediately close a screen opened from inside the command.
 */
public final class Screens {
	private static Screen pending;

	private Screens() {
	}

	public static void openNextTick(Screen screen) {
		pending = screen;
	}

	public static void open(Screen screen) {
		Minecraft.getInstance().gui.setScreen(screen);
	}

	public static void tick() {
		if (pending != null) {
			Screen s = pending;
			pending = null;
			open(s);
		}
	}
}
