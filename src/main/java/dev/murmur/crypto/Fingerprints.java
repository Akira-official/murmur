package dev.murmur.crypto;

import java.util.Locale;

/** Formats fingerprint bytes as groups of four hex digits: {@code ABCD-1234-...}. */
public final class Fingerprints {
	private Fingerprints() {
	}

	public static String format(byte[] fp) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i + 1 < fp.length; i += 2) {
			if (i > 0) {
				sb.append('-');
			}
			sb.append(String.format(Locale.ROOT, "%02X%02X", fp[i], fp[i + 1]));
		}
		return sb.toString();
	}
}
