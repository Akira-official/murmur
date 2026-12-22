package dev.murmur.chat;

import dev.murmur.codec.Reassembler;
import dev.murmur.config.ConfigStore;
import dev.murmur.config.MurmurConfig;
import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.Kdf;
import dev.murmur.crypto.ReplayGuard;
import dev.murmur.storage.Keystore;
import dev.murmur.storage.Vault;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runtime state shared by handlers, commands and screens. Everything is touched on the client thread
 * only; the slow Argon2id work runs on a background thread and hands results back via
 * {@link Minecraft#execute(Runnable)}.
 */
public final class MurmurState {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");
	public static final long FRESHNESS_WINDOW_MS = 5 * 60_000L;
	public static final int MIN_PASSWORD_LENGTH = 8;

	/** Outcome of an async keystore operation, delivered on the client thread. */
	public record Outcome(boolean ok, String message) {
	}

	private final ConfigStore configStore;
	private final Path keystoreFile;
	private final SecureRandom random = new SecureRandom();
	private final ReplayGuard replayGuard = new ReplayGuard(FRESHNESS_WINDOW_MS, 4096);
	private final Reassembler reassembler = new Reassembler(64, 64 * 1024, 60_000);
	private final SendQueue sendQueue;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "murmur-keystore");
		t.setDaemon(true);
		return t;
	});

	private MurmurConfig config;
	private Vault vault;
	private Keystore.FileKey fileKey;
	private boolean busy;
	private boolean encryptAll;

	public MurmurState(ConfigStore configStore, Path keystoreFile) {
		this.configStore = configStore;
		this.keystoreFile = keystoreFile;
		this.config = configStore.load();
		this.sendQueue = new SendQueue(this);
	}

	public SecureRandom random() {
		return random;
	}

	public ReplayGuard replayGuard() {
		return replayGuard;
	}

	public Reassembler reassembler() {
		return reassembler;
	}

	public SendQueue sendQueue() {
		return sendQueue;
	}

	public MurmurConfig config() {
		return config;
	}

	public boolean encryptAll() {
		return encryptAll;
	}

	public void setEncryptAll(boolean on) {
		encryptAll = on;
	}

	public boolean keystoreExists() {
		return Files.isRegularFile(keystoreFile);
	}

	public boolean isUnlocked() {
		return vault != null;
	}

	public boolean isBusy() {
		return busy;
	}

	public Optional<Vault> vault() {
		return Optional.ofNullable(vault);
	}

	/** Human-readable reason when the vault isn't available, for error messages. */
	public String lockedHint() {
		if (busy) {
			return "Murmur is still unlocking, please wait a moment.";
		}
		return keystoreExists() ? "Murmur is locked. Type /murmur unlock." : "Murmur isn't set up yet. Type /murmur setup.";
	}

	public boolean saveConfig() {
		try {
			configStore.save(config);
			return true;
		} catch (IOException e) {
			LOGGER.error("Murmur: could not save config ({})", e.getClass().getSimpleName());
			return false;
		}
	}

	/** Persists the vault with the cached file key. Returns false (and logs) on failure. */
	public boolean saveVault() {
		if (vault == null || fileKey == null) {
			return false;
		}
		try {
			ConfigStore.AtomicFiles.write(keystoreFile, Keystore.seal(vault.toData(), fileKey, random));
			return true;
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Murmur: could not save keystore ({})", e.getClass().getSimpleName());
			return false;
		}
	}

	/** Creates a brand-new keystore protected by {@code password}. The array is wiped. */
	public void createKeystore(char[] password, Consumer<Outcome> done) {
		if (busy || keystoreExists()) {
			wipe(password);
			done.accept(new Outcome(false, keystoreExists() ? "A keystore already exists." : "Busy, try again."));
			return;
		}
		busy = true;
		worker.execute(() -> {
			Outcome outcome;
			Vault created = null;
			Keystore.FileKey key = null;
			try {
				key = Keystore.deriveNew(password, Kdf.Params.DEFAULT, random);
				created = Vault.createNew();
				ConfigStore.AtomicFiles.write(keystoreFile, Keystore.seal(created.toData(), key, random));
				outcome = new Outcome(true, "Keystore created.");
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Murmur: keystore creation failed ({})", e.getClass().getSimpleName());
				if (created != null) {
					created.close();
					created = null;
				}
				if (key != null) {
					key.close();
					key = null;
				}
				outcome = new Outcome(false, "Could not create the keystore (see log).");
			} finally {
				wipe(password);
			}
			Vault v = created;
			Keystore.FileKey k = key;
			Outcome o = outcome;
			Minecraft.getInstance().execute(() -> {
				busy = false;
				if (o.ok()) {
					install(v, k);
				}
				done.accept(o);
			});
		});
	}

	/** Unlocks the existing keystore. The array is wiped. */
	public void unlock(char[] password, Consumer<Outcome> done) {
		if (busy || vault != null) {
			wipe(password);
			done.accept(new Outcome(vault != null, vault != null ? "Already unlocked." : "Busy, try again."));
			return;
		}
		busy = true;
		worker.execute(() -> {
			Outcome outcome;
			Vault opened = null;
			Keystore.FileKey key = null;
			try {
				Keystore.Unlocked u = Keystore.open(Files.readAllBytes(keystoreFile), password);
				key = u.fileKey();
				opened = Vault.fromData(u.data());
				outcome = new Outcome(true, "Unlocked.");
			} catch (Keystore.KeystoreException e) {
				outcome = new Outcome(false, switch (e.failure()) {
					case WRONG_PASSWORD_OR_TAMPERED -> "Wrong password (or the keystore file was modified).";
					case UNSUPPORTED_FORMAT -> "This keystore was made by a newer Murmur version.";
					case MALFORMED -> "The keystore file is damaged.";
				});
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Murmur: unlock failed ({})", e.getClass().getSimpleName());
				if (key != null) {
					key.close();
					key = null;
				}
				outcome = new Outcome(false, "The keystore could not be read (see log).");
			} finally {
				wipe(password);
			}
			Vault v = opened;
			Keystore.FileKey k = key;
			Outcome o = outcome;
			Minecraft.getInstance().execute(() -> {
				busy = false;
				if (o.ok()) {
					install(v, k);
				}
				done.accept(o);
			});
		});
	}

	/** Re-encrypts the keystore under a new password (new salt). Both arrays are wiped. */
	public void changePassword(char[] newPassword, Consumer<Outcome> done) {
		if (busy || vault == null) {
			wipe(newPassword);
			done.accept(new Outcome(false, vault == null ? lockedHint() : "Busy, try again."));
			return;
		}
		busy = true;
		var data = vault.toData();
		worker.execute(() -> {
			Outcome outcome;
			Keystore.FileKey key = null;
			try {
				key = Keystore.deriveNew(newPassword, Kdf.Params.DEFAULT, random);
				ConfigStore.AtomicFiles.write(keystoreFile, Keystore.seal(data, key, random));
				outcome = new Outcome(true, "Master password changed.");
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Murmur: password change failed ({})", e.getClass().getSimpleName());
				if (key != null) {
					key.close();
					key = null;
				}
				outcome = new Outcome(false, "Could not change the password; the old one still works.");
			} finally {
				wipe(newPassword);
			}
			Keystore.FileKey k = key;
			Outcome o = outcome;
			Minecraft.getInstance().execute(() -> {
				busy = false;
				if (o.ok()) {
					if (fileKey != null) {
						fileKey.close();
					}
					fileKey = k;
				}
				done.accept(o);
			});
		});
	}

	/**
	 * Forgets all keys in memory. Encrypt-all deliberately stays on: messages are then blocked instead of
	 * silently going out as plain text.
	 */
	public void lock() {
		sendQueue.clear();
		reassembler.clear();
		if (vault != null) {
			vault.close();
			vault = null;
		}
		if (fileKey != null) {
			fileKey.close();
			fileKey = null;
		}
	}

	private void install(Vault v, Keystore.FileKey k) {
		lock();
		vault = v;
		fileKey = k;
		migrateLegacyKey();
	}

	/** v0.1 stored the group key in murmur.json; move it into the keystore once, then remove it. */
	private void migrateLegacyKey() {
		if (config.groupKey == null) {
			return;
		}
		Optional<GroupKey> legacy = GroupKey.parse(config.groupKey);
		if (legacy.isPresent()) {
			vault.addGroupKey(legacy.get(), vault.primaryGroup().isEmpty(), System.currentTimeMillis());
			if (!saveVault()) {
				return; // keep the legacy copy until it is safely in the keystore
			}
			ChatUi.success("Moved your old group key into the encrypted keystore.");
		}
		config.groupKey = null;
		saveConfig();
	}

	public static void wipe(char[] chars) {
		if (chars != null) {
			Arrays.fill(chars, '\0');
		}
	}
}
