package dev.murmur.chat;

import dev.murmur.config.ConfigStore;
import dev.murmur.config.MurmurConfig;
import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.ReplayGuard;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runtime state shared by the chat handlers and commands. All access happens on the client thread. */
public final class MurmurState {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");
	/** Accept messages whose sender clock is within 5 minutes of ours. */
	public static final long FRESHNESS_WINDOW_MS = 5 * 60_000L;
	private static final int REPLAY_CAPACITY = 4096;

	private final ConfigStore store;
	private final SecureRandom random = new SecureRandom();
	private final ReplayGuard replayGuard = new ReplayGuard(FRESHNESS_WINDOW_MS, REPLAY_CAPACITY);
	private MurmurConfig config;
	private GroupKey key;
	/** Encrypt every chat message. Deliberately not persisted: each session starts in plain mode. */
	private boolean encryptAll;

	public MurmurState(ConfigStore store) {
		this.store = store;
		this.config = store.load();
		if (config.groupKey != null) {
			Optional<GroupKey> parsed = GroupKey.parse(config.groupKey);
			if (parsed.isPresent()) {
				key = parsed.get();
			} else {
				LOGGER.warn("Murmur: stored group key is invalid and was ignored");
			}
		}
	}

	public SecureRandom random() {
		return random;
	}

	public ReplayGuard replayGuard() {
		return replayGuard;
	}

	public MurmurConfig config() {
		return config;
	}

	public Optional<GroupKey> key() {
		return Optional.ofNullable(key);
	}

	public boolean encryptAll() {
		return encryptAll;
	}

	public void setEncryptAll(boolean on) {
		encryptAll = on;
	}

	/** Replaces the active key and persists it. Returns false if saving failed (old key kept). */
	public boolean setKey(GroupKey newKey) {
		String previous = config.groupKey;
		config.groupKey = newKey == null ? null : newKey.export();
		if (!save()) {
			config.groupKey = previous;
			return false;
		}
		GroupKey old = key;
		key = newKey;
		if (old != null && old != newKey) {
			old.close();
		}
		replayGuard.clear();
		return true;
	}

	public boolean save() {
		try {
			store.save(config);
			return true;
		} catch (IOException e) {
			LOGGER.error("Murmur: could not save config ({})", e.getClass().getSimpleName());
			return false;
		}
	}
}
