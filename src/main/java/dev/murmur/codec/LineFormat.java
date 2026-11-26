package dev.murmur.codec;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * How frame bytes look in chat. Both formats are always accepted on receive, so friends can use different
 * styles. Every line fits Minecraft's 256-character chat limit.
 */
public enum LineFormat {
	/** base64url: 6 bits/char, up to 192 bytes per line. Looks like random characters. */
	COMPACT(192, new int[] {64, 96, 128, 184}),
	/**
	 * Wordlist: 12 bits per 4-letter word + space, up to 76 bytes per line (51 words, 254 chars).
	 * Looks like random word spam. Frame sizes with n % 3 == 2 are not used (they don't round-trip).
	 */
	WORDS(76, new int[] {44, 56, 68});

	/** Smallest possible frame: header + smallest message blob. */
	public static final int MIN_FRAME_BYTES = FrameCodec.HEADER_BYTES + dev.murmur.crypto.MessageCrypto.BASE_OVERHEAD;

	private final int maxFrameBytes;
	private final int[] singleFrameBlobBuckets;

	LineFormat(int maxFrameBytes, int[] buckets) {
		this.maxFrameBytes = maxFrameBytes;
		this.singleFrameBlobBuckets = buckets;
	}

	public int maxFrameBytes() {
		return maxFrameBytes;
	}

	/** Blob bytes carried by one full frame. */
	public int frameCapacity() {
		return maxFrameBytes - FrameCodec.HEADER_BYTES;
	}

	/** Padding buckets for messages that fit in one frame (blob sizes, ascending; last = capacity). */
	public int[] singleFrameBlobBuckets() {
		return singleFrameBlobBuckets.clone();
	}

	public boolean isValidFrameSize(int n) {
		if (n < MIN_FRAME_BYTES || n > maxFrameBytes) {
			return false;
		}
		return this != WORDS || n % 3 != 2;
	}

	public String encode(byte[] frame) {
		if (!isValidFrameSize(frame.length)) {
			throw new IllegalArgumentException("invalid frame size for " + this);
		}
		return switch (this) {
			case COMPACT -> Base64Url.encode(frame);
			case WORDS -> encodeWords(frame);
		};
	}

	/** All plausible frames found in a chat line. Never throws; bounded work. */
	public List<byte[]> candidates(String line) {
		List<byte[]> out = new ArrayList<>(2);
		if (line == null || line.isEmpty()) {
			return out;
		}
		switch (this) {
			case COMPACT -> {
				int min = Base64Url.encodedLength(MIN_FRAME_BYTES);
				for (String token : ChatText.candidateTokens(line, min, Base64Url.encodedLength(maxFrameBytes))) {
					Base64Url.decode(token).filter(b -> isValidFrameSize(b.length)).ifPresent(out::add);
				}
			}
			case WORDS -> wordCandidates(line, out);
		}
		return out;
	}

	// ---- words ----

	static String encodeWords(byte[] data) {
		Wordlist wl = Wordlist.get();
		int words = (data.length * 8 + Wordlist.BITS - 1) / Wordlist.BITS;
		StringBuilder sb = new StringBuilder(words * 5);
		int acc = 0;
		int bits = 0;
		int pos = 0;
		for (int w = 0; w < words; w++) {
			while (bits < Wordlist.BITS) {
				acc = (acc << 8) | (pos < data.length ? data[pos] & 0xFF : 0);
				pos++;
				bits += 8;
			}
			int idx = (acc >>> (bits - Wordlist.BITS)) & (Wordlist.SIZE - 1);
			bits -= Wordlist.BITS;
			acc &= (1 << bits) - 1;
			if (w > 0) {
				sb.append(' ');
			}
			sb.append(wl.word(idx));
		}
		return sb.toString();
	}

	/** Decodes words to bytes; trailing pad bits must be zero. */
	static Optional<byte[]> decodeWords(List<String> tokens) {
		Wordlist wl = Wordlist.get();
		int n = tokens.size() * Wordlist.BITS / 8;
		byte[] out = new byte[n];
		long acc = 0;
		int bits = 0;
		int pos = 0;
		for (String t : tokens) {
			int idx = wl.indexOf(t);
			if (idx < 0) {
				return Optional.empty();
			}
			acc = (acc << Wordlist.BITS) | idx;
			bits += Wordlist.BITS;
			while (bits >= 8 && pos < n) {
				out[pos++] = (byte) (acc >>> (bits - 8));
				bits -= 8;
				acc &= (1L << bits) - 1;
			}
		}
		if (acc != 0) {
			return Optional.empty();
		}
		return Optional.of(out);
	}

	private void wordCandidates(String line, List<byte[]> out) {
		String[] tokens = line.length() > 4096 ? line.substring(0, 4096).split(" ") : line.split(" ");
		Wordlist wl = Wordlist.get();
		int i = 0;
		int runsExamined = 0;
		while (i < tokens.length && runsExamined < 8) {
			while (i < tokens.length && wl.indexOf(tokens[i]) < 0) {
				i++;
			}
			int start = i;
			while (i < tokens.length && wl.indexOf(tokens[i]) >= 0) {
				i++;
			}
			if (i > start) {
				runsExamined++;
				// A player name or server word next to the frame may also be a valid word: try trimming.
				for (int trimStart = 0; trimStart <= 2; trimStart++) {
					for (int trimEnd = 0; trimEnd <= 2; trimEnd++) {
						int from = start + trimStart;
						int to = i - trimEnd;
						if (to - from <= 0) {
							continue;
						}
						int bytes = (to - from) * Wordlist.BITS / 8;
						if (!isValidFrameSize(bytes)) {
							continue;
						}
						decodeWords(java.util.Arrays.asList(tokens).subList(from, to)).ifPresent(out::add);
					}
				}
			}
		}
	}
}
