package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Shared layout helpers. All Murmur screens are built from vanilla widgets only. */
abstract class BaseScreen extends Screen {
	protected static final int BUTTON_W = 200;
	protected static final int BUTTON_H = 20;
	protected final Screen parent;
	protected final MurmurState state;
	private StringWidget status;

	protected BaseScreen(Component title, Screen parent, MurmurState state) {
		super(title);
		this.parent = parent;
		this.state = state;
	}

	@Override
	public void onClose() {
		Screens.open(parent);
	}

	protected int centerX() {
		return width / 2;
	}

	protected void title(int y) {
		text(y, title.copy().withStyle(ChatFormatting.BOLD));
	}

	/** Horizontally centered single line (StringWidget itself draws left-aligned). */
	protected StringWidget text(int y, Component text) {
		int w = Math.min(font.width(text), width - 8);
		return addRenderableWidget(new StringWidget(centerX() - w / 2, y, w, 12, text, font));
	}

	protected MultiLineTextWidget paragraph(int y, Component text) {
		MultiLineTextWidget w = new MultiLineTextWidget(0, y, text, font).setMaxWidth(Math.min(width - 40, 360)).setCentered(true);
		w.setX(centerX() - w.getWidth() / 2);
		return addRenderableWidget(w);
	}

	protected Button button(int x, int y, int w, Component label, Button.OnPress onPress) {
		return addRenderableWidget(Button.builder(label, onPress).bounds(x, y, w, BUTTON_H).build());
	}

	protected Button centeredButton(int y, Component label, Button.OnPress onPress) {
		return button(centerX() - BUTTON_W / 2, y, BUTTON_W, label, onPress);
	}

	protected EditBox passwordBox(int y, Component hint) {
		EditBox box = new EditBox(font, centerX() - BUTTON_W / 2, y, BUTTON_W, BUTTON_H, hint);
		box.setMaxLength(128);
		box.addFormatter((text, firstPos) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
		return addRenderableWidget(box);
	}

	protected EditBox textBox(int x, int y, int w, String value, int maxLength, Component hint) {
		EditBox box = new EditBox(font, x, y, w, BUTTON_H, hint);
		box.setMaxLength(maxLength);
		box.setValue(value);
		return addRenderableWidget(box);
	}

	/** A status line at the bottom area for feedback (errors in red, success in green). */
	protected void statusLine(int y) {
		statusY = y;
		status = text(y, Component.empty());
	}

	private int statusY;

	protected void setStatus(String message, boolean ok) {
		if (status != null) {
			removeWidget(status);
			status = text(statusY, Component.literal(message).withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED));
		}
	}

	protected void copyToClipboard(String value) {
		minecraft.keyboardHandler.setClipboard(value);
	}

	protected String clipboard() {
		String s = minecraft.keyboardHandler.getClipboard();
		return s == null ? "" : s;
	}
}
