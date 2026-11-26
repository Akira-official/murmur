package dev.murmur.codec;

import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.MessageCrypto;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Top level of the pipeline, pure Java.
 * Send: text -> UTF-8 -> deflate (if smaller) -> pad to bucket -> seal -> split into frames -> lines.
 * Receive: line -> frame (tag check per channel) -> reassemble -> open -> inflate -> strict UTF-8.
 */
public final class MessageCodec {
	/** Decompressed text is capped well above anything a 256-char chat input can produce. */
	public static final int MAX_TEXT_BYTES = 4096;

	public sealed interface EncodeResult {
		record Ok(List<String> lines) implements EncodeResult {
		}

		record TooLong(int framesNeeded, int maxFrames) implements EncodeResult {
		}

		record Empty() implements EncodeResult {
		}
	}

	public record FrameHit(ChannelKeys channel, FrameCodec.Frame frame) {
	}

	public record Message(MessageCrypto.Opened opened, String text) {
		@Override
		public String toString() {
			return "Message[" + opened + "]";
		}
	}

	/** Blob size and frame count chosen for a message. */
	public record Plan(int blobSize, int frames) {
	}

	private MessageCodec() {
	}

	public static Optional<Plan> plan(LineFormat format, int minBlob, int maxFrames) {
		int cap = format.frameCapacity();
		if (minBlob <= cap) {
			for (int bucket : format.singleFrameBlobBuckets()) {
				if (bucket >= minBlob) {
					return Optional.of(new Plan(bucket, 1));
				}
			}
		}
		int frames = (minBlob + cap - 1) / cap;
		if (frames > Math.min(maxFrames, FrameCodec.MAX_FRAMES)) {
			return Optional.empty();
		}
		return Optional.of(new Plan(frames * cap, frames));
	}

	public static EncodeResult encode(ChannelKeys channel, UUID sender, long timestampMs, String text,
			MessageCrypto.Signer signer, LineFormat format, int maxFrames, SecureRandom random) {
		if (text == null || text.isBlank()) {
			return new EncodeResult.Empty();
		}
		byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
		byte[] deflated = Compressor.deflate(utf8);
		boolean compressed = deflated.length < utf8.length;
		byte[] body = compressed ? deflated : utf8;
		int minBlob = MessageCrypto.minBlobSize(body.length, signer != null);
		Optional<Plan> plan = plan(format, minBlob, maxFrames);
		if (plan.isEmpty() || utf8.length > MAX_TEXT_BYTES) {
			int cap = format.frameCapacity();
			return new EncodeResult.TooLong((minBlob + cap - 1) / cap, maxFrames);
		}
		byte[] blob = MessageCrypto.seal(channel, sender, timestampMs, body, compressed, signer, plan.get().blobSize(),
				random);
		Arrays.fill(utf8, (byte) 0);
		int msgId = random.nextInt(1 << 24);
		int frames = plan.get().frames();
		int cap = frames == 1 ? blob.length : format.frameCapacity();
		List<String> lines = new ArrayList<>(frames);
		for (int i = 0; i < frames; i++) {
			byte[] slice = Arrays.copyOfRange(blob, i * cap, (i + 1) * cap);
			String line = format.encode(FrameCodec.build(channel, msgId, i, frames, slice));
			if (line.length() > ChatText.MAX_CHAT_LENGTH) {
				throw new IllegalStateException("line exceeds chat limit");
			}
			lines.add(line);
		}
		return new EncodeResult.Ok(List.copyOf(lines));
	}

	/** Finds the first frame in the line that belongs to one of the channels. Never throws. */
	public static Optional<FrameHit> findFrame(Collection<ChannelKeys> channels, String line) {
		try {
			for (LineFormat format : LineFormat.values()) {
				for (byte[] candidate : format.candidates(line)) {
					for (ChannelKeys channel : channels) {
						Optional<FrameCodec.Frame> frame = FrameCodec.parse(channel, candidate);
						if (frame.isPresent()) {
							return Optional.of(new FrameHit(channel, frame.get()));
						}
					}
				}
			}
		} catch (RuntimeException e) {
			// Malformed input must never propagate.
		}
		return Optional.empty();
	}

	/** Opens a reassembled blob and decodes its text. Never throws. */
	public static Optional<Message> open(ChannelKeys channel, byte[] blob, Collection<UUID> candidateSenders) {
		try {
			Optional<MessageCrypto.Opened> opened = MessageCrypto.open(channel, blob, candidateSenders);
			if (opened.isEmpty()) {
				return Optional.empty();
			}
			byte[] body = opened.get().body();
			Optional<byte[]> utf8 = opened.get().compressed() ? Compressor.inflate(body, MAX_TEXT_BYTES)
					: (body.length <= MAX_TEXT_BYTES ? Optional.of(body) : Optional.empty());
			if (utf8.isEmpty()) {
				return Optional.empty();
			}
			CharBuffer chars = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(java.nio.ByteBuffer.wrap(utf8.get()));
			return Optional.of(new Message(opened.get(), chars.toString()));
		} catch (CharacterCodingException | RuntimeException e) {
			return Optional.empty();
		}
	}
}
