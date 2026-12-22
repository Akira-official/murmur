package dev.murmur.gui;

import dev.murmur.chat.MurmurState;
import dev.murmur.codec.LineFormat;
import dev.murmur.config.MurmurConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Non-secret settings. Values are validated by {@link MurmurConfig#sanitize()} before saving. */
public final class SettingsScreen extends BaseScreen {
	private MurmurConfig.DisplayMode display;
	private LineFormat style;
	private boolean requireVerified;
	private EditBox prefix;
	private EditBox directPrefix;
	private EditBox throttle;
	private EditBox maxFrames;

	public SettingsScreen(Screen parent, MurmurState state) {
		super(Component.literal("Murmur: settings"), parent, state);
		MurmurConfig c = state.config();
		display = c.displayMode;
		style = c.style;
		requireVerified = c.requireVerifiedSenders;
	}

	@Override
	protected void init() {
		MurmurConfig c = state.config();
		int y = Math.max(4, (height - 230) / 2);
		title(y);
		y += 16;
		int left = centerX() - 152;
		button(left, y, 304, Component.literal("Decrypted messages: " + (display == MurmurConfig.DisplayMode.REPLACE
				? "replace the gibberish" : "show below the gibberish")), b -> {
			display = display == MurmurConfig.DisplayMode.REPLACE ? MurmurConfig.DisplayMode.BOTH : MurmurConfig.DisplayMode.REPLACE;
			b.setMessage(Component.literal("Decrypted messages: " + (display == MurmurConfig.DisplayMode.REPLACE
					? "replace the gibberish" : "show below the gibberish")));
		});
		y += 22;
		button(left, y, 304, styleLabel(), b -> {
			style = style == LineFormat.COMPACT ? LineFormat.WORDS : LineFormat.COMPACT;
			b.setMessage(styleLabel());
		});
		y += 22;
		button(left, y, 304, verifiedLabel(), b -> {
			requireVerified = !requireVerified;
			b.setMessage(verifiedLabel());
		});
		y += 26;
		label(left, y, "Group prefix");
		prefix = textBox(left + 154, y, 150, prefix == null ? c.prefix : prefix.getValue(), 16, Component.literal("Group prefix"));
		y += 22;
		label(left, y, "Private message prefix");
		directPrefix = textBox(left + 154, y, 150, directPrefix == null ? c.directPrefix : directPrefix.getValue(), 16, Component.literal("DM prefix"));
		y += 22;
		label(left, y, "Delay between lines (ms)");
		throttle = textBox(left + 154, y, 150, throttle == null ? Integer.toString(c.throttleMs) : throttle.getValue(), 5, Component.literal("ms"));
		y += 22;
		label(left, y, "Max lines per message");
		maxFrames = textBox(left + 154, y, 150, maxFrames == null ? Integer.toString(c.maxFrames) : maxFrames.getValue(), 2, Component.literal("lines"));
		y += 26;
		button(centerX() - 102, y, 100, Component.literal("Save"), b -> save());
		button(centerX() + 2, y, 100, Component.literal("Cancel"), b -> onClose());
		statusLine(y + 24);
	}

	private void label(int x, int y, String text) {
		addRenderableWidget(new net.minecraft.client.gui.components.StringWidget(x, y + 5, 150, 12,
				Component.literal(text).withStyle(ChatFormatting.GRAY), font));
	}

	private Component styleLabel() {
		return Component.literal("Encrypted text looks like: " + (style == LineFormat.COMPACT
				? "random characters (fewer lines)" : "random words (more lines)"));
	}

	private Component verifiedLabel() {
		return Component.literal("Group messages from non-contacts: " + (requireVerified ? "hide" : "show (marked)"));
	}

	private void save() {
		int throttleMs;
		int frames;
		try {
			throttleMs = Integer.parseInt(throttle.getValue().strip());
			frames = Integer.parseInt(maxFrames.getValue().strip());
		} catch (NumberFormatException e) {
			setStatus("Delay and max lines must be numbers.", false);
			return;
		}
		if (throttleMs < MurmurConfig.MIN_THROTTLE_MS || throttleMs > MurmurConfig.MAX_THROTTLE_MS || frames < 1 || frames > 16) {
			setStatus("Delay must be " + MurmurConfig.MIN_THROTTLE_MS + "-" + MurmurConfig.MAX_THROTTLE_MS
					+ " ms and max lines 1-16.", false);
			return;
		}
		String p = prefix.getValue();
		String dp = directPrefix.getValue();
		if (p.isEmpty() || dp.isEmpty() || p.startsWith("/") || dp.startsWith("/") || p.startsWith(dp) || dp.startsWith(p)) {
			setStatus("Prefixes must be non-empty, not start with /, and not overlap.", false);
			return;
		}
		MurmurConfig c = state.config();
		c.displayMode = display;
		c.style = style;
		c.requireVerifiedSenders = requireVerified;
		c.prefix = p;
		c.directPrefix = dp;
		c.throttleMs = throttleMs;
		c.maxFrames = frames;
		c.sanitize();
		if (state.saveConfig()) {
			onClose();
		} else {
			setStatus("Could not save settings to disk.", false);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
