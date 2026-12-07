package net.parz.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.parz.gui.StorageView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The inside of an Ender Chest page or a backpack: the texture of the chest is replaced by the Parz panel (see
 * StorageView). Slots, items, tooltips and clicks are still the ones of the real menu.
 */
@Mixin(ContainerScreen.class)
public abstract class StoragePageMixin {
	@Inject(method = "extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("HEAD"), cancellable = true)
	private void parz$storagePageBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		Screen screen = (Screen) (Object) this;
		if (StorageView.pageApplies(screen)) {
			net.parz.Debug.guard("storage page", () -> StorageView.drawPageBackground(screen, graphics, mouseX, mouseY));
			ci.cancel();
		}
	}
}
