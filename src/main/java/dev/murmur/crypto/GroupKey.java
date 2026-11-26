package dev.murmur.crypto;

import dev.murmur.codec.Base64Url;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A shared 256-bit group key and the purpose-separated sub-keys derived from it with HKDF-SHA256.
 * The master key itself is never used directly for encryption or tagging.
 *
 * <p>Export format: {@code murmur-key-v1:<base64url(key || check)>} where {@code check} is a 4-byte
 * checksum that catches copy/paste mistakes. It is not a security feature.
 */
public final class GroupKey implements AutoCloseable {
	public static final int KEY_BYTES = 32;
	public static final String EXPORT_PREFIX = "murmur-key-v1:";

	private static final byte[] SALT = bytes("murmur/v1/hkdf-salt");
	private static final byte[] INFO_ENC = bytes("murmur/v1/enc");
	private static final byte[] INFO_TAG = bytes("murmur/v1/tag");
	private static final byte[] INFO_FINGERPRINT = bytes("murmur/v1/fingerprint");
	private static final byte[] CHECK_LABEL = bytes("murmur/v1/check");
	private static final int CHECK_BYTES = 4;

	private final byte[] master;
	private final byte[] encKey;
	private final byte[] tagKey;
	private final String fingerprint;
	private volatile boolean destroyed;

	private GroupKey(byte[] masterKey) {
		if (masterKey.length != KEY_BYTES) {
			throw new IllegalArgumentException("group key must be 32 bytes");
		}
		this.master = masterKey.clone();
		this.encKey = Hkdf.derive(SALT, master, INFO_ENC, 32);
		this.tagKey = Hkdf.derive(SALT, master, INFO_TAG, 32);
		byte[] fp = Hkdf.derive(SALT, master, INFO_FINGERPRINT, 10);
		this.fingerprint = formatFingerprint(fp);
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
		String body = compact.substring(EXPORT_PREFIX.length());
		Optional<byte[]> decoded = Base64Url.decode(body);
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
				byte[] expected = check(raw);
				byte[] actual = Arrays.copyOfRange(all, KEY_BYTES, all.length);
				if (!MessageDigest.isEqual(expected, actual)) {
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
			return EXPORT_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(all);
		} finally {
			Arrays.fill(all, (byte) 0);
		}
	}

	/** Short public hash of the key, for comparing out-of-band (e.g. by voice). Safe to show. */
	public String fingerprint() {
		return fingerprint;
	}

	/** Computes the 4-byte disguise tag HMAC-SHA256(tagKey, nonce)[0..4]. */
	byte[] tag(byte[] nonce, int length) {
		ensureAlive();
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(tagKey, "HmacSHA256"));
			byte[] full = mac.doFinal(nonce);
			byte[] out = Arrays.copyOf(full, length);
			Arrays.fill(full, (byte) 0);
			return out;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 unavailable", e);
		}
	}

	SecretKeySpec encryptionKey() {
		ensureAlive();
		return new SecretKeySpec(encKey, "AES");
	}

	public boolean sameKeyAs(GroupKey other) {
		return other != null && MessageDigest.isEqual(master, other.master);
	}

	/** Best-effort wipe of key material in memory (the JVM may still hold transient copies). */
	@Override
	public void close() {
		destroyed = true;
		Arrays.fill(master, (byte) 0);
		Arrays.fill(encKey, (byte) 0);
		Arrays.fill(tagKey, (byte) 0);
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
			byte[] digest = sha.digest(raw);
			return Arrays.copyOf(digest, CHECK_BYTES);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}

	private static String formatFingerprint(byte[] fp) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < fp.length; i += 2) {
			if (i > 0) {
				sb.append('-');
			}
			sb.append(String.format(Locale.ROOT, "%02X%02X", fp[i], fp[i + 1]));
		}
		return sb.toString();
	}

	private static byte[] bytes(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	@Override
	public String toString() {
		return "GroupKey[fingerprint=" + fingerprint + "]";
	}
}
