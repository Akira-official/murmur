package dev.murmur.codec;

import dev.murmur.crypto.ChannelKeys;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;

/**
 * One chat line's worth of a message.
 *
 * <pre>
 * frame = T(4) | H'(4) | D
 *   D  = a slice of the sealed message blob
 *   H  = msgId(3) | (index &lt;&lt; 4 | (total - 1))         index, total in 1..16
 *   H' = H XOR HMAC(K_mask, D)[0..4]                   hides message id and position
 *   T  = HMAC(K_tag, H' | D)[0..4]                     key holders recognise frames; others see noise
 * </pre>
 *
 * There is no fixed marker: every byte depends on random nonces or keyed HMACs. A wrong tag (4 bytes, so
 * a false match on 1 in 4 billion lines) costs one HMAC and nothing else.
 */
public final class FrameCodec {
	public static final int TAG_BYTES = 4;
	public static final int HEADER_BYTES = 8;
	public static final int MAX_FRAMES = 16;

	public record Frame(int msgId, int index, int total, byte[] data) {
	}

	private FrameCodec() {
	}

	public static byte[] build(ChannelKeys channel, int msgId, int index, int total, byte[] data) {
		if (total < 1 || total > MAX_FRAMES || index < 0 || index >= total || data.length == 0) {
			throw new IllegalArgumentException("bad frame parameters");
		}
		byte[] frame = new byte[HEADER_BYTES + data.length];
		frame[4] = (byte) (msgId >>> 16);
		frame[5] = (byte) (msgId >>> 8);
		frame[6] = (byte) msgId;
		frame[7] = (byte) ((index << 4) | (total - 1));
		System.arraycopy(data, 0, frame, HEADER_BYTES, data.length);
		byte[] mask = channel.mask(frame, HEADER_BYTES, data.length, 4);
		for (int i = 0; i < 4; i++) {
			frame[4 + i] ^= mask[i];
		}
		byte[] tag = channel.tag(frame, TAG_BYTES, frame.length - TAG_BYTES, TAG_BYTES);
		System.arraycopy(tag, 0, frame, 0, TAG_BYTES);
		return frame;
	}

	/** Cheap recognition check (one HMAC, constant-time compare). */
	public static boolean matches(ChannelKeys channel, byte[] frame) {
		if (frame == null || frame.length <= HEADER_BYTES || channel.isDestroyed()) {
			return false;
		}
		byte[] expected = channel.tag(frame, TAG_BYTES, frame.length - TAG_BYTES, TAG_BYTES);
		return MessageDigest.isEqual(expected, Arrays.copyOf(frame, TAG_BYTES));
	}

	/** Verifies the tag and unmasks the header. Never throws. */
	public static Optional<Frame> parse(ChannelKeys channel, byte[] frame) {
		try {
			if (!matches(channel, frame)) {
				return Optional.empty();
			}
			int dataLen = frame.length - HEADER_BYTES;
			byte[] mask = channel.mask(frame, HEADER_BYTES, dataLen, 4);
			int b4 = (frame[4] ^ mask[0]) & 0xFF;
			int b5 = (frame[5] ^ mask[1]) & 0xFF;
			int b6 = (frame[6] ^ mask[2]) & 0xFF;
			int b7 = (frame[7] ^ mask[3]) & 0xFF;
			int index = b7 >>> 4;
			int total = (b7 & 0x0F) + 1;
			if (index >= total) {
				return Optional.empty();
			}
			int msgId = (b4 << 16) | (b5 << 8) | b6;
			return Optional.of(new Frame(msgId, index, total, Arrays.copyOfRange(frame, HEADER_BYTES, frame.length)));
		} catch (RuntimeException e) {
			return Optional.empty();
		}
	}
}
