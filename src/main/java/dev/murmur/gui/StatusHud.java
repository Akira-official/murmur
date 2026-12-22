package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Small label at the top left that answers "will what I type be encrypted?". Always visible while
 * encrypt-all is on; while it is off, shown only when the chat box is open.
 *
 * <p>Fabric's {@code HudElement} method takes a DeltaTracker on 26.3 but not on 26.4. Declaring both (without
 * {@code @Override}) lets one jar run on either version.
 */
public final class StatusHud implements HudElement {
	private static final int BACKGROUND = 0x90000000;
	private static final int WHITE = 0xFFFFFFFF;

	private final MurmurState state;

	private StatusHud(MurmurState state) {
		this.state = state;
	}

	public static void register(MurmurState state) {
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("murmur", "status"), new StatusHud(state));
	}

	/** Called by Fabric API on Minecraft 26.4. */
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		draw(graphics);
	}

	/** Called by Fabric API on Minecraft 26.3. */
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		draw(graphics);
	}

	/** Label for the current mode, or null when nothing should be drawn. */
	static Component label(MurmurState state, boolean chatOpen) {
		if (state.encryptAll()) {
			return state.isUnlocked() ? Component.literal("Murmur: encrypting all chat").withStyle(ChatFormatting.GREEN)
					: Component.literal("Murmur: locked, chat blocked").withStyle(ChatFormatting.GOLD);
		}
		return chatOpen && state.isUnlocked() ? Component.literal("Murmur: start with \"" + state.config().prefix + "\" to encrypt")
				.withStyle(ChatFormatting.GRAY) : null;
	}

	private void draw(GuiGraphicsExtractor graphics) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui.hud.isHidden()) {
			return;
		}
		Component label = label(state, mc.gui.screen() instanceof ChatScreen);
		if (label == null) {
			return;
		}
		graphics.fill(3, 3, 9 + mc.font.width(label), 16, BACKGROUND);
		graphics.text(mc.font, label, 6, 6, WHITE);
	}
}
