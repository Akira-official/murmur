package dev.murmur.codec;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Raw DEFLATE (no zlib header) with a hard output cap on decompression, so a "zip bomb" can't hurt. */
public final class Compressor {
	private Compressor() {
	}

	public static byte[] deflate(byte[] input) {
		Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
		try {
			deflater.setInput(input);
			deflater.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream(input.length + 16);
			byte[] buf = new byte[512];
			while (!deflater.finished()) {
				int n = deflater.deflate(buf);
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		} finally {
			deflater.end();
		}
	}

	/** Inflates strictly: the stream must end exactly at the input's end and produce at most maxOutput bytes. */
	public static Optional<byte[]> inflate(byte[] input, int maxOutput) {
		Inflater inflater = new Inflater(true);
		try {
			inflater.setInput(input);
			byte[] out = new byte[Math.min(maxOutput + 1, 4096)];
			int total = 0;
			while (!inflater.finished()) {
				if (total == out.length) {
					if (out.length > maxOutput) {
						return Optional.empty();
					}
					out = Arrays.copyOf(out, Math.min(out.length * 2, maxOutput + 1));
				}
				int n = inflater.inflate(out, total, out.length - total);
				if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
					return Optional.empty();
				}
				total += n;
				if (total > maxOutput) {
					return Optional.empty();
				}
			}
			if (inflater.getRemaining() != 0) {
				return Optional.empty();
			}
			return Optional.of(Arrays.copyOf(out, total));
		} catch (DataFormatException e) {
			return Optional.empty();
		} finally {
			inflater.end();
		}
	}
}
