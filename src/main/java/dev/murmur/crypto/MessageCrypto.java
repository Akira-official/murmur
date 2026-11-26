package dev.murmur.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Message layer v2: seals one chat message into a "blob" that the transport layer later splits into frames.
 *
 * <pre>
 * blob      = nonce(12, random) | AES-256-GCM(K_enc, nonce, plaintext, AAD) incl. 16-byte tag
 * AAD       = "murmur/v2/msg" | channel kind(1) | channel id(16) | sender UUID(16)
 * plaintext = flags(1) | timestamp ms(8) | body length L(2) | body(L) | [signature(64)] | zero padding
 *   flags: bit0 = body is raw-deflate compressed, bit1 = Ed25519 signature present, other bits must be 0
 * signed data (Ed25519) = "murmur/v2/sig" | channel id(16) | sender UUID(16) | flags(1) | timestamp(8) | L(2) | body
 * </pre>
 *
 * The sender UUID is not transmitted: it is authenticated as AAD, and the receiver supplies the UUID the
 * server reported (or tries online players when the server didn't say). Padding must be all zero.
 * Parsing never throws; any problem gives {@link Optional#empty()}.
 */
public final class MessageCrypto {
	public static final int NONCE_BYTES = 12;
	public static final int GCM_TAG_BYTES = 16;
	public static final int SIGNATURE_BYTES = 64;
	public static final int PLAIN_HEADER_BYTES = 1 + 8 + 2;
	/** Blob bytes needed beyond the body (no signature). */
	public static final int BASE_OVERHEAD = NONCE_BYTES + GCM_TAG_BYTES + PLAIN_HEADER_BYTES;
	public static final int MAX_BODY_BYTES = 0xFFFF;

	public static final int FLAG_COMPRESSED = 1;
	public static final int FLAG_SIGNED = 2;

	private static final byte[] AAD_LABEL = ascii("murmur/v2/msg");
	private static final byte[] SIG_LABEL = ascii("murmur/v2/sig");

	/** Produces an Ed25519 signature; implemented by {@link Identity}. */
	@FunctionalInterface
	public interface Signer {
		byte[] sign(byte[] data);
	}

	/** Result of opening a blob. {@code signature} is null when unsigned. */
	public record Opened(UUID sender, long timestampMs, int flags, byte[] body, byte[] signature, byte[] signedData,
			byte[] nonce) {
		public boolean compressed() {
			return (flags & FLAG_COMPRESSED) != 0;
		}

		public boolean signed() {
			return signature != null;
		}

		@Override
		public String toString() {
			return "Opened[sender=" + sender + ", signed=" + signed() + ", body=<redacted>]";
		}
	}

	private MessageCrypto() {
	}

	public static int minBlobSize(int bodyLength, boolean signed) {
		return BASE_OVERHEAD + bodyLength + (signed ? SIGNATURE_BYTES : 0);
	}

	/**
	 * Seals a message into exactly {@code blobSize} bytes (the rest is zero padding inside the ciphertext).
	 * Throws IllegalArgumentException if it doesn't fit; callers must then send nothing.
	 */
	public static byte[] seal(ChannelKeys channel, UUID sender, long timestampMs, byte[] body, boolean compressed,
			Signer signer, int blobSize, SecureRandom random) {
		if (body.length > MAX_BODY_BYTES) {
			throw new IllegalArgumentException("body too large");
		}
		boolean signed = signer != null;
		if (blobSize < minBlobSize(body.length, signed)) {
			throw new IllegalArgumentException("blob size too small");
		}
		int flags = (compressed ? FLAG_COMPRESSED : 0) | (signed ? FLAG_SIGNED : 0);
		byte[] plain = new byte[blobSize - NONCE_BYTES - GCM_TAG_BYTES];
		ByteBuffer pb = ByteBuffer.wrap(plain);
		pb.put((byte) flags);
		pb.putLong(timestampMs);
		pb.putShort((short) body.length);
		pb.put(body);
		if (signed) {
			byte[] sig = signer.sign(signedData(channel.id(), sender, flags, timestampMs, body));
			if (sig.length != SIGNATURE_BYTES) {
				throw new IllegalStateException("unexpected signature length");
			}
			pb.put(sig);
		}
		// Remaining bytes are already zero (padding).
		byte[] nonce = new byte[NONCE_BYTES];
		random.nextBytes(nonce);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, channel.encryptionKey(), new GCMParameterSpec(GCM_TAG_BYTES * 8, nonce));
			cipher.updateAAD(aad(channel, sender));
			byte[] ct = cipher.doFinal(plain);
			byte[] blob = new byte[NONCE_BYTES + ct.length];
			System.arraycopy(nonce, 0, blob, 0, NONCE_BYTES);
			System.arraycopy(ct, 0, blob, NONCE_BYTES, ct.length);
			return blob;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("AES-GCM encryption failed", e);
		} finally {
			Arrays.fill(plain, (byte) 0);
		}
	}

	/** Tries each candidate sender as AAD. Never throws. */
	public static Optional<Opened> open(ChannelKeys channel, byte[] blob, Collection<UUID> candidateSenders) {
		if (blob == null || blob.length < BASE_OVERHEAD || channel.isDestroyed()) {
			return Optional.empty();
		}
		for (UUID sender : candidateSenders) {
			Optional<Opened> opened = openAs(channel, blob, sender);
			if (opened.isPresent()) {
				return opened;
			}
		}
		return Optional.empty();
	}

	private static Optional<Opened> openAs(ChannelKeys channel, byte[] blob, UUID sender) {
		byte[] plain = null;
		try {
			byte[] nonce = Arrays.copyOf(blob, NONCE_BYTES);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, channel.encryptionKey(), new GCMParameterSpec(GCM_TAG_BYTES * 8, nonce));
			cipher.updateAAD(aad(channel, sender));
			plain = cipher.doFinal(blob, NONCE_BYTES, blob.length - NONCE_BYTES);
			return parse(channel, sender, plain, nonce);
		} catch (GeneralSecurityException | RuntimeException e) {
			return Optional.empty();
		} finally {
			if (plain != null) {
				Arrays.fill(plain, (byte) 0);
			}
		}
	}

	private static Optional<Opened> parse(ChannelKeys channel, UUID sender, byte[] plain, byte[] nonce) {
		if (plain.length < PLAIN_HEADER_BYTES) {
			return Optional.empty();
		}
		ByteBuffer pb = ByteBuffer.wrap(plain);
		int flags = pb.get() & 0xFF;
		if ((flags & ~(FLAG_COMPRESSED | FLAG_SIGNED)) != 0) {
			return Optional.empty();
		}
		long ts = pb.getLong();
		int len = pb.getShort() & 0xFFFF;
		boolean signed = (flags & FLAG_SIGNED) != 0;
		int needed = len + (signed ? SIGNATURE_BYTES : 0);
		if (pb.remaining() < needed) {
			return Optional.empty();
		}
		byte[] body = new byte[len];
		pb.get(body);
		byte[] sig = null;
		if (signed) {
			sig = new byte[SIGNATURE_BYTES];
			pb.get(sig);
		}
		while (pb.hasRemaining()) {
			if (pb.get() != 0) {
				return Optional.empty();
			}
		}
		byte[] signedData = signed ? signedData(channel.id(), sender, flags, ts, body) : null;
		return Optional.of(new Opened(sender, ts, flags, body, sig, signedData, nonce));
	}

	public static byte[] signedData(byte[] channelId, UUID sender, int flags, long ts, byte[] body) {
		ByteBuffer b = ByteBuffer.allocate(SIG_LABEL.length + 16 + 16 + 1 + 8 + 2 + body.length);
		b.put(SIG_LABEL).put(channelId);
		b.putLong(sender.getMostSignificantBits()).putLong(sender.getLeastSignificantBits());
		b.put((byte) flags).putLong(ts).putShort((short) body.length).put(body);
		return b.array();
	}

	private static byte[] aad(ChannelKeys channel, UUID sender) {
		ByteBuffer b = ByteBuffer.allocate(AAD_LABEL.length + 1 + 16 + 16);
		b.put(AAD_LABEL).put((byte) channel.kind().ordinal()).put(channel.id());
		b.putLong(sender.getMostSignificantBits()).putLong(sender.getLeastSignificantBits());
		return b.array();
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}
}
