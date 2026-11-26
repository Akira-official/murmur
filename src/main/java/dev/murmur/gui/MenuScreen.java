package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Murmur's main menu: status plus entry points to keys, contacts, settings and locking. */
public final class MenuScreen extends BaseScreen {
	public MenuScreen(Screen parent, MurmurState state) {
		super(Component.literal("Murmur: encrypted chat"), parent, state);
	}

	@Override
	protected void init() {
		// Content is ~200px tall; center it so it fits even at small window sizes / large GUI scales.
		int y = Math.max(6, (height - 200) / 2);
		title(y);
		y += 18;
		if (!state.keystoreExists()) {
			paragraph(y, Component.literal("Welcome! First, create a master password. It protects your keys on this "
					+ "computer.").withStyle(ChatFormatting.GRAY));
			centeredButton(y + 40, Component.literal("Set up Murmur"),
					b -> Screens.open(new PasswordScreen(PasswordScreen.Mode.CREATE, this, state)));
			centeredButton(y + 66, Component.literal("Close"), b -> onClose());
			return;
		}
		if (!state.isUnlocked()) {
			text(y, Component.literal("Locked").withStyle(ChatFormatting.GOLD));
			centeredButton(y + 20, Component.literal("Unlock"),
					b -> Screens.open(new PasswordScreen(PasswordScreen.Mode.UNLOCK, this, state)));
			centeredButton(y + 46, Component.literal("Close"), b -> onClose());
			return;
		}
		var vault = state.vault().orElseThrow();
		text(y, Component.literal("Unlocked. Your fingerprint: " + vault.identity().fingerprint()).withStyle(ChatFormatting.GREEN));
		text(y + 12, Component.literal(state.encryptAll() ? "Encrypt-all mode: ON" : "Encrypt-all mode: off (use \""
				+ state.config().prefix + "\" or \"" + state.config().directPrefix + "name\")").withStyle(ChatFormatting.GRAY));
		y += 32;
		centeredButton(y, Component.literal("Group keys (" + vault.groups().size() + ")"),
				b -> Screens.open(new KeysScreen(this, state)));
		centeredButton(y + 24, Component.literal("Contacts (" + vault.contacts().size() + ")"),
				b -> Screens.open(new ContactsScreen(this, state)));
		centeredButton(y + 48, Component.literal("Settings"), b -> Screens.open(new SettingsScreen(this, state)));
		centeredButton(y + 72, Component.literal(state.encryptAll() ? "Turn encrypt-all OFF" : "Turn encrypt-all ON"), b -> {
			state.setEncryptAll(!state.encryptAll());
			rebuildWidgets();
		});
		button(centerX() - 100, y + 96, 98, Component.literal("Change password"),
				b -> Screens.open(new PasswordScreen(PasswordScreen.Mode.CHANGE, this, state)));
		button(centerX() + 2, y + 96, 98, Component.literal("Lock now"), b -> {
			state.lock();
			rebuildWidgets();
		});
		centeredButton(y + 128, Component.literal("Done"), b -> onClose());
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
