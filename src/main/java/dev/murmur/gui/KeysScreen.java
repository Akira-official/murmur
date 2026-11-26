package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import dev.murmur.crypto.GroupKey;
import dev.murmur.storage.Vault;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Group keys: generate, rotate, import/export via clipboard, remove old read-only keys. */
public final class KeysScreen extends BaseScreen {
	public KeysScreen(Screen parent, MurmurState state) {
		super(Component.literal("Murmur: group keys"), parent, state);
	}

	@Override
	protected void init() {
		Optional<Vault> vaultOpt = state.vault();
		if (vaultOpt.isEmpty()) {
			onClose();
			return;
		}
		Vault vault = vaultOpt.get();
		int y = Math.max(4, (height - 220) / 2);
		title(y);
		y += 16;
		paragraph(y, Component.literal("Everyone who has the group key can read group messages. Share it only "
				+ "outside Minecraft. The newest key is used for sending; older keys stay readable until removed.")
				.withStyle(ChatFormatting.GRAY));
		y += 40;
		List<Vault.Group> groups = vault.groups();
		if (groups.isEmpty()) {
			text(y, Component.literal("No group key yet.").withStyle(ChatFormatting.YELLOW));
			y += 14;
		}
		int shown = 0;
		for (int i = groups.size() - 1; i >= 0 && shown < 6; i--, shown++) {
			Vault.Group g = groups.get(i);
			text(y, Component.literal((g.primary() ? "● sending: " : "○ read-only: ") + g.key().fingerprint())
					.withStyle(g.primary() ? ChatFormatting.GREEN : ChatFormatting.GRAY));
			y += 12;
		}
		y += 8;
		int left = centerX() - 152;
		button(left, y, 150, Component.literal(groups.isEmpty() ? "Generate new key" : "Rotate (new key)"), b -> {
			if (groups.isEmpty()) {
				generate();
			} else {
				Screens.open(new ConfirmScreen(yes -> {
					if (yes) {
						generate();
					}
					Screens.open(this);
				}, Component.literal("Rotate the group key?"), Component.literal("A new key will be used for sending. "
						+ "Friends need the new key to read your messages; your old key stays readable.")));
			}
		});
		button(left + 154, y, 150, Component.literal("Import from clipboard"), b -> importKey());
		y += 24;
		button(left, y, 150, Component.literal("Copy sending key"), b -> {
			Optional<Vault.Group> primary = state.vault().flatMap(Vault::primaryGroup);
			if (primary.isEmpty()) {
				setStatus("No key to copy.", false);
				return;
			}
			copyToClipboard(primary.get().key().export());
			setStatus("Copied. Share it privately, then clear your clipboard.", true);
		}).active = !groups.isEmpty();
		button(left + 154, y, 150, Component.literal("Remove old keys"), b -> Screens.open(new ConfirmScreen(yes -> {
			if (yes) {
				state.vault().ifPresent(v -> {
					int n = v.removeOldGroupKeys();
					state.saveVault();
					setStatusLater(n + " old key(s) removed.");
				});
			}
			Screens.open(this);
		}, Component.literal("Remove all read-only keys?"), Component.literal("Messages sent with them can no longer be read."))))
				.active = groups.size() > 1;
		y += 30;
		statusLine(y);
		centeredButton(y + 16, Component.literal("Back"), b -> onClose());
		if (pendingStatus != null) {
			setStatus(pendingStatus, true);
			pendingStatus = null;
		}
	}

	private String pendingStatus;

	private void setStatusLater(String s) {
		pendingStatus = s;
	}

	private void generate() {
		state.vault().ifPresent(v -> {
			GroupKey key = GroupKey.generate(state.random());
			v.addGroupKey(key, true, System.currentTimeMillis());
			if (state.saveVault()) {
				pendingStatus = "New key " + key.fingerprint() + ". Use \"Copy sending key\" to share it.";
			} else {
				pendingStatus = "Key created but could not be saved to disk!";
			}
			rebuildWidgets();
		});
	}

	private void importKey() {
		Optional<GroupKey> parsed = GroupKey.parse(clipboard());
		if (parsed.isEmpty()) {
			setStatus("Clipboard has no valid key (it starts with " + GroupKey.EXPORT_PREFIX + ").", false);
			return;
		}
		state.vault().ifPresent(v -> {
			if (!v.addGroupKey(parsed.get(), true, System.currentTimeMillis())) {
				parsed.get().close();
				setStatus("You already have that key.", false);
				return;
			}
			copyToClipboard("");
			pendingStatus = state.saveVault() ? "Imported " + parsed.get().fingerprint() + " (clipboard cleared). Compare "
					+ "this fingerprint with your friends." : "Imported, but saving failed!";
			rebuildWidgets();
		});
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
