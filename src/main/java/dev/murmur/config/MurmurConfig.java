package dev.murmur.config;

import dev.murmur.codec.LineFormat;

/**
 * Persisted, non-secret settings (secrets live in the encrypted keystore from v0.4 on).
 * Plain fields so Gson can (de)serialize them; always validated by {@link #sanitize()}.
 */
public final class MurmurConfig {
	public static final int CURRENT_VERSION = 3;
	public static final String DEFAULT_PREFIX = "@e ";
	public static final String DEFAULT_DIRECT_PREFIX = "@>";
	public static final int DEFAULT_THROTTLE_MS = 1100;
	public static final int MIN_THROTTLE_MS = 300;
	public static final int MAX_THROTTLE_MS = 10_000;
	public static final int DEFAULT_MAX_FRAMES = 8;

	public enum DisplayMode {
		/** Hide the gibberish line(s) and show only the decrypted message. */
		REPLACE,
		/** Keep the gibberish line(s) and add the decrypted message below. */
		BOTH
	}

	public int configVersion = CURRENT_VERSION;
	/** Typing this at the start of a chat message encrypts it for the group. */
	public String prefix = DEFAULT_PREFIX;
	/** "@>name text" sends a message only that contact can read. */
	public String directPrefix = DEFAULT_DIRECT_PREFIX;
	public DisplayMode displayMode = DisplayMode.REPLACE;
	/** How encrypted lines look: random characters (fewer lines) or random words. */
	public LineFormat style = LineFormat.COMPACT;
	/** Delay between lines of a multi-line message, to stay under server spam limits. */
	public int throttleMs = DEFAULT_THROTTLE_MS;
	/** Longest message, in chat lines. */
	public int maxFrames = DEFAULT_MAX_FRAMES;
	/** Hide group messages whose sender is not a verified contact. */
	public boolean requireVerifiedSenders = false;
	/**
	 * Legacy (v1/v2) plaintext group key. Only read for migration into the keystore, then cleared.
	 * SECRET while present.
	 */
	public String groupKey = null;

	public MurmurConfig sanitize() {
		if (prefix == null || prefix.isEmpty() || prefix.length() > 16 || prefix.startsWith("/")) {
			prefix = DEFAULT_PREFIX;
		}
		if (directPrefix == null || directPrefix.isEmpty() || directPrefix.length() > 16 || directPrefix.startsWith("/")
				|| directPrefix.startsWith(prefix) || prefix.startsWith(directPrefix)) {
			directPrefix = DEFAULT_DIRECT_PREFIX;
			if (prefix.startsWith(directPrefix) || directPrefix.startsWith(prefix)) {
				prefix = DEFAULT_PREFIX;
			}
		}
		if (displayMode == null) {
			displayMode = DisplayMode.REPLACE;
		}
		if (style == null) {
			style = LineFormat.COMPACT;
		}
		throttleMs = Math.clamp(throttleMs, MIN_THROTTLE_MS, MAX_THROTTLE_MS);
		maxFrames = Math.clamp(maxFrames, 1, 16);
		if (groupKey != null && groupKey.isBlank()) {
			groupKey = null;
		}
		return this;
	}
}
