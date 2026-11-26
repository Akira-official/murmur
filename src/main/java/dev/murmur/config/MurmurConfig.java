package dev.murmur.config;

/**
 * Persisted settings. Plain fields so Gson can (de)serialize them; validated by {@link #sanitize()}.
 *
 * <p>v0.1 note: the group key is stored here in its export form. This is temporary per the plan; v0.4
 * moves it into a keystore encrypted with a master password.
 */
public final class MurmurConfig {
	public static final int CURRENT_VERSION = 1;
	public static final String DEFAULT_PREFIX = "@e ";

	public enum DisplayMode {
		/** Hide the gibberish line and show only the decrypted message. */
		REPLACE,
		/** Keep the gibberish line and add the decrypted message below it. */
		BOTH
	}

	public int configVersion = CURRENT_VERSION;
	/** Typing this at the start of a chat message encrypts just that message. Empty disables. */
	public String prefix = DEFAULT_PREFIX;
	public DisplayMode displayMode = DisplayMode.REPLACE;
	/** Group key in export form, or null. SECRET. */
	public String groupKey = null;

	public MurmurConfig sanitize() {
		if (prefix == null || prefix.length() > 16 || prefix.startsWith("/")) {
			prefix = DEFAULT_PREFIX;
		}
		if (displayMode == null) {
			displayMode = DisplayMode.REPLACE;
		}
		if (groupKey != null && groupKey.isBlank()) {
			groupKey = null;
		}
		configVersion = CURRENT_VERSION;
		return this;
	}
}
