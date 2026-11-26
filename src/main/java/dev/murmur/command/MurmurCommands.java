package dev.murmur.command;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.murmur.chat.ChatUi;
import dev.murmur.chat.MurmurState;
import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.PublicIdentity;
import dev.murmur.gui.ContactsScreen;
import dev.murmur.gui.KeysScreen;
import dev.murmur.gui.MenuScreen;
import dev.murmur.gui.PasswordScreen;
import dev.murmur.gui.Screens;
import dev.murmur.gui.SettingsScreen;
import dev.murmur.storage.Vault;
import java.util.Optional;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Client-side {@code /murmur} commands. They run locally and are never sent to the server.
 *
 * <p>Security: no secret is ever a command argument. Fabric forwards client commands it can't parse to
 * the server, so secrets move only via the clipboard, and passwords only via the password screen.
 */
public final class MurmurCommands {
	private MurmurCommands() {
	}

	public static void register(CommandDispatcher<FabricClientCommandSource> d, MurmurState state) {
		d.register(literal("murmur")
				.executes(ctx -> status(state))
				.then(literal("menu").executes(ctx -> open(new MenuScreen(null, state))))
				.then(literal("setup").executes(ctx -> setup(state)))
				.then(literal("unlock").executes(ctx -> unlock(state)))
				.then(literal("lock").executes(ctx -> {
					state.lock();
					ChatUi.success("Locked. Keys removed from memory.");
					return 1;
				}))
				.then(literal("settings").executes(ctx -> needVault(state) ? open(new SettingsScreen(null, state)) : 0))
				.then(literal("on").executes(ctx -> setMode(state, true)))
				.then(literal("off").executes(ctx -> setMode(state, false)))
				.then(literal("toggle").executes(ctx -> setMode(state, !state.encryptAll())))
				.then(literal("key")
						.executes(ctx -> needVault(state) ? open(new KeysScreen(null, state)) : 0)
						.then(literal("generate").executes(ctx -> generate(state, false))
								.then(literal("confirm").executes(ctx -> generate(state, true))))
						.then(literal("rotate").executes(ctx -> generate(state, true)))
						.then(literal("import").executes(ctx -> importKey(state)))
						.then(literal("export").executes(ctx -> exportKey(state)))
						.then(literal("fingerprint").executes(ctx -> keyFingerprint(state))))
				.then(literal("id")
						.then(literal("export").executes(ctx -> exportIdentity(state)))
						.then(literal("fingerprint").executes(ctx -> {
							state.vault().ifPresentOrElse(v -> ChatUi.info("Your fingerprint: " + v.identity().fingerprint()),
									() -> ChatUi.error(state.lockedHint()));
							return 1;
						})))
				.then(literal("contacts").executes(ctx -> needVault(state) ? open(new ContactsScreen(null, state)) : 0))
				.then(literal("contact")
						.then(literal("import").executes(ctx -> importContact(state)))
						.then(literal("list").executes(ctx -> listContacts(state)))
						.then(literal("verify").then(argument("name", StringArgumentType.word())
								.executes(ctx -> verify(state, StringArgumentType.getString(ctx, "name"), true))))
						.then(literal("unverify").then(argument("name", StringArgumentType.word())
								.executes(ctx -> verify(state, StringArgumentType.getString(ctx, "name"), false))))
						.then(literal("remove").then(argument("name", StringArgumentType.word())
								.executes(ctx -> removeContact(state, StringArgumentType.getString(ctx, "name")))))));
	}

	public static int setMode(MurmurState state, boolean on) {
		state.setEncryptAll(on);
		Component msg = on ? Component.literal("Encrypted chat ON").withStyle(ChatFormatting.GREEN)
				: Component.literal("Encrypted chat OFF (plain text)").withStyle(ChatFormatting.YELLOW);
		ChatUi.actionBar(msg);
		ChatUi.show(ChatUi.tag().append(msg));
		if (on && state.vault().flatMap(Vault::primaryGroup).isEmpty()) {
			ChatUi.error(state.isUnlocked() ? "You have no group key; messages will be blocked until you add one."
					: state.lockedHint());
		}
		return 1;
	}

	private static int open(net.minecraft.client.gui.screens.Screen screen) {
		Screens.openNextTick(screen);
		return 1;
	}

	private static boolean needVault(MurmurState state) {
		if (state.isUnlocked()) {
			return true;
		}
		ChatUi.error(state.lockedHint());
		return false;
	}

	private static int setup(MurmurState state) {
		if (state.keystoreExists()) {
			ChatUi.info("Murmur is already set up." + (state.isUnlocked() ? "" : " Type /murmur unlock."));
			return 0;
		}
		return open(new PasswordScreen(PasswordScreen.Mode.CREATE, null, state));
	}

	private static int unlock(MurmurState state) {
		if (!state.keystoreExists()) {
			return setup(state);
		}
		if (state.isUnlocked()) {
			ChatUi.info("Already unlocked.");
			return 1;
		}
		return open(new PasswordScreen(PasswordScreen.Mode.UNLOCK, null, state));
	}

	private static int status(MurmurState state) {
		ChatUi.info(!state.keystoreExists() ? "Not set up. Type /murmur setup."
				: state.isUnlocked() ? "Unlocked." : "Locked. Type /murmur unlock.");
		state.vault().ifPresent(v -> {
			ChatUi.info("Your fingerprint: " + v.identity().fingerprint());
			ChatUi.info("Group key: " + v.primaryGroup().map(g -> g.key().fingerprint()).orElse("none")
					+ " | contacts: " + v.contacts().size());
		});
		ChatUi.info("Encrypt-all: " + (state.encryptAll() ? "ON" : "off") + " | group prefix \"" + state.config().prefix
				+ "\" | private: \"" + state.config().directPrefix + "name text\"");
		ChatUi.info("Commands: menu, setup, unlock, lock, on, off, settings, key, contacts, id export, contact import");
		return 1;
	}

	private static int generate(MurmurState state, boolean confirmed) {
		if (!needVault(state)) {
			return 0;
		}
		Vault v = state.vault().orElseThrow();
		if (v.primaryGroup().isPresent() && !confirmed) {
			ChatUi.error("You already have a group key. /murmur key rotate makes a new sending key "
					+ "(the old one stays readable).");
			return 0;
		}
		GroupKey key = GroupKey.generate(state.random());
		v.addGroupKey(key, true, System.currentTimeMillis());
		if (!state.saveVault()) {
			ChatUi.error("Key created but could not be saved to disk!");
			return 0;
		}
		ChatUi.success("New group key. Fingerprint: " + key.fingerprint());
		ChatUi.info("/murmur key export copies it. Share it with friends OUTSIDE Minecraft.");
		return 1;
	}

	private static int importKey(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		Minecraft mc = Minecraft.getInstance();
		Optional<GroupKey> parsed = GroupKey.parse(mc.keyboardHandler.getClipboard());
		if (parsed.isEmpty()) {
			ChatUi.error("Clipboard has no valid group key (it starts with " + GroupKey.EXPORT_PREFIX + ").");
			return 0;
		}
		Vault v = state.vault().orElseThrow();
		if (!v.addGroupKey(parsed.get(), true, System.currentTimeMillis())) {
			parsed.get().close();
			ChatUi.info("You already have that key.");
			return 1;
		}
		mc.keyboardHandler.setClipboard("");
		if (!state.saveVault()) {
			ChatUi.error("Imported, but saving to disk failed!");
			return 0;
		}
		ChatUi.success("Key imported (clipboard cleared). Fingerprint: " + parsed.get().fingerprint());
		ChatUi.info("Compare it with your friends by voice to be sure it matches.");
		return 1;
	}

	private static int exportKey(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		Optional<Vault.Group> g = state.vault().orElseThrow().primaryGroup();
		if (g.isEmpty()) {
			ChatUi.error("No group key. /murmur key generate first.");
			return 0;
		}
		Minecraft.getInstance().keyboardHandler.setClipboard(g.get().key().export());
		ChatUi.success("Group key copied. Fingerprint: " + g.get().key().fingerprint());
		ChatUi.error("Anyone with it can read group messages. Share privately, never in game chat; clear your clipboard after.");
		return 1;
	}

	private static int keyFingerprint(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		ChatUi.info(state.vault().orElseThrow().primaryGroup().map(g -> "Group key fingerprint: " + g.key().fingerprint())
				.orElse("No group key."));
		return 1;
	}

	private static int exportIdentity(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		Minecraft mc = Minecraft.getInstance();
		try {
			PublicIdentity me = state.vault().orElseThrow().identity()
					.publicIdentity(mc.getUser().getName(), mc.getUser().getProfileId());
			mc.keyboardHandler.setClipboard(me.export());
			ChatUi.success("Your identity was copied. Send it to friends; they must check your fingerprint: " + me.fingerprint());
			return 1;
		} catch (IllegalArgumentException e) {
			ChatUi.error("Your player name can't be used in an identity.");
			return 0;
		}
	}

	private static int importContact(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		Optional<PublicIdentity> parsed = PublicIdentity.parse(Minecraft.getInstance().keyboardHandler.getClipboard());
		if (parsed.isEmpty()) {
			ChatUi.error("Clipboard has no valid identity (it starts with " + PublicIdentity.EXPORT_PREFIX + ").");
			return 0;
		}
		PublicIdentity id = parsed.get();
		Vault v = state.vault().orElseThrow();
		switch (v.addContact(id, System.currentTimeMillis())) {
			case ADDED -> {
				if (state.saveVault()) {
					ChatUi.success("Added " + id.name() + ". Verify their fingerprint by voice: " + id.fingerprint());
					ChatUi.info("Then run /murmur contact verify " + id.name());
				} else {
					ChatUi.error("Added, but saving failed!");
				}
			}
			case ALREADY_PRESENT -> ChatUi.info(id.name() + " is already a contact.");
			case IS_SELF -> ChatUi.error("That's your own identity.");
			case NAME_TAKEN -> ChatUi.error("You already have a different contact named " + id.name() + ".");
			case KEYS_CHANGED -> {
				ChatUi.error(id.name() + "'s keys CHANGED. This could be impersonation. Use /murmur contacts to "
						+ "review and replace them only after confirming the new fingerprint.");
				open(new ContactsScreen(null, state));
			}
		}
		return 1;
	}

	private static int listContacts(MurmurState state) {
		if (!needVault(state)) {
			return 0;
		}
		var contacts = state.vault().orElseThrow().contacts();
		if (contacts.isEmpty()) {
			ChatUi.info("No contacts. /murmur contact import adds one from your clipboard.");
		}
		for (Vault.Contact c : contacts) {
			ChatUi.show(ChatUi.tag().append(Component.literal(c.name() + " " + c.identity().fingerprint()
					+ (c.verified() ? " (verified)" : " (NOT verified)"))
					.withStyle(c.verified() ? ChatFormatting.GREEN : ChatFormatting.YELLOW)));
		}
		return 1;
	}

	private static int verify(MurmurState state, String name, boolean verified) {
		if (!needVault(state)) {
			return 0;
		}
		if (!state.vault().orElseThrow().setVerified(name, verified)) {
			ChatUi.error("No contact named " + name + ".");
			return 0;
		}
		state.saveVault();
		ChatUi.success(name + (verified ? " marked as verified." : " marked as not verified."));
		return 1;
	}

	private static int removeContact(MurmurState state, String name) {
		if (!needVault(state)) {
			return 0;
		}
		if (!state.vault().orElseThrow().removeContact(name)) {
			ChatUi.error("No contact named " + name + ".");
			return 0;
		}
		state.saveVault();
		ChatUi.success(name + " removed.");
		return 1;
	}
}
