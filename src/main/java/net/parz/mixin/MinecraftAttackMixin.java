package net.parz.mixin;

import net.minecraft.client.Minecraft;
import net.parz.dungeon.BossStats;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every left click, also into the air: the Mage's beam is fired with it. */
@Mixin(Minecraft.class)
public abstract class MinecraftAttackMixin {
	@Inject(method = "startAttack", at = @At("HEAD"))
	private void parz$attack(CallbackInfoReturnable<Boolean> cir) {
		BossStats.onAttack();
	}
}
