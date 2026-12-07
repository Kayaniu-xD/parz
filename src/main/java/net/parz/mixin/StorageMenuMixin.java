package net.parz.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.inventory.Slot;
import net.parz.gui.StorageView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Draws the /storage menu in the style of the Parz website (see StorageView). The real menu stays open, only
 * drawing and mouse input are taken over while the screen is the storage overview.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class StorageMenuMixin {
	@Shadow
	protected Slot hoveredSlot;

	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("HEAD"), cancellable = true)
	private void parz$renderStorage(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		Screen screen = (Screen) (Object) this;
		if (StorageView.applies(screen)) {
			// no slot is hovered: keys like 1-9 or Q must not act on a slot behind the panel
			this.hoveredSlot = null;
			net.parz.Debug.guard("storage menu", () -> StorageView.render(screen, graphics, mouseX, mouseY));
			ci.cancel();
		}
	}

	@Inject(method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z", at = @At("HEAD"), cancellable = true)
	private void parz$clickStorage(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		if (StorageView.applies((Screen) (Object) this)) {
			cir.setReturnValue(StorageView.click(event.x(), event.y(), event.button()));
		}
	}

	@Inject(method = "mouseScrolled(DDDD)Z", at = @At("HEAD"), cancellable = true)
	private void parz$scrollStorage(double mouseX, double mouseY, double scrollX, double scrollY, CallbackInfoReturnable<Boolean> cir) {
		if (StorageView.applies((Screen) (Object) this)) {
			cir.setReturnValue(StorageView.scroll(mouseX, mouseY, scrollY));
		}
	}

	/** The labels of a storage page (title, "Inventory") are drawn in light colours: the vanilla grey is not readable on the panel. */
	@Inject(method = "extractLabels(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V", at = @At("HEAD"), cancellable = true)
	private void parz$storageLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		Screen screen = (Screen) (Object) this;
		if (StorageView.pageApplies(screen)) {
			net.parz.Debug.guard("storage page", () -> StorageView.drawPageLabels(screen, graphics));
			ci.cancel();
		}
	}

	/** Typing into the search box of the storage overview (it only reacts once the box is clicked). */
	@Inject(method = "keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z", at = @At("HEAD"), cancellable = true)
	private void parz$keyStorage(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (StorageView.applies((Screen) (Object) this) && StorageView.key(event.key(), event.scancode())) {
			cir.setReturnValue(true);
		}
	}
}
