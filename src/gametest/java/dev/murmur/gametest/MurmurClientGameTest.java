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
import dev.murmur.crypto.PublicIdentity;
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
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.ChatComponent;

/**
 * End-to-end test in the real game: keystore setup, commands, sending (compact + multi-line words),
 * decrypting the server echo, replay and impersonation rejection, locking, and, throughout, a server-side
 * recorder proving the server never receives plaintext.
 */
public final class MurmurClientGameTest implements FabricClientGameTest {
	private static final String PASSWORD = "correct horse battery staple";

	private final List<String> serverSaw = new CopyOnWriteArrayList<>();
	private final List<String> shown = new CopyOnWriteArrayList<>();
	/** Lines the client received from the server and displayed unchanged. */
	private final List<String> received = new CopyOnWriteArrayList<>();

	@Override
	public void runTest(ClientGameTestContext ctx) {
		ServerMessageEvents.CHAT_MESSAGE.register((message, player, params) -> serverSaw.add(message.signedContent()));
		ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, at) -> received.add(message.getString()));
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

			// 6b. In encrypt-all mode /msg is held back (commands can't be encrypted) unless repeated on purpose.
			String self0 = ctx.computeOnClient(mc -> mc.getUser().getName());
			command(ctx, "msg " + self0 + " whisper charlie");
			ctx.waitTicks(20);
			check(shownContains("Commands can't be encrypted"), "held-back command explained");
			check(received.stream().noneMatch(s -> s.contains("whisper charlie")), "/msg did not reach the server");
			command(ctx, "msg " + self0 + " whisper charlie");
			ctx.waitFor(mc -> received.stream().anyMatch(s -> s.contains("whisper charlie")), 100);
			ctx.runOnClient(mc -> state.setEncryptAll(false));

			// 6c. Mistyped prefixes: wrong case still encrypts, a missing space is held back.
			chat(ctx, "@E upper case delta");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.startsWith("[E2E]") && s.contains("upper case delta")), 200);
			chat(ctx, "@etypo delta");
			ctx.waitTicks(20);
			check(shownContains("looks like a mistyped"), "typo explained");
			assertServerNeverSaw("delta");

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
			ctx.runOnClient(mc -> state.setEncryptAll(true));
			chat(ctx, "another secret while locked");
			ctx.waitTicks(20);
			assertServerNeverSaw("secret");
			ctx.runOnClient(mc -> state.setEncryptAll(false));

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

			Identity friend = Identity.generate();
			UUID friendUuid = UUID.randomUUID();
			String friendId = friend.publicIdentity("Alex", friendUuid).export();
			ctx.runOnClient(mc -> mc.keyboardHandler.setClipboard(friendId));
			ctx.clickScreenButton("Contacts (0)");
			ctx.waitForScreen(ContactsScreen.class);
			ctx.clickScreenButton("Import from clipboard");
			ctx.waitTicks(3);
			check(state.vault().orElseThrow().contactByName("alex").isPresent(), "contact imported via GUI");
			shot(ctx, "murmur-contacts");
			ctx.clickScreenButton("Verify");
			ctx.waitForScreen(net.minecraft.client.gui.screens.ConfirmScreen.class);
			ctx.clickScreenButton("Yes");
			ctx.waitForScreen(ContactsScreen.class);
			check(state.vault().orElseThrow().contactByName("Alex").orElseThrow().verified(), "contact verified");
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
			check(state.vault().orElseThrow().contactByName("Alex").orElseThrow().verified(), "contacts persisted");
			check(state.vault().orElseThrow().groups().size() == 2, "rotated keys persisted");

			// 14. Private message to a contact: only the contact's keys open what the server received.
			ctx.runOnClient(mc -> state.config().style = LineFormat.COMPACT);
			before = serverSaw.size();
			chat(ctx, "@>alex private golf");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.startsWith("[DM] <you → Alex>") && s.contains("private golf")), 200);
			String dmLine = serverSaw.get(before);
			assertServerNeverSaw("golf");
			PublicIdentity me = ctx.computeOnClient(mc -> state.vault().orElseThrow().identity().publicIdentity(self0, self));
			ChannelKeys friendSide = friend.pairChannel(me);
			var dmHit = MessageCodec.findFrame(List.of(friendSide), dmLine).orElseThrow();
			check(MessageCodec.open(friendSide, dmHit.frame().data(), List.of(self)).orElseThrow().text().equals("private golf"),
					"contact can read the private message");
			ChannelKeys groupNow = ctx.computeOnClient(mc -> state.vault().orElseThrow().primaryGroupChannel().orElseThrow());
			check(MessageCodec.findFrame(List.of(groupNow), dmLine).isEmpty(), "group key can't read a private message");

			// 15. Private message from the contact, relayed as a system line.
			long now = System.currentTimeMillis();
			tellraw(sp, line(friendSide, friendUuid, now, "reply hotel", friend, LineFormat.COMPACT));
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.startsWith("[DM] <Alex → you>") && s.contains("reply hotel")), 100);

			// 16. A friend whose clock is 20 minutes slow: not shown, but explained instead of vanishing.
			ctx.waitTicks(110); // warnings are limited to one per 5 s
			tellraw(sp, line(friendSide, friendUuid, now - 20 * 60_000L, "old india", friend, LineFormat.COMPACT));
			ctx.waitFor(mc -> shownContains("Ignored a message from Alex: its time is about 20 min behind"), 100);
			check(!shownContains("old india"), "stale text not shown");

			showcase(ctx, sp, state, groupNow, friendSide, friend, friendUuid);
			ctx.runOnClient(mc -> state.setEncryptAll(true));
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}

		// 17. Encrypt-all survives leaving and joining, so nobody drops to plain text without noticing.
		try (TestSingleplayerContext second = ctx.worldBuilder().create()) {
			second.getConnection().waitForChunksDownload();
			check(state.encryptAll() && shownContains("Encrypt-all is still ON"), "encrypt-all kept and announced");
			chat(ctx, "typed after rejoining juliet");
			ctx.waitFor(mc -> shown.stream().anyMatch(s -> s.startsWith("[E2E]") && s.contains("juliet")), 200);
			assertServerNeverSaw("juliet");
		}
		ctx.runOnClient(mc -> state.setEncryptAll(false));
		assertNothingLogged();
		ChatUi.setObserver(null);
	}

	/** 18. Reads the real latest.log: no decrypted text may be in it. A marker proves the log is flushed. */
	private void assertNothingLogged() {
		String marker = "murmur-log-marker-" + UUID.randomUUID();
		MurmurClient.LOGGER.info(marker);
		Path log = FabricLoader.getInstance().getGameDir().resolve("logs/latest.log");
		String content = "";
		try {
			for (int i = 0; i < 50 && !content.contains(marker); i++) {
				Thread.sleep(100);
				content = Files.readString(log, StandardCharsets.UTF_8);
			}
		} catch (java.io.IOException | InterruptedException e) {
			throw new AssertionError(e);
		}
		check(content.contains(marker), "log file is readable and flushed");
		for (String secret : List.of("hello from murmur", "much longer encrypted", "encrypt all works", "upper case delta",
				"private golf", "reply hotel", "old india", "juliet", "forged diamonds", "top secret", "murmur-key-v1:")) {
			check(!content.contains(secret), "'" + secret + "' must not be in latest.log");
		}
	}

	/** Takes the README pictures: the same chat with and without the key. */
	private void showcase(ClientGameTestContext ctx, TestSingleplayerContext sp, MurmurState state, ChannelKeys group,
			ChannelKeys dm, Identity friend, UUID friendUuid) {
		long now = System.currentTimeMillis();
		List<String> lines = List.of(
				"<Alex> " + line(group, friendUuid, now, "found the stronghold! meet me at the old bridge", friend, LineFormat.COMPACT),
				"<Alex> " + line(group, friendUuid, now + 1, "bring 12 ender eyes", friend, LineFormat.COMPACT),
				"<Alex> " + line(dm, friendUuid, now + 2, "the spare diamonds are under your bed", friend, LineFormat.COMPACT));
		ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
		lines.forEach(l -> tellraw(sp, l));
		ctx.waitFor(mc -> shownContains("spare diamonds"), 100);
		ctx.runOnClient(mc -> mc.gui.openChatScreen(ChatComponent.ChatMethod.MESSAGE));
		ctx.waitTicks(5);
		ctx.getInput().typeChars("@e on my way");
		ctx.waitTicks(5);
		readme(ctx, "chat-with-key");
		ctx.setScreen(() -> null);
		ctx.runOnClient(mc -> mc.gui.hud.getChat().discardDraft());

		ctx.runOnClient(mc -> {
			state.lock();
			mc.gui.hud.getChat().clearMessages(true);
		});
		lines.forEach(l -> tellraw(sp, l));
		ctx.waitTicks(10);
		ctx.runOnClient(mc -> mc.gui.openChatScreen(ChatComponent.ChatMethod.MESSAGE));
		ctx.waitTicks(5);
		readme(ctx, "chat-without-key");
		ctx.setScreen(() -> null);

		ctx.runOnClient(mc -> state.unlock(PASSWORD.toCharArray(), o -> { }));
		ctx.waitFor(mc -> state.isUnlocked(), 20 * 60);
		for (var screen : List.of(java.util.Map.entry("menu", (java.util.function.Supplier<net.minecraft.client.gui.screens.Screen>)
				() -> new MenuScreen(null, state)), java.util.Map.entry("contacts",
				(java.util.function.Supplier<net.minecraft.client.gui.screens.Screen>) () -> new ContactsScreen(null, state)))) {
			ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
			ctx.setScreen(screen.getValue());
			ctx.waitTicks(5);
			readme(ctx, screen.getKey());
		}
		ctx.setScreen(() -> null);
	}

	private static void readme(ClientGameTestContext ctx, String name) {
		ctx.takeScreenshot(TestScreenshotOptions.of("readme-" + name).disableCounterPrefix());
	}

	private static String line(ChannelKeys channel, UUID sender, long at, String text, Identity signer, LineFormat format) {
		var ok = (MessageCodec.EncodeResult.Ok) MessageCodec.encode(channel, sender, at, text, signer, format, 1,
				new SecureRandom());
		return ok.lines().get(0);
	}

	private static void tellraw(TestSingleplayerContext sp, String line) {
		sp.getServer().runCommand("tellraw @a \"" + line + "\"");
	}

	private static void command(ClientGameTestContext ctx, String command) {
		ctx.runOnClient(mc -> mc.getConnection().sendCommand(command));
	}

	private boolean shownContains(String text) {
		return shown.stream().anyMatch(s -> s.contains(text));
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
