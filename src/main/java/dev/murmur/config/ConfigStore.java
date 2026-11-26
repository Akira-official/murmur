package dev.murmur.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loads and saves {@link MurmurConfig} as JSON, migrating old versions. Writes are atomic. */
public final class ConfigStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final Path file;

	public ConfigStore(Path file) {
		this.file = file;
	}

	public Path file() {
		return file;
	}

	public MurmurConfig load() {
		if (!Files.exists(file)) {
			return new MurmurConfig();
		}
		try {
			return parse(Files.readString(file, StandardCharsets.UTF_8));
		} catch (IOException | JsonParseException | IllegalStateException | ClassCastException e) {
			// Keep the unreadable file (it may hold a legacy key) instead of overwriting it.
			Path backup = file.resolveSibling(file.getFileName() + ".unreadable-" + Instant.now().getEpochSecond());
			try {
				Files.move(file, backup);
				LOGGER.warn("Murmur: config file was unreadable; moved it to {} and started with defaults", backup.getFileName());
			} catch (IOException moveError) {
				LOGGER.warn("Murmur: config file was unreadable and could not be moved aside");
			}
			return new MurmurConfig();
		}
	}

	/** Parses and migrates JSON text. Visible for tests. */
	public static MurmurConfig parse(String json) {
		JsonElement root = JsonParser.parseString(json);
		if (!root.isJsonObject()) {
			throw new IllegalStateException("config root is not an object");
		}
		JsonObject obj = migrate(root.getAsJsonObject());
		MurmurConfig cfg = GSON.fromJson(obj, MurmurConfig.class);
		return (cfg == null ? new MurmurConfig() : cfg).sanitize();
	}

	/**
	 * v1 (0.1.0): prefix, displayMode, groupKey.
	 * v2: adds style/throttle (never released separately; treated like v1).
	 * v3 (0.4.0+): directPrefix, requireVerifiedSenders; groupKey is only a pending migration into the keystore.
	 * Unknown enum values fall back to defaults in sanitize().
	 */
	static JsonObject migrate(JsonObject obj) {
		int version = obj.has("configVersion") && obj.get("configVersion").isJsonPrimitive()
				? obj.get("configVersion").getAsInt() : 1;
		if (version > MurmurConfig.CURRENT_VERSION) {
			LOGGER.warn("Murmur: config is from a newer version; unknown settings are ignored");
		}
		for (String enumField : new String[] {"displayMode", "style"}) {
			if (obj.has(enumField) && !isKnownEnum(enumField, obj.get(enumField))) {
				obj.remove(enumField);
			}
		}
		obj.addProperty("configVersion", MurmurConfig.CURRENT_VERSION);
		return obj;
	}

	private static boolean isKnownEnum(String field, JsonElement value) {
		if (!value.isJsonPrimitive()) {
			return false;
		}
		String s = value.getAsString();
		try {
			if (field.equals("displayMode")) {
				MurmurConfig.DisplayMode.valueOf(s);
			} else {
				dev.murmur.codec.LineFormat.valueOf(s);
			}
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	public void save(MurmurConfig cfg) throws IOException {
		AtomicFiles.write(file, GSON.toJson(cfg).getBytes(StandardCharsets.UTF_8));
	}

	/** Atomic, owner-only file writes, shared with the keystore. */
	public static final class AtomicFiles {
		private AtomicFiles() {
		}

		public static void write(Path file, byte[] data) throws IOException {
			Files.createDirectories(file.toAbsolutePath().getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(tmp, data);
			try {
				Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
			} catch (UnsupportedOperationException | IOException ignored) {
				// Windows: no POSIX permissions; the file lives in the user's profile directory.
			}
			try {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		}
	}
}
