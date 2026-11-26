package dev.murmur.crypto;

import dev.murmur.codec.Base64Url;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

/**
 * A shared 256-bit group key. The master key is never used directly: {@link #channel(String)} derives
 * purpose-separated sub-keys with HKDF.
 *
 * <p>Export format: {@code murmur-key-v1:<base64url(key || check)>} where {@code check} is a 4-byte
 * checksum that catches copy/paste mistakes. It is not a security feature.
 */
public final class GroupKey implements AutoCloseable {
	public static final int KEY_BYTES = 32;
	public static final String EXPORT_PREFIX = "murmur-key-v1:";

	private static final byte[] SALT = ascii("murmur/v1/hkdf-salt");
	private static final byte[] INFO_FINGERPRINT = ascii("murmur/v1/fingerprint");
	private static final byte[] CHECK_LABEL = ascii("murmur/v1/check");
	private static final int CHECK_BYTES = 4;

	private final byte[] master;
	private final String fingerprint;
	private volatile boolean destroyed;

	private GroupKey(byte[] masterKey) {
		if (masterKey.length != KEY_BYTES) {
			throw new IllegalArgumentException("group key must be 32 bytes");
		}
		this.master = masterKey.clone();
		byte[] fp = Hkdf.derive(SALT, master, INFO_FINGERPRINT, 10);
		this.fingerprint = Fingerprints.format(fp);
		Arrays.fill(fp, (byte) 0);
	}

	public static GroupKey generate(SecureRandom random) {
		byte[] raw = new byte[KEY_BYTES];
		random.nextBytes(raw);
		try {
			return new GroupKey(raw);
		} finally {
			Arrays.fill(raw, (byte) 0);
		}
	}

	/** Creates a key from raw bytes. The caller keeps ownership of (and should wipe) {@code raw}. */
	public static GroupKey fromRaw(byte[] raw) {
		return new GroupKey(raw);
	}

	/** Parses the export format. Whitespace anywhere is ignored. Returns empty on any error. */
	public static Optional<GroupKey> parse(String text) {
		if (text == null) {
			return Optional.empty();
		}
		String compact = text.replaceAll("\\s+", "");
		if (!compact.startsWith(EXPORT_PREFIX)) {
			return Optional.empty();
		}
		Optional<byte[]> decoded = Base64Url.decode(compact.substring(EXPORT_PREFIX.length()));
		if (decoded.isEmpty()) {
			return Optional.empty();
		}
		byte[] all = decoded.get();
		try {
			if (all.length != KEY_BYTES + CHECK_BYTES) {
				return Optional.empty();
			}
			byte[] raw = Arrays.copyOf(all, KEY_BYTES);
			try {
				byte[] actual = Arrays.copyOfRange(all, KEY_BYTES, all.length);
				if (!MessageDigest.isEqual(check(raw), actual)) {
					return Optional.empty();
				}
				return Optional.of(new GroupKey(raw));
			} finally {
				Arrays.fill(raw, (byte) 0);
			}
		} finally {
			Arrays.fill(all, (byte) 0);
		}
	}

	/** Returns the export string. Handle with care: this is the secret. */
	public String export() {
		ensureAlive();
		byte[] all = new byte[KEY_BYTES + CHECK_BYTES];
		System.arraycopy(master, 0, all, 0, KEY_BYTES);
		System.arraycopy(check(master), 0, all, KEY_BYTES, CHECK_BYTES);
		try {
			return EXPORT_PREFIX + Base64Url.encode(all);
		} finally {
			Arrays.fill(all, (byte) 0);
		}
	}

	/** Derives this key's channel sub-keys. The caller owns (and should close) the result. */
	public ChannelKeys channel(String label) {
		ensureAlive();
		return ChannelKeys.group(master, label);
	}

	/** Short public hash of the key, for comparing out-of-band (e.g. by voice). Safe to show. */
	public String fingerprint() {
		return fingerprint;
	}

	public boolean sameKeyAs(GroupKey other) {
		return other != null && !destroyed && !other.destroyed && MessageDigest.isEqual(master, other.master);
	}

	/** Best-effort wipe of key material in memory (the JVM may still hold transient copies). */
	@Override
	public void close() {
		destroyed = true;
		Arrays.fill(master, (byte) 0);
	}

	public boolean isDestroyed() {
		return destroyed;
	}

	private void ensureAlive() {
		if (destroyed) {
			throw new IllegalStateException("key has been destroyed");
		}
	}

	private static byte[] check(byte[] raw) {
		try {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			sha.update(CHECK_LABEL);
			return Arrays.copyOf(sha.digest(raw), CHECK_BYTES);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	@Override
	public String toString() {
		return "GroupKey[fingerprint=" + fingerprint + "]";
	}
}
