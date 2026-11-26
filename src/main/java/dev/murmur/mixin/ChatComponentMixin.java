package dev.murmur.mixin;

import dev.murmur.chat.ChatUi;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla writes every chat line to latest.log via the private {@code ChatComponent.logChatMessage(GuiMessage)}
 * (verified in 26.3 bytecode: called from {@code addMessage}). Decrypted messages must never reach log files,
 * so this skips logging only while Murmur itself is adding a decrypted line. Everything else logs as normal.
 */
@Mixin(ChatComponent.class)
abstract class ChatComponentMixin {
	@Inject(method = "logChatMessage", at = @At("HEAD"), cancellable = true)
	private void murmur$skipLoggingDecrypted(GuiMessage message, CallbackInfo ci) {
		if (ChatUi.isAddingPrivateLine()) {
			ci.cancel();
		}
	}
}
