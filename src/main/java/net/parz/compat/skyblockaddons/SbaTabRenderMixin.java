package net.parz.compat.skyblockaddons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SkyblockerAddons draws every tab line from a plain text with section sign codes, so hex colors of a custom name are
 * lost (the name is white). For a line that is a custom name the styled name is drawn instead.
 */
@Pseudo
@Mixin(value = {}, targets = "com.fix3dll.skyblockaddons.features.tablist.TabListRenderer", remap = false, priority = 5000)
public class SbaTabRenderMixin {
	@WrapOperation(method = "render", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/network/chat/FormattedText;of(Ljava/lang/String;)Lnet/minecraft/network/chat/FormattedText;"),
			require = 0)
	private static FormattedText parz$styledLine(String line, Operation<FormattedText> original) {
		try {
			Component styled = SbaNames.styled(line);
			if (styled != null) {
				return styled;
			}
		} catch (RuntimeException ignored) {
		}
		return original.call(line);
	}
}
