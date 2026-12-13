package net.parz.compat.skyblockaddons;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * SkyblockerAddons recognizes the line of a player (head, level, name) with a pattern like "[0] Name". The line with a
 * custom name ("[0] [H] Pay") does not fit it, the head would be missing: the pattern gets the text from before.
 */
@Pseudo
@Mixin(value = {}, targets = "com.fix3dll.skyblockaddons.features.tablist.TabStringType", remap = false, priority = 5000)
public class SbaTabTypeMixin {
	@ModifyArg(method = {"fromLine", "usernameFromLine"}, index = 0, require = 0, at = @At(value = "INVOKE",
			target = "Lcom/fix3dll/skyblockaddons/core/Regex;matcher(Ljava/lang/CharSequence;)Ljava/util/regex/Matcher;"))
	private static CharSequence parz$realLine(CharSequence line) {
		return line == null ? null : SbaNames.original(line.toString());
	}
}
