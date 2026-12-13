package net.parz.compat.skyblocker;

import net.minecraft.network.chat.Component;
import net.parz.badge.PlayerBadge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The text lines of the widgets of Skyblocker's fancy tab list (island, players, guests, ...): the name of a Parz user in
 * a line is changed at the moment the line is drawn. Skyblocker's own data (which it parses) is not touched.
 */
@Pseudo
@Mixin(value = {}, remap = false, priority = 5000, targets = {
		"de.hysky.skyblocker.skyblock.tabhud.widget.element.PlainTextElement",
		"de.hysky.skyblocker.skyblock.tabhud.widget.element.IcoTextElement",
		"de.hysky.skyblocker.skyblock.tabhud.widget.element.IcoFatTextElement",
		"de.hysky.skyblocker.skyblock.tabhud.widget.element.TextureTextElement",
		"de.hysky.skyblocker.skyblock.tabhud.widget.element.ProgressElement"})
public class SkyblockerTextMixin {
	@ModifyArg(method = "extractRenderState", index = 1, require = 0, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V"))
	private Component parz$customName(Component line) {
		try {
			Component shown = PlayerBadge.applyInTextCached(line);
			PlayerBadge.skyblockerSeen(line, shown);
			return shown;
		} catch (RuntimeException e) {
			return line;
		}
	}
}
