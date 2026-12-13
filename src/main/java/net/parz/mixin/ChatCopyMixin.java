package net.parz.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.parz.chat.ChatCopy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Right click on a chat message copies it, shift + right click copies it with its color codes (see ChatCopy). */
@Mixin(ChatScreen.class)
public abstract class ChatCopyMixin {
	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void parz$copy(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		try {
			if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && ChatCopy.copyAt(event.x(), event.y(), event.hasShiftDown())) {
				cir.setReturnValue(true);
			}
		} catch (RuntimeException e) {
			net.parz.Debug.error("chat copy", e);
		}
	}
}
