package dev.murmur.crypto;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HKDF with HMAC-SHA256, exactly as specified in RFC 5869. Verified against the RFC test vectors in tests.
 * Pure Java: no Minecraft imports allowed in this package.
 */
public final class Hkdf {
	private static final String HMAC = "HmacSHA256";
	private static final int HASH_LEN = 32;

	private Hkdf() {
	}

	/** HKDF-Extract(salt, IKM) -> PRK. An empty salt is replaced by HashLen zero bytes per the RFC. */
	public static byte[] extract(byte[] salt, byte[] ikm) {
		byte[] effectiveSalt = (salt == null || salt.length == 0) ? new byte[HASH_LEN] : salt;
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(new SecretKeySpec(effectiveSalt, HMAC));
			return mac.doFinal(ikm);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 unavailable", e);
		}
	}

	/** HKDF-Expand(PRK, info, L) -> OKM. */
	public static byte[] expand(byte[] prk, byte[] info, int length) {
		if (length <= 0 || length > 255 * HASH_LEN) {
			throw new IllegalArgumentException("invalid HKDF output length");
		}
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(new SecretKeySpec(prk, HMAC));
			byte[] out = new byte[length];
			byte[] t = new byte[0];
			int offset = 0;
			for (int counter = 1; offset < length; counter++) {
				mac.update(t);
				mac.update(info);
				mac.update((byte) counter);
				byte[] next = mac.doFinal();
				Arrays.fill(t, (byte) 0);
				t = next;
				int n = Math.min(t.length, length - offset);
				System.arraycopy(t, 0, out, offset, n);
				offset += n;
			}
			Arrays.fill(t, (byte) 0);
			return out;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 unavailable", e);
		}
	}

	public static byte[] derive(byte[] salt, byte[] ikm, byte[] info, int length) {
		byte[] prk = extract(salt, ikm);
		try {
			return expand(prk, info, length);
		} finally {
			Arrays.fill(prk, (byte) 0);
		}
	}
}
