package net.parz.misc;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.parz.config.ParzConfigDefinition;
import net.parz.dungeon.BossStats;
import net.parz.skyblock.SkyBlockDetector;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * FPS Boost: leaves out what SkyBlock sends in masses and what general performance mods (Sodium, EntityCulling, ...)
 * can't know is clutter: the damage numbers above mobs, the particle spam of Hypixel and floating hologram text far
 * away. Only the drawing is left out: the game still knows these things, so features like the boss statistics keep
 * working.
 */
public final class Performance {
	/** Hologram text farther away than this (in blocks) is not drawn. */
	private static final double FAR_HOLOGRAM = 24;

	/**
	 * The particles Hypixel sends by the thousand (explosions, fireworks, hit sparks, smoke, magic). Dust and flames
	 * are not in it: Hypixel shows where things are with them (the M7 dragon spawns, for example).
	 */
	private static final Set<ParticleType<?>> SPAM = Set.of(
			ParticleTypes.EXPLOSION, ParticleTypes.EXPLOSION_EMITTER, ParticleTypes.FIREWORK, ParticleTypes.FLASH,
			ParticleTypes.CLOUD, ParticleTypes.POOF, ParticleTypes.SMOKE, ParticleTypes.LARGE_SMOKE, ParticleTypes.WHITE_SMOKE,
			ParticleTypes.CRIT, ParticleTypes.ENCHANTED_HIT, ParticleTypes.SWEEP_ATTACK, ParticleTypes.DAMAGE_INDICATOR,
			ParticleTypes.PORTAL, ParticleTypes.WITCH, ParticleTypes.ENCHANT, ParticleTypes.EFFECT, ParticleTypes.INSTANT_EFFECT,
			ParticleTypes.TOTEM_OF_UNDYING, ParticleTypes.HEART, ParticleTypes.NOTE, ParticleTypes.ANGRY_VILLAGER,
			ParticleTypes.HAPPY_VILLAGER, ParticleTypes.SOUL, ParticleTypes.SNEEZE, ParticleTypes.SPIT,
			ParticleTypes.BUBBLE_POP, ParticleTypes.LAVA, ParticleTypes.DRIPPING_LAVA);

	/** Whether an armor stand's name is a damage number, kept as long as the name stays the same object. */
	private record Verdict(Component name, boolean damageNumber) {
	}

	private static final Map<Integer, Verdict> verdicts = new HashMap<>();
	private static Object verdictsLevel = null;

	private Performance() {
	}

	private static boolean on(net.parz.config.ConfigModel.Toggle part) {
		return ParzConfigDefinition.FPS_BOOST.isEnabled() && part.isEnabled() && SkyBlockDetector.featuresActive();
	}

	/** True if this particle packet of the server is not shown (called on the game thread). */
	public static boolean hideParticles(ClientboundLevelParticlesPacket packet) {
		if (!on(ParzConfigDefinition.FPS_PARTICLES)) {
			return false;
		}
		return particleOf(packet) instanceof ParticleOptions particle && SPAM.contains(particle.getType());
	}

	private static java.lang.reflect.Method particleGetter = null;

	/** The particle of the packet: the getter is getParticle() in Minecraft 26.2 and particle() in 26.3. */
	private static Object particleOf(ClientboundLevelParticlesPacket packet) {
		try {
			if (particleGetter == null) {
				try {
					particleGetter = packet.getClass().getMethod("getParticle");
				} catch (NoSuchMethodException e) {
					particleGetter = packet.getClass().getMethod("particle");
				}
			}
			return particleGetter.invoke(packet);
		} catch (ReflectiveOperationException e) {
			return null;
		}
	}

	/** True if this entity is not drawn this frame. */
	public static boolean hideEntity(Entity entity) {
		if (!(entity instanceof ArmorStand) || !entity.hasCustomName()) {
			return false;
		}
		boolean numbers = on(ParzConfigDefinition.FPS_DAMAGE_NUMBERS);
		boolean far = on(ParzConfigDefinition.FPS_FAR_HOLOGRAMS);
		if (!numbers && !far) {
			return false;
		}
		Minecraft client = Minecraft.getInstance();
		if (far && entity.isInvisible() && client.gameRenderer.mainCamera().position().distanceToSqr(entity.position())
				> FAR_HOLOGRAM * FAR_HOLOGRAM) {
			return true;
		}
		return numbers && isDamageNumber(client, entity);
	}

	private static boolean isDamageNumber(Minecraft client, Entity entity) {
		if (client.level != verdictsLevel) {
			verdictsLevel = client.level;
			verdicts.clear();
		}
		Component name = entity.getCustomName();
		Verdict verdict = verdicts.get(entity.getId());
		if (verdict == null || verdict.name() != name) {
			verdict = new Verdict(name, name != null && BossStats.isDamageNumber(name.getString()));
			if (verdicts.size() > 5_000) {
				verdicts.clear();
			}
			verdicts.put(entity.getId(), verdict);
		}
		return verdict.damageNumber();
	}
}
