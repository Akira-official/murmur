package dev.murmur.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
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

/** Loads and saves {@link MurmurConfig} as JSON. Writes are atomic so a crash can't corrupt the file. */
public final class ConfigStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("murmur");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final Path file;

	public ConfigStore(Path file) {
		this.file = file;
	}

	public MurmurConfig load() {
		if (!Files.exists(file)) {
			return new MurmurConfig();
		}
		try {
			MurmurConfig cfg = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MurmurConfig.class);
			return cfg == null ? new MurmurConfig() : cfg.sanitize();
		} catch (IOException | JsonParseException | IllegalStateException e) {
			// Keep the unreadable file (it may hold the user's key) instead of overwriting it.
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

	public void save(MurmurConfig cfg) throws IOException {
		Files.createDirectories(file.getParent());
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(tmp, GSON.toJson(cfg), StandardCharsets.UTF_8);
		restrictPermissions(tmp);
		try {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static void restrictPermissions(Path p) {
		try {
			Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
		} catch (UnsupportedOperationException | IOException ignored) {
			// Windows: no POSIX permissions; the file lives in the user's profile directory.
		}
	}
}
