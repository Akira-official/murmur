package dev.murmur.codec;

import java.util.Locale;
import java.util.Set;

/**
 * Decides what happens to text the player is about to send. Pure Java, so every rule is unit-tested.
 *
 * <p>The rule is "when in doubt, don't send plaintext": anything that looks like a mistyped encryption prefix
 * is held back instead of being sent as ordinary chat.
 */
public final class SendRouter {
	public enum Kind {
		/** Ordinary chat: let it through unchanged. */
		PLAIN,
		/** Encrypt {@link Route#text()} for the group. */
		GROUP,
		/** Encrypt for one contact; {@link Route#text()} is "name message". */
		DIRECT,
		/** Looks like a mistyped prefix: hold it back and ask. */
		SUSPICIOUS
	}

	public record Route(Kind kind, String text) {
		@Override
		public String toString() {
			return "Route[" + kind + "]"; // never the text
		}
	}

	/** Vanilla and common plugin commands whose arguments are a chat message. */
	private static final Set<String> CHAT_COMMANDS = Set.of("msg", "tell", "w", "whisper", "r", "reply", "m", "t",
			"pm", "dm", "message", "say", "me", "teammsg", "tm", "mail", "ac", "gc", "pc", "fc", "p", "g", "shout");

	private SendRouter() {
	}

	public static Route route(String message, String prefix, String directPrefix, boolean encryptAll) {
		String text = message.strip();
		// Prefixes match in any letter case: "@E hi" clearly means "@e hi".
		if (startsWithIgnoreCase(text, directPrefix)) {
			return new Route(Kind.DIRECT, text.substring(directPrefix.length()).strip());
		}
		if (startsWithIgnoreCase(text, prefix)) {
			return new Route(Kind.GROUP, text.substring(prefix.length()).strip());
		}
		if (encryptAll) {
			return new Route(Kind.GROUP, text);
		}
		String squeezed = text.replaceAll("\\s+", "");
		if (isMistyped(squeezed, prefix) || isMistyped(squeezed, directPrefix)) {
			return new Route(Kind.SUSPICIOUS, text);
		}
		return new Route(Kind.PLAIN, message);
	}

	/**
	 * True if a slash command (without the slash) would send readable chat although the player expects
	 * encryption: encrypt-all is on, or the text carries a Murmur prefix.
	 */
	public static boolean isPlaintextChatCommand(String command, String prefix, String directPrefix, boolean encryptAll) {
		String stripped = command.strip();
		int space = stripped.indexOf(' ');
		if (space < 0) {
			return false;
		}
		String name = stripped.substring(0, space).toLowerCase(Locale.ROOT);
		name = name.substring(name.indexOf(':') + 1); // minecraft:msg -> msg
		if (!CHAT_COMMANDS.contains(name)) {
			return false;
		}
		String args = stripped.substring(space).toLowerCase(Locale.ROOT);
		return encryptAll || args.contains(" " + prefix.strip().toLowerCase(Locale.ROOT) + " ")
				|| args.contains(" " + directPrefix.strip().toLowerCase(Locale.ROOT));
	}

	private static boolean isMistyped(String squeezed, String prefix) {
		String core = prefix.replaceAll("\\s+", "");
		// A purely alphanumeric prefix ("enc ") would flag ordinary words ("encore"), so it is not checked.
		boolean distinctive = core.chars().anyMatch(c -> !Character.isLetterOrDigit(c));
		return distinctive && startsWithIgnoreCase(squeezed, core);
	}

	private static boolean startsWithIgnoreCase(String s, String prefix) {
		return s.regionMatches(true, 0, prefix, 0, prefix.length());
	}
}
