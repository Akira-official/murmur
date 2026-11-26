package dev.murmur.crypto;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Envelope v1: the binary format of one encrypted chat message.
 *
 * <pre>
 * Wire layout (every byte looks uniformly random to anyone without the key; there is no fixed marker):
 *   offset  size  field
 *   0       12    nonce       fresh random bytes from SecureRandom, never reused or derived
 *   12      4     tag         HMAC-SHA256(K_tag, nonce)[0..4]  cheap "is this for me?" filter
 *   16      n+16  ciphertext  AES-256-GCM(K_enc, nonce, plaintext, AAD) incl. 16-byte GCM auth tag
 *
 * AAD = "murmur/v1/envelope" || nonce || tag   (binds the format version and the header)
 *
 * Plaintext layout (encrypted, therefore also authenticated):
 *   0       1     type        0x01 = chat text (anything else is rejected)
 *   1       16    sender      UUID, most significant 8 bytes first
 *   17      8     timestamp   sender wall clock, epoch millis, big-endian
 *   25      n     text        UTF-8 (strictly validated on decode)
 * </pre>
 *
 * The version is not written in the clear: future versions use different HKDF labels, so a v1 key
 * holder simply sees a non-matching tag. All methods that parse untrusted input return
 * {@link Optional#empty()} instead of throwing.
 */
public final class Envelope {
	public static final int NONCE_BYTES = 12;
	public static final int TAG_BYTES = 4;
	public static final int GCM_TAG_BYTES = 16;
	public static final int HEADER_BYTES = NONCE_BYTES + TAG_BYTES;
	public static final int INNER_HEADER_BYTES = 1 + 16 + 8;
	/** Total bytes added on top of the UTF-8 text. */
	public static final int OVERHEAD_BYTES = HEADER_BYTES + GCM_TAG_BYTES + INNER_HEADER_BYTES;
	public static final int MIN_WIRE_BYTES = OVERHEAD_BYTES;

	private static final byte TYPE_CHAT = 0x01;
	private static final byte[] AAD_LABEL = "murmur/v1/envelope".getBytes(StandardCharsets.US_ASCII);

	private Envelope() {
	}

	/** Maximum UTF-8 text bytes that fit in a wire envelope of at most {@code maxWireBytes}. */
	public static int maxTextBytes(int maxWireBytes) {
		return Math.max(0, maxWireBytes - OVERHEAD_BYTES);
	}

	/**
	 * Encrypts a payload. Throws only for programming errors (destroyed key, missing JDK algorithm);
	 * callers must treat any exception as "do not send anything".
	 */
	public static byte[] seal(GroupKey key, ChatPayload payload, SecureRandom random) {
		byte[] text = payload.text().getBytes(StandardCharsets.UTF_8);
		byte[] plain = new byte[INNER_HEADER_BYTES + text.length];
		ByteBuffer pb = ByteBuffer.wrap(plain);
		pb.put(TYPE_CHAT);
		pb.putLong(payload.sender().getMostSignificantBits());
		pb.putLong(payload.sender().getLeastSignificantBits());
		pb.putLong(payload.timestampMs());
		pb.put(text);
		Arrays.fill(text, (byte) 0);

		byte[] nonce = new byte[NONCE_BYTES];
		random.nextBytes(nonce);
		byte[] tag = key.tag(nonce, TAG_BYTES);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key.encryptionKey(), new GCMParameterSpec(GCM_TAG_BYTES * 8, nonce));
			cipher.updateAAD(aad(nonce, tag));
			byte[] ct = cipher.doFinal(plain);
			byte[] wire = new byte[HEADER_BYTES + ct.length];
			System.arraycopy(nonce, 0, wire, 0, NONCE_BYTES);
			System.arraycopy(tag, 0, wire, NONCE_BYTES, TAG_BYTES);
			System.arraycopy(ct, 0, wire, HEADER_BYTES, ct.length);
			return wire;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("AES-GCM encryption failed", e);
		} finally {
			Arrays.fill(plain, (byte) 0);
		}
	}

	/** Cheap pre-filter: does this blob carry a tag made with {@code key}? Constant-time compare. */
	public static boolean tagMatches(GroupKey key, byte[] wire) {
		if (wire == null || wire.length < MIN_WIRE_BYTES || key.isDestroyed()) {
			return false;
		}
		byte[] nonce = Arrays.copyOfRange(wire, 0, NONCE_BYTES);
		byte[] tag = Arrays.copyOfRange(wire, NONCE_BYTES, HEADER_BYTES);
		return MessageDigest.isEqual(key.tag(nonce, TAG_BYTES), tag);
	}

	/** Verifies and decrypts. Never throws; any problem yields empty. */
	public static Optional<ChatPayload> open(GroupKey key, byte[] wire) {
		try {
			if (!tagMatches(key, wire)) {
				return Optional.empty();
			}
			byte[] nonce = Arrays.copyOfRange(wire, 0, NONCE_BYTES);
			byte[] tag = Arrays.copyOfRange(wire, NONCE_BYTES, HEADER_BYTES);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key.encryptionKey(), new GCMParameterSpec(GCM_TAG_BYTES * 8, nonce));
			cipher.updateAAD(aad(nonce, tag));
			byte[] plain = cipher.doFinal(wire, HEADER_BYTES, wire.length - HEADER_BYTES);
			try {
				return parsePlain(plain);
			} finally {
				Arrays.fill(plain, (byte) 0);
			}
		} catch (GeneralSecurityException | RuntimeException e) {
			// Includes AEADBadTagException (tampered / wrong key). Deliberately silent.
			return Optional.empty();
		}
	}

	/** Extracts the nonce (used as the replay-protection identifier). */
	public static byte[] nonceOf(byte[] wire) {
		return Arrays.copyOfRange(wire, 0, NONCE_BYTES);
	}

	private static Optional<ChatPayload> parsePlain(byte[] plain) {
		if (plain.length < INNER_HEADER_BYTES || plain[0] != TYPE_CHAT) {
			return Optional.empty();
		}
		ByteBuffer pb = ByteBuffer.wrap(plain);
		pb.get();
		UUID sender = new UUID(pb.getLong(), pb.getLong());
		long timestamp = pb.getLong();
		CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		try {
			CharBuffer chars = decoder.decode(pb);
			return Optional.of(new ChatPayload(sender, timestamp, chars.toString()));
		} catch (CharacterCodingException e) {
			return Optional.empty();
		}
	}

	private static byte[] aad(byte[] nonce, byte[] tag) {
		byte[] aad = new byte[AAD_LABEL.length + nonce.length + tag.length];
		System.arraycopy(AAD_LABEL, 0, aad, 0, AAD_LABEL.length);
		System.arraycopy(nonce, 0, aad, AAD_LABEL.length, nonce.length);
		System.arraycopy(tag, 0, aad, AAD_LABEL.length + nonce.length, tag.length);
		return aad;
	}
}
