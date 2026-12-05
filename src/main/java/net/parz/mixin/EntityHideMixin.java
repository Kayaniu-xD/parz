package net.parz.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.parz.misc.Performance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * FPS Boost: damage numbers and far hologram text are not drawn. The entity is taken by type, not by position: the
 * method has one more argument in Minecraft 26.3 than in 26.2.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityHideMixin {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private void parz$hide(CallbackInfoReturnable<Boolean> cir, @Local(argsOnly = true) Entity entity) {
		if (Performance.hideEntity(entity)) {
			cir.setReturnValue(false);
		}
	}
}
