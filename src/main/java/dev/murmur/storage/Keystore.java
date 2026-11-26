package dev.murmur.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.murmur.crypto.Kdf;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Keystore file format v1, encrypted at rest with a master password.
 *
 * <pre>
 * magic "MURMURKS"(8) | format(1)=1 | kdf(1)=1 (Argon2id) | memoryKiB(4) | iterations(4) | parallelism(1)
 *   | salt(16) | nonce(12) | AES-256-GCM(fileKey, nonce, json, AAD = all preceding header bytes)
 * fileKey = Argon2id(password, salt, params) -> 32 bytes
 * </pre>
 *
 * Tampering with any byte (header included) makes decryption fail. KDF parameters read from a file are
 * bounds-checked before use. While unlocked, the derived file key stays in memory so later saves don't
 * repeat the slow KDF; every save uses a fresh nonce.
 */
public final class Keystore {
	private static final byte[] MAGIC = "MURMURKS".getBytes(StandardCharsets.US_ASCII);
	private static final int FORMAT = 1;
	private static final int KDF_ARGON2ID = 1;
	private static final int SALT_BYTES = 16;
	private static final int NONCE_BYTES = 12;
	static final int HEADER_BYTES = MAGIC.length + 1 + 1 + 4 + 4 + 1 + SALT_BYTES;
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	public enum Failure { WRONG_PASSWORD_OR_TAMPERED, UNSUPPORTED_FORMAT, MALFORMED }

	public static final class KeystoreException extends Exception {
		private static final long serialVersionUID = 1L;
		private final Failure failure;

		public KeystoreException(Failure failure) {
			super(failure.name());
			this.failure = failure;
		}

		public Failure failure() {
			return failure;
		}
	}

	/** The KDF output plus the header it belongs to. SECRET; wipe with {@link #close()}. */
	public static final class FileKey implements AutoCloseable {
		private final byte[] key;
		private final byte[] header;

		private FileKey(byte[] key, byte[] header) {
			this.key = key;
			this.header = header;
		}

		@Override
		public void close() {
			Arrays.fill(key, (byte) 0);
		}
	}

	public record Unlocked(KeystoreData data, FileKey fileKey) {
	}

	private Keystore() {
	}

	/** Creates a new file key from a password (slow). */
	public static FileKey deriveNew(char[] password, Kdf.Params params, SecureRandom random) {
		byte[] salt = new byte[SALT_BYTES];
		random.nextBytes(salt);
		ByteBuffer h = ByteBuffer.allocate(HEADER_BYTES);
		h.put(MAGIC).put((byte) FORMAT).put((byte) KDF_ARGON2ID);
		h.putInt(params.memoryKiB()).putInt(params.iterations()).put((byte) params.parallelism()).put(salt);
		return new FileKey(Kdf.argon2id(password, salt, params, 32), h.array());
	}

	/** Encrypts the data with an existing file key and a fresh nonce. */
	public static byte[] seal(KeystoreData data, FileKey fileKey, SecureRandom random) {
		byte[] json = GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
		byte[] nonce = new byte[NONCE_BYTES];
		random.nextBytes(nonce);
		try {
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(fileKey.key, "AES"), new GCMParameterSpec(128, nonce));
			c.updateAAD(fileKey.header);
			c.updateAAD(nonce);
			byte[] ct = c.doFinal(json);
			ByteBuffer out = ByteBuffer.allocate(fileKey.header.length + NONCE_BYTES + ct.length);
			out.put(fileKey.header).put(nonce).put(ct);
			return out.array();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("keystore encryption failed", e);
		} finally {
			Arrays.fill(json, (byte) 0);
		}
	}

	/** Decrypts a keystore file (slow: runs the KDF). */
	public static Unlocked open(byte[] file, char[] password) throws KeystoreException {
		if (file == null || file.length < HEADER_BYTES + NONCE_BYTES + 16) {
			throw new KeystoreException(Failure.MALFORMED);
		}
		ByteBuffer b = ByteBuffer.wrap(file);
		byte[] magic = new byte[MAGIC.length];
		b.get(magic);
		if (!Arrays.equals(magic, MAGIC)) {
			throw new KeystoreException(Failure.MALFORMED);
		}
		int format = b.get() & 0xFF;
		int kdf = b.get() & 0xFF;
		if (format != FORMAT || kdf != KDF_ARGON2ID) {
			throw new KeystoreException(Failure.UNSUPPORTED_FORMAT);
		}
		Kdf.Params params = new Kdf.Params(b.getInt(), b.getInt(), b.get() & 0xFF);
		if (!params.isSane()) {
			throw new KeystoreException(Failure.MALFORMED);
		}
		byte[] salt = new byte[SALT_BYTES];
		b.get(salt);
		byte[] header = Arrays.copyOf(file, HEADER_BYTES);
		byte[] nonce = new byte[NONCE_BYTES];
		b.get(nonce);
		FileKey fileKey = new FileKey(Kdf.argon2id(password, salt, params, 32), header);
		byte[] json = null;
		try {
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(fileKey.key, "AES"), new GCMParameterSpec(128, nonce));
			c.updateAAD(header);
			c.updateAAD(nonce);
			json = c.doFinal(file, HEADER_BYTES + NONCE_BYTES, file.length - HEADER_BYTES - NONCE_BYTES);
			KeystoreData data = GSON.fromJson(new String(json, StandardCharsets.UTF_8), KeystoreData.class);
			if (data == null || data.version != KeystoreData.CURRENT_VERSION) {
				fileKey.close();
				throw new KeystoreException(data == null ? Failure.MALFORMED : Failure.UNSUPPORTED_FORMAT);
			}
			return new Unlocked(data, fileKey);
		} catch (AEADBadTagException e) {
			fileKey.close();
			throw new KeystoreException(Failure.WRONG_PASSWORD_OR_TAMPERED);
		} catch (GeneralSecurityException | JsonParseException | IllegalStateException e) {
			fileKey.close();
			throw new KeystoreException(Failure.MALFORMED);
		} finally {
			if (json != null) {
				Arrays.fill(json, (byte) 0);
			}
		}
	}
}
