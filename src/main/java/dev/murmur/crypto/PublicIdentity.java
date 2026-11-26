package dev.murmur.crypto;

import dev.murmur.codec.Base64Url;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A player's public identity: Minecraft name + UUID, an X25519 key (key agreement) and an Ed25519 key
 * (signatures). Shared out-of-band and confirmed by comparing {@link #fingerprint()}.
 *
 * <p>Export: {@code murmur-id-v1:<base64url(uuid(16) | nameLen(1) | name | x25519(32) | ed25519(32) | check(4))>}
 */
public record PublicIdentity(String name, UUID uuid, byte[] x25519, byte[] ed25519) {
	public static final String EXPORT_PREFIX = "murmur-id-v1:";
	public static final int KEY_BYTES = 32;
	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
	private static final byte[] FP_LABEL = "murmur/v1/identity-fingerprint".getBytes(StandardCharsets.US_ASCII);
	private static final byte[] CHECK_LABEL = "murmur/v1/identity-check".getBytes(StandardCharsets.US_ASCII);
	static final byte[] X25519_X509_PREFIX = hex("302a300506032b656e032100");
	static final byte[] ED25519_X509_PREFIX = hex("302a300506032b6570032100");

	public PublicIdentity {
		if (!isValidName(name) || uuid == null || x25519 == null || ed25519 == null || x25519.length != KEY_BYTES
				|| ed25519.length != KEY_BYTES) {
			throw new IllegalArgumentException("invalid identity");
		}
		x25519 = x25519.clone();
		ed25519 = ed25519.clone();
	}

	public static boolean isValidName(String name) {
		return name != null && NAME.matcher(name).matches();
	}

	@Override
	public byte[] x25519() {
		return x25519.clone();
	}

	@Override
	public byte[] ed25519() {
		return ed25519.clone();
	}

	/** UUID an offline-mode server assigns to this name. Both it and {@link #uuid()} identify the player. */
	public UUID offlineUuid() {
		return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
	}

	public boolean matchesUuid(UUID other) {
		return uuid.equals(other) || offlineUuid().equals(other);
	}

	/** Hash of both public keys. Two players compare this by voice to rule out a swapped identity. */
	public String fingerprint() {
		try {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			sha.update(FP_LABEL);
			sha.update(x25519);
			sha.update(ed25519);
			return Fingerprints.format(Arrays.copyOf(sha.digest(), 10));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	public boolean sameKeysAs(PublicIdentity other) {
		return other != null && MessageDigest.isEqual(x25519, other.x25519) && MessageDigest.isEqual(ed25519, other.ed25519);
	}

	/** Verifies an Ed25519 signature made by this identity. Never throws. */
	public boolean verify(byte[] data, byte[] signature) {
		if (data == null || signature == null || signature.length != MessageCrypto.SIGNATURE_BYTES) {
			return false;
		}
		try {
			Signature sig = Signature.getInstance("Ed25519");
			sig.initVerify(edPublicKey());
			sig.update(data);
			return sig.verify(signature);
		} catch (GeneralSecurityException | RuntimeException e) {
			return false;
		}
	}

	PublicKey edPublicKey() throws GeneralSecurityException {
		return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(concat(ED25519_X509_PREFIX, ed25519)));
	}

	PublicKey xPublicKey() throws GeneralSecurityException {
		return KeyFactory.getInstance("XDH").generatePublic(new X509EncodedKeySpec(concat(X25519_X509_PREFIX, x25519)));
	}

	public String export() {
		byte[] nameBytes = name.getBytes(StandardCharsets.US_ASCII);
		ByteBuffer b = ByteBuffer.allocate(16 + 1 + nameBytes.length + 64 + 4);
		b.putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits());
		b.put((byte) nameBytes.length).put(nameBytes).put(x25519).put(ed25519);
		b.put(check(b.array(), b.position()));
		return EXPORT_PREFIX + Base64Url.encode(b.array());
	}

	/** Parses an export string; whitespace ignored; returns empty on any error (incl. checksum). */
	public static Optional<PublicIdentity> parse(String text) {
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
			if (all.length < 16 + 1 + 1 + 64 + 4) {
				return Optional.empty();
			}
			int nameLen = all[16] & 0xFF;
			if (all.length != 16 + 1 + nameLen + 64 + 4) {
				return Optional.empty();
			}
			int body = all.length - 4;
			if (!MessageDigest.isEqual(check(all, body), Arrays.copyOfRange(all, body, all.length))) {
				return Optional.empty();
			}
			ByteBuffer b = ByteBuffer.wrap(all);
			UUID uuid = new UUID(b.getLong(), b.getLong());
			b.get();
			byte[] nameBytes = new byte[nameLen];
			b.get(nameBytes);
			byte[] x = new byte[32];
			byte[] ed = new byte[32];
			b.get(x).get(ed);
			PublicIdentity id = new PublicIdentity(new String(nameBytes, StandardCharsets.US_ASCII), uuid, x, ed);
			// Reject keys the JDK can't load (e.g. invalid curve encodings).
			id.edPublicKey();
			id.xPublicKey();
			return Optional.of(id);
		} catch (GeneralSecurityException | RuntimeException e) {
			return Optional.empty();
		}
	}

	private static byte[] check(byte[] data, int len) {
		try {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			sha.update(CHECK_LABEL);
			sha.update(data, 0, len);
			return Arrays.copyOf(sha.digest(), 4);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	static byte[] concat(byte[] a, byte[] b) {
		byte[] out = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, out, a.length, b.length);
		return out;
	}

	private static byte[] hex(String s) {
		return java.util.HexFormat.of().parseHex(s);
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof PublicIdentity p && p.name.equals(name) && p.uuid.equals(uuid) && sameKeysAs(p);
	}

	@Override
	public int hashCode() {
		return uuid.hashCode() * 31 + Arrays.hashCode(ed25519);
	}

	@Override
	public String toString() {
		return "PublicIdentity[" + name + ", " + fingerprint() + "]";
	}
}
