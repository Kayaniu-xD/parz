package net.parz.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonInfo;
import net.parz.gui.PetsView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The mouse wheel over the pets book scrolls the book. It is taken as soon as the game gets it: other mods react to the
 * wheel over the real menu behind the book (item lists, scrollable tooltips), and then nothing in the book would move.
 * Outside the book the wheel is left to them. The same goes for the mouse buttons: many mods hook the clicks of the
 * container screens (and one of them taking the click first leaves the book without working buttons), so a click on the
 * book is taken here, before any screen or mod sees it.
 */
@Mixin(value = MouseHandler.class, priority = 100)
public abstract class PetsScrollMixin {
	@Inject(method = "onScroll(JDD)V", at = @At("HEAD"), cancellable = true)
	private void parz$scrollPets(long window, double xOffset, double yOffset, CallbackInfo ci) {
		Minecraft client = Minecraft.getInstance();
		Screen screen = client.gui.screen();
		if (yOffset == 0 || window != client.getWindow().handle() || client.gui.overlay() != null || screen == null
				|| !PetsView.appliesSafe(screen)) {
			return;
		}
		double x = client.mouseHandler.getScaledXPos(client.getWindow());
		double y = client.mouseHandler.getScaledYPos(client.getWindow());
		if (!PetsView.over(x, y)) {
			return;
		}
		// as far as the game itself would scroll, with the player's wheel settings
		double amount = (client.options.discreteMouseScroll().get() ? Math.signum(yOffset) : yOffset)
				* client.options.mouseWheelSensitivity().get();
		client.getFramerateLimitTracker().onInputReceived();
		net.parz.Debug.guard("pets menu", () -> PetsView.scroll(x, y, amount));
		ci.cancel();
	}

	@Inject(method = "onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V", at = @At("HEAD"), cancellable = true)
	private void parz$clickPets(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
		Minecraft client = Minecraft.getInstance();
		Screen screen = client.gui.screen();
		if (window != client.getWindow().handle() || client.gui.overlay() != null || screen == null || !PetsView.appliesSafe(screen)) {
			return;
		}
		double x = client.mouseHandler.getScaledXPos(client.getWindow());
		double y = client.mouseHandler.getScaledYPos(client.getWindow());
		if (!PetsView.over(x, y)) {
			return;
		}
		if (action == com.mojang.blaze3d.platform.InputConstants.PRESS) { // pressed (released and repeated clicks are swallowed too, nothing behind the book may act)
			net.parz.Debug.guard("pets menu", () -> PetsView.click(x, y, info.button()));
		}
		ci.cancel();
	}
}
