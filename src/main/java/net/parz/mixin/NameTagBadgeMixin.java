package net.parz.mixin;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.parz.badge.PlayerBadge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The [H] badge above the head of a player, and the name in "Spawned by: Name" above a slayer boss. */
@Mixin(value = EntityRenderer.class, priority = 5000)
public abstract class NameTagBadgeMixin {
	@Inject(method = "getNameTag", at = @At("RETURN"), cancellable = true)
	private void parz$badge(Entity entity, CallbackInfoReturnable<Component> cir) {
		try {
			Component tag = cir.getReturnValue();
			if (entity instanceof Player player) {
				// the name inside the tag (a score or an icon next to it stays), or the whole tag as the badge
				Component shown = PlayerBadge.applyInEntityName(tag);
				cir.setReturnValue(shown != tag ? shown : PlayerBadge.apply(player.getGameProfile().name(), tag));
			} else if (entity.hasCustomName()) {
				// slayer bosses ("Name's SLAYER BOSS"), dead teammates and every other named entity with the name of a Parz user
				cir.setReturnValue(net.parz.misc.MobNames.apply(PlayerBadge.applyInEntityName(tag)));
			}
		} catch (RuntimeException ignored) {
			// the name stays as it is
		}
	}
}
