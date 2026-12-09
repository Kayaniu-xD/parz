package net.parz.mixin;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.parz.gui.StorageView;
import net.parz.gui.StorageWindow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * The /storage menu and the Ender Chest pages / backpacks are shown in a window of their own (StorageWindow), like the
 * /pz menu, instead of the normal container screen: item lists of other mods (recipe viewers) only show on container
 * screens, so they stay away. The menu itself is the real one of the server; the window only draws and clicks it.
 */
@Mixin(Gui.class)
public abstract class StorageWindowMixin {
	@ModifyVariable(method = "setScreen(Lnet/minecraft/client/gui/screens/Screen;)V", at = @At("HEAD"), argsOnly = true)
	private Screen parz$storageWindow(Screen screen) {
		if (screen instanceof AbstractContainerScreen<?> container) {
			try {
				int kind = StorageView.kindOf(container);
				if (kind != 0) {
					return new StorageWindow(container, kind == 2);
				}
			} catch (Throwable t) {
				net.parz.Debug.error("storage window", t);
			}
		}
		return screen;
	}
}
