package net.parz.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.world.scores.Objective;
import net.parz.config.ParzConfigDefinition;
import net.parz.skyblock.SkyBlockDetector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * "Hide Scoreboard": the sidebar of the game is not drawn (for example to use another mod's scoreboard instead). Only the
 * drawing is skipped: the scoreboard itself stays, so every mod that reads it keeps working.
 */
@Mixin(Hud.class)
public abstract class HideSidebarMixin {
	@Inject(method = "displayScoreboardSidebar", at = @At("HEAD"), cancellable = true)
	private void parz$hideSidebar(GuiGraphicsExtractor graphics, Objective objective, CallbackInfo ci) {
		if (ParzConfigDefinition.HIDE_SIDEBAR.isEnabled() && SkyBlockDetector.featuresActive()) {
			ci.cancel();
		}
	}
}
