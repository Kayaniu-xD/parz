package net.parz.compat.skyblocker;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.parz.badge.PlayerBadge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A player in the fancy tab list of Skyblocker: its widget reads the display name of the tab entry and draws it itself,
 * so the vanilla tab list hook never sees it. The name is changed at the moment the widget takes it (the tab entry stays
 * as it is, other mods still read the real name).
 */
@Pseudo
@Mixin(value = {}, targets = "de.hysky.skyblocker.skyblock.tabhud.widget.element.PlayerElement", remap = false, priority = 5000)
public class SkyblockerPlayerElementMixin {
	@WrapOperation(method = "<init>(Lnet/minecraft/client/multiplayer/PlayerInfo;Lnet/minecraft/network/chat/Component;Z)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/PlayerInfo;getTabListDisplayName()Lnet/minecraft/network/chat/Component;"),
			require = 0)
	private Component parz$customName(PlayerInfo info, Operation<Component> original) {
		Component name = original.call(info);
		try {
			if (name == null) {
				return null;
			}
			Component shown = PlayerBadge.applyInTextCached(name);
			PlayerBadge.skyblockerSeen(name, shown);
			return shown;
		} catch (RuntimeException e) {
			return name;
		}
	}
}
