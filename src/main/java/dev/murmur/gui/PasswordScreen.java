package dev.murmur.gui;

import dev.murmur.chat.ChatUi;
import dev.murmur.chat.MurmurState;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Create, unlock, or change the keystore master password. The password never touches chat. */
public final class PasswordScreen extends BaseScreen {
	public enum Mode { CREATE, UNLOCK, CHANGE }

	private final Mode mode;
	private EditBox first;
	private EditBox second;
	private Button confirm;

	public PasswordScreen(Mode mode, Screen parent, MurmurState state) {
		super(Component.literal(switch (mode) {
			case CREATE -> "Murmur: create master password";
			case UNLOCK -> "Murmur: unlock";
			case CHANGE -> "Murmur: change master password";
		}), parent, state);
		this.mode = mode;
	}

	@Override
	protected void init() {
		int y = height / 4;
		title(y - 30);
		paragraph(y - 12, Component.literal(switch (mode) {
			case CREATE -> "This password encrypts your keys on disk. It cannot be recovered: if you forget it, "
					+ "you must create new keys. Use at least " + MurmurState.MIN_PASSWORD_LENGTH + " characters.";
			case UNLOCK -> "Enter your master password to load your keys.";
			case CHANGE -> "Choose a new master password (at least " + MurmurState.MIN_PASSWORD_LENGTH + " characters).";
		}).withStyle(ChatFormatting.GRAY));
		first = passwordBox(y + 30, Component.literal("Password"));
		if (mode != Mode.UNLOCK) {
			second = passwordBox(y + 56, Component.literal("Repeat password"));
		}
		int by = y + (mode == Mode.UNLOCK ? 62 : 88);
		confirm = button(centerX() - 102, by, 100, Component.literal(mode == Mode.UNLOCK ? "Unlock" : "Save"), b -> submit());
		button(centerX() + 2, by, 100, Component.literal("Cancel"), b -> onClose());
		statusLine(by + 28);
		setInitialFocus(first);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		// Enter submits (GLFW_KEY_ENTER = 257, KP_ENTER = 335).
		if ((event.key() == 257 || event.key() == 335) && confirm.active) {
			submit();
			return true;
		}
		return super.keyPressed(event);
	}

	private void submit() {
		char[] pw = first.getValue().toCharArray();
		if (mode != Mode.UNLOCK) {
			if (pw.length < MurmurState.MIN_PASSWORD_LENGTH) {
				MurmurState.wipe(pw);
				setStatus("Too short: use at least " + MurmurState.MIN_PASSWORD_LENGTH + " characters.", false);
				return;
			}
			if (!first.getValue().equals(second.getValue())) {
				MurmurState.wipe(pw);
				setStatus("The two passwords don't match.", false);
				return;
			}
		} else if (pw.length == 0) {
			setStatus("Enter your password.", false);
			return;
		}
		first.setValue("");
		if (second != null) {
			second.setValue("");
		}
		confirm.active = false;
		setStatus("Working... (this takes a moment on purpose)", true);
		java.util.function.Consumer<MurmurState.Outcome> done = outcome -> {
			if (minecraft.gui.screen() != this) {
				// The player closed this screen meanwhile; report in chat instead.
				if (outcome.ok()) {
					ChatUi.success(outcome.message());
				} else {
					ChatUi.error(outcome.message());
				}
				return;
			}
			if (outcome.ok()) {
				ChatUi.success(outcome.message());
				Screens.open(mode == Mode.CHANGE ? parent : new MenuScreen(null, state));
			} else {
				confirm.active = true;
				setStatus(outcome.message(), false);
			}
		};
		switch (mode) {
			case CREATE -> state.createKeystore(pw, done);
			case UNLOCK -> state.unlock(pw, done);
			case CHANGE -> state.changePassword(pw, done);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
