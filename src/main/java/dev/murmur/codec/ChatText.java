package dev.murmur.codec;

import java.util.ArrayList;
import java.util.List;

/** Helpers for handling raw chat strings. Pure Java. */
public final class ChatText {
	/** Minecraft's chat length limit (SharedConstants.MAX_CHAT_LENGTH, verified = 256 for 26.3). */
	public static final int MAX_CHAT_LENGTH = 256;

	/** Upper bound on tokens examined per incoming line, so a hostile line can't cost much CPU. */
	private static final int MAX_TOKENS_EXAMINED = 64;

	private ChatText() {
	}

	/**
	 * Splits a chat line into candidate tokens: maximal runs of base64url characters whose length lies
	 * within [minLen, maxLen]. Anything around them (names, brackets, colons, server prefixes) is ignored.
	 */
	public static List<String> candidateTokens(String line, int minLen, int maxLen) {
		List<String> out = new ArrayList<>(2);
		if (line == null || line.isEmpty()) {
			return out;
		}
		int n = Math.min(line.length(), 4096);
		int examined = 0;
		int i = 0;
		while (i < n && examined < MAX_TOKENS_EXAMINED) {
			while (i < n && !Base64Url.isAlphabet(line.charAt(i))) {
				i++;
			}
			int start = i;
			while (i < n && Base64Url.isAlphabet(line.charAt(i))) {
				i++;
			}
			int len = i - start;
			if (len > 0) {
				examined++;
				if (len >= minLen && len <= maxLen) {
					out.add(line.substring(start, i));
				}
			}
		}
		return out;
	}

	/**
	 * Makes decrypted text safe to display: drops control characters, DEL and the section sign (legacy
	 * formatting codes), mirroring Minecraft's StringUtil.isAllowedChatCharacter. Also trims and caps length.
	 */
	public static String sanitizeForDisplay(String text) {
		StringBuilder sb = new StringBuilder(Math.min(text.length(), MAX_CHAT_LENGTH));
		text.codePoints().forEach(cp -> {
			if (isAllowed(cp) && sb.length() < MAX_CHAT_LENGTH) {
				sb.appendCodePoint(cp);
			}
		});
		return sb.toString().strip();
	}

	public static boolean isAllowed(int codePoint) {
		return codePoint >= 32 && codePoint != 127 && codePoint != 0xA7;
	}
}
