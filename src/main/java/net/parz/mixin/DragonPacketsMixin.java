package net.parz.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.parz.dungeon.DragonMarkers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives the dragon arrow stack indicator the two packets it needs: the spawn particles and the dragon itself. FPS Boost
 * drops particle spam here too, after the dragon markers have read the packet.
 */
@Mixin(ClientPacketListener.class)
public abstract class DragonPacketsMixin {
	@Inject(method = "handleParticleEvent(Lnet/minecraft/network/protocol/game/ClientboundLevelParticlesPacket;)V", at = @At("HEAD"), cancellable = true)
	private void parz$particles(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
		try {
			DragonMarkers.onParticles(packet);
			net.parz.slayer.SvenChief.onParticles(packet); // before FPS Boost can drop the particle
			if (net.parz.slayer.VoidgloomBeams.onParticles(packet)) {
				ci.cancel(); // a particle of a Voidgloom beam that is drawn as a clean line
				return;
			}
			// FPS Boost: dropped only on the game thread, after the dragon markers have seen the packet
			if (net.minecraft.client.Minecraft.getInstance().isSameThread() && net.parz.misc.Performance.hideParticles(packet)) {
				ci.cancel();
			}
		} catch (Throwable t) {
			net.parz.Debug.error("dragon particles", t);
		}
	}

	@Inject(method = "handleAddEntity(Lnet/minecraft/network/protocol/game/ClientboundAddEntityPacket;)V", at = @At("HEAD"))
	private void parz$entity(ClientboundAddEntityPacket packet, CallbackInfo ci) {
		try {
			DragonMarkers.onEntity(packet);
		} catch (Throwable t) {
			net.parz.Debug.error("dragon entity", t);
		}
	}
}
