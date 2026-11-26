package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import dev.murmur.crypto.PublicIdentity;
import dev.murmur.storage.Vault;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Contacts: share your identity, import friends' identities, verify fingerprints, remove contacts. */
public final class ContactsScreen extends BaseScreen {
	private static final int PER_PAGE = 5;
	private int page;
	private String pendingStatus;
	private boolean pendingOk = true;

	public ContactsScreen(Screen parent, MurmurState state) {
		super(Component.literal("Murmur: contacts"), parent, state);
	}

	@Override
	protected void init() {
		Optional<Vault> vaultOpt = state.vault();
		if (vaultOpt.isEmpty()) {
			onClose();
			return;
		}
		Vault vault = vaultOpt.get();
		int y = 16;
		title(y);
		y += 14;
		text(y, Component.literal("Your fingerprint: " + vault.identity().fingerprint()).withStyle(ChatFormatting.GREEN));
		y += 14;
		int left = centerX() - 152;
		button(left, y, 150, Component.literal("Copy my identity"), b -> {
			var profile = minecraft.getUser();
			try {
				PublicIdentity me = vault.identity().publicIdentity(profile.getName(), profile.getProfileId());
				copyToClipboard(me.export());
				setStatus("Copied. Send it to friends (it's public, but they must verify the fingerprint).", true);
			} catch (IllegalArgumentException e) {
				setStatus("Your player name can't be used in an identity.", false);
			}
		});
		button(left + 154, y, 150, Component.literal("Import from clipboard"), b -> importContact(vault));
		y += 26;
		List<Vault.Contact> contacts = vault.contacts();
		int pages = Math.max(1, (contacts.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.min(page, pages - 1);
		if (contacts.isEmpty()) {
			text(y, Component.literal("No contacts yet.").withStyle(ChatFormatting.GRAY));
		}
		for (int i = page * PER_PAGE; i < Math.min(contacts.size(), (page + 1) * PER_PAGE); i++) {
			Vault.Contact c = contacts.get(i);
			addRenderableWidget(new net.minecraft.client.gui.components.StringWidget(left, y + 5, 196, 12,
					Component.literal(c.name() + "  " + c.identity().fingerprint())
							.withStyle(c.verified() ? ChatFormatting.GREEN : ChatFormatting.YELLOW), font));
			String name = c.name();
			button(left + 200, y, 52, Component.literal(c.verified() ? "Unverify" : "Verify"), b -> {
				if (c.verified()) {
					vault.setVerified(name, false);
					save("Marked " + name + " as unverified.");
					return;
				}
				Screens.open(new ConfirmScreen(yes -> {
					if (yes) {
						vault.setVerified(name, true);
						save(name + " verified.");
					}
					Screens.open(this);
				}, Component.literal("Verify " + name + "?"), Component.literal("Only confirm if " + name
						+ " told you this exact fingerprint by voice or another trusted app: " + c.identity().fingerprint())));
			});
			button(left + 256, y, 48, Component.literal("Remove"), b -> Screens.open(new ConfirmScreen(yes -> {
				if (yes) {
					vault.removeContact(name);
					save(name + " removed.");
				}
				Screens.open(this);
			}, Component.literal("Remove " + name + "?"), Component.literal("You can re-import them later."))));
			y += 24;
		}
		y = Math.max(y, 16 + 14 + 14 + 26 + PER_PAGE * 24) + 4;
		if (pages > 1) {
			button(left, y, 60, Component.literal("< Prev"), b -> {
				page = Math.max(0, page - 1);
				rebuildWidgets();
			}).active = page > 0;
			text(y + 5, Component.literal("Page " + (page + 1) + "/" + pages));
			button(left + 244, y, 60, Component.literal("Next >"), b -> {
				page = Math.min(pages - 1, page + 1);
				rebuildWidgets();
			}).active = page < pages - 1;
			y += 24;
		}
		statusLine(y + 2);
		centeredButton(y + 16, Component.literal("Back"), b -> onClose());
		if (pendingStatus != null) {
			setStatus(pendingStatus, pendingOk);
			pendingStatus = null;
		}
	}

	private void importContact(Vault vault) {
		Optional<PublicIdentity> parsed = PublicIdentity.parse(clipboard());
		if (parsed.isEmpty()) {
			setStatus("Clipboard has no valid identity (starts with " + PublicIdentity.EXPORT_PREFIX + ").", false);
			return;
		}
		PublicIdentity id = parsed.get();
		switch (vault.addContact(id, System.currentTimeMillis())) {
			case ADDED -> save("Added " + id.name() + ". Now verify their fingerprint: " + id.fingerprint());
			case ALREADY_PRESENT -> setStatus(id.name() + " is already a contact.", false);
			case IS_SELF -> setStatus("That's your own identity.", false);
			case NAME_TAKEN -> setStatus("You already have a different contact named " + id.name() + ".", false);
			case KEYS_CHANGED -> Screens.open(new ConfirmScreen(yes -> {
				if (yes) {
					vault.replaceContact(id, System.currentTimeMillis());
					save(id.name() + "'s keys replaced. Verify the new fingerprint!");
				}
				Screens.open(this);
			}, Component.literal(id.name() + "'s keys changed!").withStyle(ChatFormatting.RED),
					Component.literal("This can mean they reinstalled, or that someone is impersonating them. Only "
							+ "replace if they confirmed the new fingerprint: " + id.fingerprint())));
		}
	}

	private void save(String message) {
		boolean ok = state.saveVault();
		pendingStatus = ok ? message : "Changed, but saving to disk failed!";
		pendingOk = ok;
		rebuildWidgets();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
