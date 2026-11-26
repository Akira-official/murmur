package dev.murmur.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The purpose-separated keys of one conversation channel: either a shared group key or a pairwise
 * contact key (X25519). Every key is derived with HKDF-SHA256 from the channel secret under its own label,
 * so no key is ever used for two purposes.
 *
 * <ul>
 *   <li>{@code enc}  AES-256-GCM message encryption</li>
 *   <li>{@code tag}  HMAC key for the 4-byte frame recognition tag</li>
 *   <li>{@code mask} HMAC key that hides frame headers (message id, index, count)</li>
 *   <li>{@code id}   16-byte public channel identifier, bound into signatures</li>
 * </ul>
 */
public final class ChannelKeys implements AutoCloseable {
	public enum Kind { GROUP, PAIR }

	private static final byte[] SALT = ascii("murmur/v2/hkdf-salt");

	private final Kind kind;
	private final String label;
	private final byte[] id;
	private final byte[] enc;
	private final byte[] tag;
	private final byte[] mask;
	private volatile boolean destroyed;

	private ChannelKeys(Kind kind, String label, byte[] secret, byte[] context) {
		this.kind = kind;
		this.label = label;
		String prefix = "murmur/v2/" + kind.name().toLowerCase(java.util.Locale.ROOT) + "/";
		this.enc = Hkdf.derive(SALT, secret, info(prefix + "enc", context), 32);
		this.tag = Hkdf.derive(SALT, secret, info(prefix + "tag", context), 32);
		this.mask = Hkdf.derive(SALT, secret, info(prefix + "mask", context), 32);
		this.id = Hkdf.derive(SALT, secret, info(prefix + "id", context), 16);
	}

	/** Channel for a shared 256-bit group key. */
	public static ChannelKeys group(byte[] groupSecret, String label) {
		return new ChannelKeys(Kind.GROUP, label, groupSecret, new byte[0]);
	}

	/**
	 * Channel for a pairwise X25519 shared secret. {@code context} must be identical on both sides
	 * (both public keys in a canonical order), which binds the keys to exactly this pair of identities.
	 */
	public static ChannelKeys pair(byte[] sharedSecret, byte[] context, String label) {
		return new ChannelKeys(Kind.PAIR, label, sharedSecret, context);
	}

	public Kind kind() {
		return kind;
	}

	/** Display label (group name or contact name). Not secret. */
	public String label() {
		return label;
	}

	public byte[] id() {
		return id.clone();
	}

	public String idHex() {
		return HexFormat.of().formatHex(id);
	}

	/** HMAC-SHA256(tag key, data) truncated. */
	public byte[] tag(byte[] data, int off, int len, int outLen) {
		return hmac(tag, data, off, len, outLen);
	}

	/** HMAC-SHA256(mask key, data) truncated, used as a one-time XOR mask for frame headers. */
	public byte[] mask(byte[] data, int off, int len, int outLen) {
		return hmac(mask, data, off, len, outLen);
	}

	SecretKeySpec encryptionKey() {
		ensureAlive();
		return new SecretKeySpec(enc, "AES");
	}

	public boolean isDestroyed() {
		return destroyed;
	}

	@Override
	public void close() {
		destroyed = true;
		Arrays.fill(enc, (byte) 0);
		Arrays.fill(tag, (byte) 0);
		Arrays.fill(mask, (byte) 0);
	}

	private byte[] hmac(byte[] key, byte[] data, int off, int len, int outLen) {
		ensureAlive();
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			mac.update(data, off, len);
			byte[] full = mac.doFinal();
			byte[] out = Arrays.copyOf(full, outLen);
			Arrays.fill(full, (byte) 0);
			return out;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA256 unavailable", e);
		}
	}

	private void ensureAlive() {
		if (destroyed) {
			throw new IllegalStateException("channel keys destroyed");
		}
	}

	private static byte[] info(String label, byte[] context) {
		byte[] l = ascii(label);
		byte[] out = Arrays.copyOf(l, l.length + context.length);
		System.arraycopy(context, 0, out, l.length, context.length);
		return out;
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	@Override
	public String toString() {
		return "ChannelKeys[" + kind + ", " + label + "]";
	}
}
