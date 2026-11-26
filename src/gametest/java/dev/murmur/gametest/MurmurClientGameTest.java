package dev.murmur.gametest;

import dev.murmur.MurmurClient;
import dev.murmur.chat.ChatUi;
import dev.murmur.chat.MurmurState;
import dev.murmur.codec.LineFormat;
import dev.murmur.codec.MessageCodec;
import dev.murmur.codec.Wordlist;
import dev.murmur.config.MurmurConfig;
import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.Identity;
import dev.murmur.gui.ContactsScreen;
import dev.murmur.gui.KeysScreen;
import dev.murmur.gui.MenuScreen;
import dev.murmur.gui.PasswordScreen;
import dev.murmur.gui.SettingsScreen;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;

/**
 * End-to-end test in the real game: keystore setup, commands, sending (compact + multi-line words),
 * decrypting the server echo, replay and impersonation rejection, locking, and, throughout, a server-side
 * recorder proving the server never receives plaintext.
 */
public final class MurmurClientGameTest implements FabricClientGameTest {
	private static final String PASSWORD = "correct horse battery staple";

	private final List<String> serverSaw = new CopyOnWriteArrayList<>();
	private final List<String> shown = new CopyOnWriteArrayList<>();

	@Override
	public void runTest(ClientGameTestContext ctx) {
		ServerMessageEvents.CHAT_MESSAGE.register((message, player, params) -> serverSaw.add(message.signedContent()));
		ChatUi.setObserver(c -> shown.add(c.getString()));
		MurmurState state = MurmurClient.state();
		check(state != null, "mod state available");

		try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
			sp.getConnection().waitForChunksDownload();

			// 1. Not set up: an encrypted message must be blocked, never sent as plaintext.
			chat(ctx, "@e top secret alpha");
			ctx.waitTicks(20);
			assertServerNeverSaw("secret");
			check(shown.stream().anyMatch(s -> s.contains("Not sent")), "user told why message was blocked");

			// 2. Create the keystore (Argon2id runs off-thread).
			ctx.runOnClient(mc -> state.createKeystore(PASSWORD.toCharArray(), o -> { }));
			ctx.waitFor(mc -> state.isUnlocked(), 20 * 60);
			Path keystore = FabricLoader.getInstance().getConfigDir().resolve("murmur-keystore.dat");
			check(Files.isRegularFile(keystore), "keystore file written");

			// 3. Client command generates the group key.
			ctx.runOnClient(mc -> mc.getConnection().sendCommand("murmur key generate"));
			ctx.waitFor(mc -> state.vault().flatMap(v -> v.primaryGroup()).isPresent(), 100);
			assertServerNeverSaw("murmur key");

			// 4. Compact single-line message: server sees gibberish, we see plaintext.
			int before = serverSaw.size();
			chat(ctx, "@e hello from murmur");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.contains("hello from murmur") && s.startsWith("[E2E]")), 200);
			check(serverSaw.size() == before + 1, "exactly one chat line sent");
			String compactLine = serverSaw.get(before);
			check(compactLine.matches("[A-Za-z0-9_-]+") && compactLine.length() <= 256, "compact line is base64url");
			assertServerNeverSaw("hello");

			// 5. Words style, long multi-line message, reassembled after throttled sending.
			ctx.runOnClient(mc -> state.config().style = LineFormat.WORDS);
			String longText = "This is a much longer encrypted message that needs several chat lines in words mode, "
					+ "sent slowly so the server never kicks us for spam. The end!";
			before = serverSaw.size();
			chat(ctx, "@e " + longText);
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.contains("The end!")), 20 * 40);
			int lines = serverSaw.size() - before;
			check(lines > 1, "multi-line message used " + lines + " lines");
			for (String l : serverSaw.subList(before, serverSaw.size())) {
				for (String w : l.split(" ")) {
					check(Wordlist.get().indexOf(w) >= 0, "every token is a wordlist word");
				}
			}
			assertServerNeverSaw("longer");
			ctx.runOnClient(mc -> state.config().style = LineFormat.COMPACT);

			// 6. Encrypt-all mode: plain typing gets encrypted.
			ctx.runOnClient(mc -> state.setEncryptAll(true));
			chat(ctx, "encrypt all works");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.contains("encrypt all works")), 200);
			assertServerNeverSaw("encrypt all");
			ctx.runOnClient(mc -> state.setEncryptAll(false));

			// 7. Replay: re-broadcasting an earlier ciphertext as a system line must not display again.
			long shownBefore = shown.stream().filter(s -> s.contains("hello from murmur")).count();
			sp.getServer().runCommand("tellraw @a \"" + compactLine + "\"");
			ctx.waitTicks(20);
			check(shown.stream().filter(s -> s.contains("hello from murmur")).count() == shownBefore, "replay rejected");

			// 8. Impersonation: another group-key holder forges a message claiming to be us.
			UUID self = ctx.computeOnClient(mc -> mc.getConnection().getLocalGameProfile().id());
			ChannelKeys group = ctx.computeOnClient(mc -> state.vault().orElseThrow().primaryGroupChannel().orElseThrow());
			var forged = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(group, self, System.currentTimeMillis(),
					"forged diamonds please", Identity.generate(), LineFormat.COMPACT, 8, new SecureRandom());
			sp.getServer().runCommand("tellraw @a \"" + forged.lines().get(0) + "\"");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.contains("Rejected a message")), 100);
			check(shown.stream().noneMatch(s -> s.contains("forged diamonds")), "forged text never displayed");

			// 9. Tampered line: flipping a character must not display or crash.
			char c = compactLine.charAt(40);
			String tampered = compactLine.substring(0, 40) + (c == 'a' ? 'b' : 'a') + compactLine.substring(41);
			sp.getServer().runCommand("tellraw @a \"" + tampered + "\"");
			ctx.waitTicks(10);

			// 10. Lock: keys gone, sending blocked without leaking.
			ctx.runOnClient(mc -> state.lock());
			chat(ctx, "@e top secret bravo");
			ctx.waitTicks(20);
			assertServerNeverSaw("secret");

			// 11. Unlock: wrong password fails, right password works.
			String[] result = new String[1];
			ctx.runOnClient(mc -> state.unlock("wrong password!".toCharArray(), o -> result[0] = o.message()));
			ctx.waitFor(mc -> result[0] != null, 20 * 60);
			check(!state.isUnlocked() && result[0].startsWith("Wrong password"), "wrong password rejected");
			ctx.runOnClient(mc -> state.unlock(PASSWORD.toCharArray(), o -> { }));
			ctx.waitFor(mc -> state.isUnlocked(), 20 * 60);
			check(state.vault().orElseThrow().primaryGroup().isPresent(), "group key survived lock/unlock");

			// 12. At-rest check: the keystore file holds no readable secrets.
			String raw = new String(Files.readAllBytes(keystore), StandardCharsets.ISO_8859_1);
			check(!raw.contains("murmur-key-v1") && !raw.contains("murmur-id-v1"), "keystore encrypted at rest");
			check(state.config().displayMode == MurmurConfig.DisplayMode.REPLACE, "default display mode");

			// 13. GUI: every screen opens, buttons work, and screenshots are saved for visual review.
			ctx.setScreen(() -> new MenuScreen(null, state));
			ctx.waitTicks(5);
			shot(ctx, "murmur-menu");
			ctx.clickScreenButton("Group keys (1)");
			ctx.waitForScreen(KeysScreen.class);
			shot(ctx, "murmur-keys");
			ctx.clickScreenButton("Rotate (new key)");
			ctx.waitForScreen(net.minecraft.client.gui.screens.ConfirmScreen.class);
			shot(ctx, "murmur-confirm");
			ctx.clickScreenButton("Yes");
			ctx.waitForScreen(KeysScreen.class);
			check(state.vault().orElseThrow().groups().size() == 2, "rotation added a key");
			shot(ctx, "murmur-keys-rotated");
			ctx.clickScreenButton("Back");
			ctx.waitForScreen(MenuScreen.class);

			String friendId = Identity.generate().publicIdentity("Friend_1", UUID.randomUUID()).export();
			ctx.runOnClient(mc -> mc.keyboardHandler.setClipboard(friendId));
			ctx.clickScreenButton("Contacts (0)");
			ctx.waitForScreen(ContactsScreen.class);
			ctx.clickScreenButton("Import from clipboard");
			ctx.waitTicks(3);
			check(state.vault().orElseThrow().contactByName("friend_1").isPresent(), "contact imported via GUI");
			shot(ctx, "murmur-contacts");
			ctx.clickScreenButton("Verify");
			ctx.waitForScreen(net.minecraft.client.gui.screens.ConfirmScreen.class);
			ctx.clickScreenButton("Yes");
			ctx.waitForScreen(ContactsScreen.class);
			check(state.vault().orElseThrow().contactByName("Friend_1").orElseThrow().verified(), "contact verified");
			ctx.clickScreenButton("Back");
			ctx.waitForScreen(MenuScreen.class);

			ctx.clickScreenButton("Settings");
			ctx.waitForScreen(SettingsScreen.class);
			shot(ctx, "murmur-settings");
			ctx.clickScreenButton("Encrypted text looks like: random characters (fewer lines)");
			ctx.clickScreenButton("Save");
			ctx.waitForScreen(MenuScreen.class);
			check(state.config().style == LineFormat.WORDS, "settings saved");

			ctx.setScreen(() -> new PasswordScreen(PasswordScreen.Mode.CHANGE, null, state));
			ctx.waitTicks(5);
			shot(ctx, "murmur-password");
			ctx.setScreen(() -> null);

			// Contact data survives a lock/unlock cycle.
			ctx.runOnClient(mc -> state.lock());
			ctx.runOnClient(mc -> state.unlock(PASSWORD.toCharArray(), o -> { }));
			ctx.waitFor(mc -> state.isUnlocked(), 20 * 60);
			check(state.vault().orElseThrow().contactByName("Friend_1").orElseThrow().verified(), "contacts persisted");
			check(state.vault().orElseThrow().groups().size() == 2, "rotated keys persisted");
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		} finally {
			ChatUi.setObserver(null);
		}
	}

	private static void shot(ClientGameTestContext ctx, String name) {
		Path p = ctx.takeScreenshot(name);
		System.out.println("MURMUR_SCREENSHOT " + p.toAbsolutePath());
	}

	private static void chat(ClientGameTestContext ctx, String text) {
		ctx.runOnClient(mc -> mc.getConnection().sendChat(text));
	}

	private void assertServerNeverSaw(String needle) {
		for (String s : serverSaw) {
			check(!s.toLowerCase(java.util.Locale.ROOT).contains(needle.toLowerCase(java.util.Locale.ROOT)),
					"server received plaintext containing '" + needle + "'");
		}
	}

	private static void check(boolean condition, String what) {
		if (!condition) {
			throw new AssertionError("Check failed: " + what);
		}
	}
}
