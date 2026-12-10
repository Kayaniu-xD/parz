package net.parz.slayer;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.parz.config.ParzConfigDefinition;
import net.parz.dungeon.DungeonInfo;
import net.parz.skyblock.SkyBlockDetector;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sven Packmaster, tier V: the Alpha Chief solver.
 *
 * <p>Based on the Alpha Chief solver of CaribouStonks by Siroz555 (SvenBossFeature, AlphaChief, ChiefType and the boss
 * detection of its SlayerManager), https://github.com/Siroz555/CaribouStonks, GNU Lesser General Public License v3.0,
 * used with the permission of the author. Ported to the Parz mod: the same scoring and the same way of finding the
 * boss and the chiefs, drawn as a box and a line on the HUD instead of the glow and the world line of that mod.
 *
 * <p>How it works: while the boss is visible it is the target. When it hides in a chief (the boss entity turns
 * invisible) its name tag stays visible and floats above that chief. Every tick the chief nearest to the name tag
 * (sideways, within 1.5 blocks) gets evidence, and the SOUL particles that appear on a chief count too. The evidence
 * fades quickly; the chief that is above the minimum is the target, and the target only changes when another one is
 * clearly ahead (hysteresis). A stunned chief (1 health on the client) cannot be possessed and is ignored.
 *
 * <p>Only your own fight counts: the boss is the one with your account name next to it ("Spawned by: Name" /
 * "Name's SLAYER BOSS"; the real account name, so a custom or changed name does not matter). Every chief nearby is
 * tracked, but only the one under YOUR boss's name tag gets evidence, so the chiefs of another player fighting next to
 * you are never marked.
 */
public final class SvenChief {
	private static final double PROXIMITY_RADIUS_SQR = 1.5D * 1.5D;
	private static final double PROXIMITY_EVIDENCE = 1.5D; // per tick
	private static final double SOUL_PARTICLE_RADIUS_SQR = 2.0D * 2.0D;
	private static final double SOUL_PARTICLE_EVIDENCE = 4D;
	/** A SOUL particle counts only this close (sideways) to your boss's name tag. */
	private static final double SOUL_NEAR_TAG_SQR = 3.0D * 3.0D;
	private static final double MIN_EVIDENCE = 3D;
	private static final double SWITCH_MARGIN = 2D;
	private static final double EVIDENCE_DECAY = 0.9D;
	private static final float STUNNED_HEALTH = 1.0F;

	private static final double SEARCH_RADIUS = 48;
	private static final int SCAN_EVERY_TICKS = 5;
	private static final int SIDEBAR_EVERY_TICKS = 10;

	private static final Pattern BOSS_TAG = Pattern.compile("Sven Packmaster|Packmaster Soul");
	private static final Pattern QUEST_TIER_V = Pattern.compile("Sven Packmaster\\s+V\\b");

	private static final int LINE_COLOR = 0xFF55FF55;
	private static final int BOX_COLOR = 0xFF55FF55;
	private static final int BOX_FILL = 0x2855FF55;

	private enum ChiefType {
		WARRIOR("Warrior Wolf"), RANGER("Ranger Wolf"), HOWLING("Howling Wolf"), EXPLOSIVE("Explosive Wolf");

		final String displayName;

		ChiefType(String displayName) {
			this.displayName = displayName;
		}

		static ChiefType fromName(String name) {
			for (ChiefType type : values()) {
				if (name.contains(type.displayName)) {
					return type;
				}
			}
			return null;
		}
	}

	private static final class Chief {
		final Entity entity;
		final ChiefType type;
		double evidence;

		Chief(Entity entity, ChiefType type) {
			this.entity = entity;
			this.type = type;
		}

		void tick(boolean possessing) {
			evidence = possessing ? evidence * EVIDENCE_DECAY : 0D;
		}

		boolean isStunned() {
			return entity instanceof LivingEntity living && living.getHealth() <= STUNNED_HEALTH;
		}

		boolean isGone() {
			return entity.isRemoved() || !entity.isAlive();
		}
	}

	private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
	private static final Vector4f CLIP = new Vector4f();
	private static Vec3 cameraPos;
	private static int screenW;
	private static int screenH;

	private static final Map<Integer, Chief> CHIEFS = new HashMap<>();
	private static int tick = 0;
	private static boolean questV = false;
	private static boolean bossSpawned = false;
	private static ArmorStand bossTag = null;
	/** True once the boss tag is known to be yours (your name next to it), not only the nearest one. */
	private static boolean bossOwned = false;
	/** The name tags of the chiefs that are tracked already. */
	private static final Set<Integer> CHIEF_TAGS = new HashSet<>();
	private static LivingEntity boss = null;
	private static Entity target = null;
	private static Chief possessed = null;
	private static boolean possessing = false;
	private static net.minecraft.client.multiplayer.ClientLevel lastLevel = null;
	/** Why nothing is marked (or what is): shown by /pz sven. */
	private static String status = "not looked yet";

	private SvenChief() {
	}

	public static void register() {
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
				net.parz.Debug.tick("sven chief", SvenChief::tick));
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath("parz", "sven_chief"),
				net.parz.Debug.hud("sven chief", SvenChief::render));
	}

	private static boolean enabled() {
		return ParzConfigDefinition.SVEN_CHIEF.isEnabled() && SkyBlockDetector.featuresActive();
	}

	private static void reset() {
		CHIEFS.clear();
		CHIEF_TAGS.clear();
		bossTag = null;
		bossOwned = false;
		boss = null;
		target = null;
		possessed = null;
		possessing = false;
	}

	// ---- reading the world ---------------------------------------------------------------------

	private static String name(Entity entity) {
		return entity.getName().getString();
	}

	/**
	 * Your names in lower case: the account name (what Hypixel writes next to your boss, also when a mod or a nick shows
	 * another name on your screen), the name of your profile and the name your player has in the game right now.
	 */
	private static Set<String> ownNames(Minecraft client) {
		Set<String> names = new HashSet<>();
		if (client.getUser() != null) {
			addName(names, client.getUser().getName());
		}
		if (client.player != null) {
			addName(names, client.player.getGameProfile().name());
			addName(names, client.player.getName().getString());
		}
		return names;
	}

	private static void addName(Set<String> names, String name) {
		if (name != null) {
			String clean = name.replaceAll("§.", "").trim().toLowerCase(Locale.ROOT);
			if (clean.length() >= 3 && clean.matches("[a-z0-9_]+")) {
				names.add(clean);
			}
		}
	}

	/** True if the text has one of the names in it as a whole word ("Spawned by: Name", "Name's SLAYER BOSS"). */
	private static boolean hasName(String text, Set<String> names) {
		String lower = text.replaceAll("§.", "").toLowerCase(Locale.ROOT);
		for (String name : names) {
			int from = 0;
			while (true) {
				int index = lower.indexOf(name, from);
				if (index < 0) {
					break;
				}
				int after = index + name.length();
				boolean start = index == 0 || !isNameChar(lower.charAt(index - 1));
				boolean end = after >= lower.length() || !isNameChar(lower.charAt(after));
				if (start && end) {
					return true;
				}
				from = index + 1;
			}
		}
		return false;
	}

	private static boolean isNameChar(char c) {
		return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
	}

	/** True if this name tag or a named armor stand right next to it (above or below) has your name in it. */
	private static boolean isOwnedByPlayer(Minecraft client, ArmorStand stand, Set<String> names) {
		if (names.isEmpty()) {
			return false;
		}
		if (hasName(name(stand), names)) {
			return true;
		}
		AABB near = stand.getBoundingBox().inflate(0.6D, 3.0D, 0.6D);
		for (ArmorStand other : client.level.getEntitiesOfClass(ArmorStand.class, near, a -> a != stand && a.hasCustomName())) {
			if (hasName(name(other), names)) {
				return true;
			}
		}
		return false;
	}

	/** The wolf that is the boss: the closest living wolf at the name tag (the one that came into the world at the same time). */
	private static LivingEntity findBoss(Minecraft client, ArmorStand tag) {
		AABB box = tag.getBoundingBox().inflate(0, 1.5D, 0);
		LivingEntity best = null;
		double bestDistance = Double.MAX_VALUE;
		int bestAge = Integer.MAX_VALUE;
		for (LivingEntity wolf : client.level.getEntitiesOfClass(LivingEntity.class, box,
				e -> e.getType() == EntityTypes.WOLF && e.isAlive() && !e.isBaby())) {
			double distance = wolf.distanceToSqr(tag);
			int age = Math.abs(wolf.tickCount - tag.tickCount);
			if (distance < bestDistance - 1.0E-6 || (Math.abs(distance - bestDistance) <= 1.0E-6 && age < bestAge)) {
				best = wolf;
				bestDistance = distance;
				bestAge = age;
			}
		}
		return best;
	}

	/** The body of a chief: the nearest living mob at its name tag that is not the boss and not a chief already. */
	private static Entity findBody(Minecraft client, ArmorStand nameTag) {
		AABB box = nameTag.getBoundingBox().inflate(0D, 1.5D, 0D);
		Entity best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Mob mob : client.level.getEntitiesOfClass(Mob.class, box,
				e -> e.isAlive() && e != boss && !CHIEFS.containsKey(e.getId()))) {
			double distance = mob.distanceToSqr(nameTag);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = mob;
			}
		}
		return best;
	}

	/** The sidebar says: Slayer Quest, Sven Packmaster V, (Slay the boss!). */
	private static void readSidebar(Minecraft client) {
		boolean tierV = false;
		boolean spawned = false;
		for (String line : DungeonInfo.sidebar(client)) {
			String text = line.trim();
			if (QUEST_TIER_V.matcher(text).find()) {
				tierV = true;
			} else if (text.contains("Slay the boss")) {
				spawned = true;
			}
		}
		questV = tierV;
		bossSpawned = spawned;
	}

	private static void tick(Minecraft client) {
		if (client.level != lastLevel) {
			lastLevel = client.level;
			reset();
			questV = false;
			bossSpawned = false;
		}
		if (client.level == null || client.player == null || !enabled()) {
			reset();
			status = "off (setting, key or not on SkyBlock)";
			return;
		}
		tick++;
		if (tick % SIDEBAR_EVERY_TICKS == 0) {
			readSidebar(client);
		}
		if (!questV) {
			reset();
			status = "no 'Sven Packmaster V' quest in the sidebar";
			return;
		}
		if (tick % SCAN_EVERY_TICKS == 0) {
			scan(client);
		}
		if (bossTag != null && (bossTag.isRemoved() || !bossTag.isAlive())) {
			bossTag = null;
			bossOwned = false;
			boss = null;
			CHIEFS.clear();
			CHIEF_TAGS.clear();
		}
		if (boss != null && (boss.isRemoved() || !boss.isAlive())) {
			boss = null;
		}
		if (boss == null) {
			target = null;
			possessed = null;
			possessing = false;
			status = bossTag == null ? "waiting for your boss (no 'Sven Packmaster' name tag with your name next to it)"
					: "boss name tag found but no wolf under it";
			return;
		}

		boolean hidden = boss.isInvisible();
		if (hidden != possessing) {
			possessing = hidden;
			possessed = null;
		}
		CHIEFS.values().removeIf(Chief::isGone);
		for (Chief chief : CHIEFS.values()) {
			chief.tick(possessing);
		}
		if (!possessing) {
			target = boss;
			status = "boss visible: marked the boss (" + (bossOwned ? "yours" : "the only one around, your name not seen next to it") + ")";
			return;
		}
		creditChiefNearBoss();
		possessed = selectPossessed();
		target = possessed != null ? possessed.entity : null;
		String whose = bossOwned ? "your boss" : "the only boss around, your name not seen next to it";
		status = possessed != null ? "(" + whose + ") marked the " + possessed.type + " chief (evidence " + String.format(Locale.ROOT, "%.1f", possessed.evidence) + ")"
				: "the boss hides in a chief but none is sure yet (chiefs known: " + CHIEFS.size() + ")";
	}

	/** Every few ticks: finds your boss (name tag + wolf) and the chiefs around it. */
	private static void scan(Minecraft client) {
		AABB around = client.player.getBoundingBox().inflate(SEARCH_RADIUS);
		List<ArmorStand> stands = client.level.getEntitiesOfClass(ArmorStand.class, around, ArmorStand::hasCustomName);
		Set<String> names = ownNames(client);

		// your boss: the name tag with your name next to it. Until that is seen (the line with the name can come a moment
		// later) the only boss around counts; with several bosses around and none of them yours nothing is marked. A boss
		// that is only "the only one around" is checked again on every scan, so yours replaces it as soon as it is known.
		if (bossTag == null || boss == null || !bossOwned) {
			ArmorStand owned = null;
			ArmorStand only = null;
			int bosses = 0;
			for (ArmorStand stand : stands) {
				if (!BOSS_TAG.matcher(name(stand)).find()) {
					continue;
				}
				bosses++;
				only = stand;
				if (isOwnedByPlayer(client, stand, names)
						&& (owned == null || stand.distanceToSqr(client.player) < owned.distanceToSqr(client.player))) {
					owned = stand;
				}
			}
			// (the only boss around counts only while the sidebar says your boss is out, not one of someone else before yours)
			ArmorStand found = owned != null ? owned : bosses == 1 && bossSpawned ? only : null;
			if (found == null) {
				if (bossTag != null) {
					// several bosses around and none is known to be yours: better nothing than the wrong one
					CHIEFS.values().forEach(chief -> chief.evidence = 0D);
					possessed = null;
				}
				bossTag = null;
				boss = null;
			} else {
				if (found != bossTag) {
					CHIEFS.values().forEach(chief -> chief.evidence = 0D); // another boss than before: no old evidence
					possessed = null;
					bossTag = found;
					boss = null;
				}
				if (boss == null) {
					boss = findBoss(client, found);
				}
			}
			bossOwned = owned != null && owned == bossTag;
		}

		// the chiefs: every one nearby is tracked (also those of other players); only the one under your boss's name tag
		// gets evidence, so another fight next to you does not count
		for (ArmorStand tag : stands) {
			if (CHIEF_TAGS.contains(tag.getId())) {
				continue;
			}
			ChiefType type = ChiefType.fromName(name(tag));
			if (type == null) {
				continue;
			}
			Entity body = findBody(client, tag);
			if (body != null) {
				CHIEF_TAGS.add(tag.getId());
				CHIEFS.put(body.getId(), new Chief(body, type));
			}
		}
	}

	/** While the boss is in a chief its name tag floats above that chief: the nearest one (sideways) gets evidence every tick. */
	private static void creditChiefNearBoss() {
		Vec3 anchor = bossTag != null ? bossTag.position() : boss.position();
		Chief closest = null;
		double best = PROXIMITY_RADIUS_SQR;
		for (Chief chief : CHIEFS.values()) {
			if (chief.isStunned()) {
				continue;
			}
			Vec3 position = chief.entity.position();
			double dx = position.x - anchor.x;
			double dz = position.z - anchor.z;
			double distanceSqr = dx * dx + dz * dz;
			if (distanceSqr <= best) {
				best = distanceSqr;
				closest = chief;
			}
		}
		if (closest != null) {
			closest.evidence += PROXIMITY_EVIDENCE;
		}
	}

	private static Chief selectPossessed() {
		if (possessed != null && (possessed.isGone() || possessed.isStunned())) {
			possessed = null;
		}
		Chief best = null;
		double bestScore = MIN_EVIDENCE;
		for (Chief chief : CHIEFS.values()) {
			if (!chief.isStunned() && chief.evidence > bestScore) {
				best = chief;
				bestScore = chief.evidence;
			}
		}
		if (best == null) {
			return possessed;
		}
		if (possessed != null && possessed != best && bestScore < possessed.evidence + SWITCH_MARGIN) {
			return possessed;
		}
		return best;
	}

	/** The SOUL particles that show up on a chief while the boss is in one: more evidence (called for every particle packet). */
	public static void onParticles(ClientboundLevelParticlesPacket packet) {
		if (!possessing || !Minecraft.getInstance().isSameThread()) {
			return;
		}
		// the packet has other method names in Minecraft 26.2 (getX) and 26.3 (x, a record), so it is read by name
		if (!(read(packet, "getParticle", "particle") instanceof ParticleOptions options) || options.getType() != ParticleTypes.SOUL) {
			return;
		}
		if ((int) number(packet, "getCount", "count") != 2) {
			return;
		}
		double x = number(packet, "getX", "x");
		double y = number(packet, "getY", "y");
		double z = number(packet, "getZ", "z");
		if (bossTag == null) {
			return;
		}
		// the particles of your boss come up at the chief it is in, under its name tag: those of another fight do not count
		double tx = bossTag.getX() - x;
		double tz = bossTag.getZ() - z;
		if (tx * tx + tz * tz > SOUL_NEAR_TAG_SQR) {
			return;
		}
		Chief closest = null;
		double best = SOUL_PARTICLE_RADIUS_SQR;
		for (Chief chief : CHIEFS.values()) {
			if (chief.isStunned()) {
				continue;
			}
			Vec3 position = chief.entity.position();
			double dx = position.x - x;
			double dy = position.y + 0.5D - y;
			double dz = position.z - z;
			double distance = dx * dx + dy * dy + dz * dz;
			if (distance <= best) {
				best = distance;
				closest = chief;
			}
		}
		if (closest != null) {
			closest.evidence += SOUL_PARTICLE_EVIDENCE;
		}
	}

	private static Object read(Object target, String... names) {
		for (String name : names) {
			try {
				return target.getClass().getMethod(name).invoke(target);
			} catch (ReflectiveOperationException ignored) {
				// try the next name
			}
		}
		return null;
	}

	private static double number(Object target, String... names) {
		return read(target, names) instanceof Number n ? n.doubleValue() : Double.NaN;
	}

	// ---- drawing -------------------------------------------------------------------------------

	private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		Entity marked = target;
		if (marked == null || client.level == null || client.player == null || !enabled() || marked.level() != client.level) {
			return;
		}
		Camera camera = client.gameRenderer.mainCamera();
		cameraPos = camera.position();
		camera.getViewRotationProjectionMatrix(VIEW_PROJECTION);
		screenW = client.getWindow().getGuiScaledWidth();
		screenH = client.getWindow().getGuiScaledHeight();

		float partial = deltaTracker.getGameTimeDeltaPartialTick(false);
		double x = Mth.lerp(partial, marked.xo, marked.getX());
		double y = Mth.lerp(partial, marked.yo, marked.getY());
		double z = Mth.lerp(partial, marked.zo, marked.getZ());
		double halfWidth = marked.getBbWidth() / 2.0;
		double height = marked.getBbHeight();

		// the box: the screen rectangle around the eight corners of the body
		double minX = Double.MAX_VALUE;
		double minY = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE;
		double maxY = -Double.MAX_VALUE;
		int seen = 0;
		for (int i = 0; i < 8; i++) {
			double[] p = project(x + ((i & 1) == 0 ? -halfWidth : halfWidth), y + ((i & 2) == 0 ? 0 : height),
					z + ((i & 4) == 0 ? -halfWidth : halfWidth));
			if (p == null) {
				continue;
			}
			seen++;
			minX = Math.min(minX, p[0]);
			minY = Math.min(minY, p[1]);
			maxX = Math.max(maxX, p[0]);
			maxY = Math.max(maxY, p[1]);
		}
		double[] centre = project(x, y + height / 2.0, z);
		if (centre == null) {
			return; // behind you
		}
		// the line from the middle of the screen (where you aim) to the target
		line(graphics, screenW / 2, screenH / 2, (int) Math.round(centre[0]), (int) Math.round(centre[1]));
		if (seen == 8) {
			int x1 = (int) Math.floor(minX);
			int y1 = (int) Math.floor(minY);
			int x2 = (int) Math.ceil(maxX);
			int y2 = (int) Math.ceil(maxY);
			graphics.fill(x1, y1, x2, y2, BOX_FILL);
			graphics.outline(x1 - 1, y1 - 1, x2 - x1 + 2, y2 - y1 + 2, BOX_COLOR);
		}
	}

	/** A line of small squares (2 px thick). */
	private static void line(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2) {
		double length = Math.hypot(x2 - x1, y2 - y1);
		int steps = (int) Math.max(1, Math.min(1500, Math.ceil(length / 1.5)));
		for (int i = 0; i <= steps; i++) {
			double t = i / (double) steps;
			int px = (int) Math.round(x1 + (x2 - x1) * t);
			int py = (int) Math.round(y1 + (y2 - y1) * t);
			graphics.fill(px - 1, py - 1, px + 1, py + 1, LINE_COLOR);
		}
	}

	/** A point of the world on the screen {x, y}, or null if it is behind you. */
	private static double[] project(double x, double y, double z) {
		CLIP.set((float) (x - cameraPos.x), (float) (y - cameraPos.y), (float) (z - cameraPos.z), 1f);
		VIEW_PROJECTION.transform(CLIP);
		if (CLIP.w <= 0.05f) {
			return null;
		}
		double ndcX = CLIP.x / CLIP.w;
		double ndcY = CLIP.y / CLIP.w;
		return new double[]{(ndcX * 0.5 + 0.5) * screenW, (0.5 - ndcY * 0.5) * screenH};
	}

	// ---- /pz sven ------------------------------------------------------------------------------

	/** Lines for /pz sven: the state and every named armor stand and mob around you, to see what the game really has. */
	public static List<String> dump(Minecraft client) {
		List<String> lines = new ArrayList<>();
		lines.add("setting on: " + ParzConfigDefinition.SVEN_CHIEF.isEnabled() + ", Parz features active: " + SkyBlockDetector.featuresActive());
		lines.add("solver: " + status);
		lines.add("sidebar: quest tier V = " + questV + ", 'Slay the boss!' = " + bossSpawned);
		lines.add("your names: " + ownNames(client) + ", boss is yours: " + bossOwned);
		lines.add("boss tag: " + (bossTag == null ? "none" : "[" + name(bossTag) + "]") + ", boss wolf: "
				+ (boss == null ? "none" : "found" + (boss.isInvisible() ? " (invisible = hidden in a chief)" : " (visible)")));
		for (Chief chief : CHIEFS.values()) {
			lines.add(String.format(Locale.ROOT, "chief %s: evidence %.1f%s at %.1f %.1f %.1f", chief.type, chief.evidence,
					chief.isStunned() ? " (stunned)" : "", chief.entity.getX(), chief.entity.getY(), chief.entity.getZ()));
		}
		if (client.level == null || client.player == null) {
			return lines;
		}
		AABB around = client.player.getBoundingBox().inflate(40);
		lines.add("named armor stands within 40 blocks (name | blocks away | x y z):");
		for (ArmorStand stand : client.level.getEntitiesOfClass(ArmorStand.class, around, ArmorStand::hasCustomName)) {
			lines.add(String.format(Locale.ROOT, "  [%s] %.1f | %.1f %.1f %.1f%s", stand.getName().getString(), stand.distanceTo(client.player),
					stand.getX(), stand.getY(), stand.getZ(), stand.isInvisible() ? " (invisible)" : ""));
		}
		lines.add("living things within 40 blocks (type | name | health | blocks away | x y z):");
		for (LivingEntity entity : client.level.getEntitiesOfClass(LivingEntity.class, around,
				e -> !(e instanceof ArmorStand) && !(e instanceof Player) && e.isAlive())) {
			lines.add(String.format(Locale.ROOT, "  %s | [%s] | %.0f | %.1f | %.1f %.1f %.1f%s",
					net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath(),
					entity.getName().getString(), entity.getHealth(), entity.distanceTo(client.player), entity.getX(), entity.getY(), entity.getZ(),
					entity.isInvisible() ? " (invisible)" : ""));
		}
		return lines;
	}
}
