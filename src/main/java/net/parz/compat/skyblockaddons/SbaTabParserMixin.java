package net.parz.compat.skyblockaddons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.parz.badge.PlayerBadge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The tab list of SkyblockerAddons: it reads every name of the tab list itself (getNameForDisplay, outside of the drawing
 * of the game, so the hook of Parz there never runs) and draws the lines with its own renderer. The custom name is put
 * in at the moment the parser reads the name; the tab entry itself stays as it is, other mods still read the real name.
 */
@Pseudo
@Mixin(value = {}, targets = "com.fix3dll.skyblockaddons.features.tablist.TabListParser", remap = false, priority = 5000)
public class SbaTabParserMixin {
	@WrapOperation(method = "parseColumns", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/components/PlayerTabOverlay;getNameForDisplay(Lnet/minecraft/client/multiplayer/PlayerInfo;)Lnet/minecraft/network/chat/Component;"),
			require = 0)
	private static Component parz$customName(PlayerTabOverlay overlay, PlayerInfo info, Operation<Component> original) {
		Component name = original.call(overlay, info);
		try {
			if (name == null) {
				return null;
			}
			Component shown = PlayerBadge.applyInTextCached(name);
			if (shown != name) {
				// SBA decides from the text what a line is (player with head, title, ...): it must still see the real name
				SbaNames.remember(shown.getString(), name.getString(), shown);
			}
			return shown;
		} catch (RuntimeException e) {
			return name;
		}
	}
}
