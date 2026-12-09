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
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 */
public final class SvenChief {
	private static final double PROXIMITY_RADIUS_SQR = 1.5D * 1.5D;
	private static final double PROXIMITY_EVIDENCE = 1.5D; // per tick
	private static final double SOUL_PARTICLE_RADIUS_SQR = 2.0D * 2.0D;
	private static final double SOUL_PARTICLE_EVIDENCE = 4D;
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
		final ArmorStand tag;
		double evidence;

		Chief(Entity entity, ChiefType type, ArmorStand tag) {
			this.entity = entity;
			this.type = type;
			this.tag = tag;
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
		bossTag = null;
		boss = null;
		target = null;
		possessed = null;
		possessing = false;
	}

	// ---- reading the world ---------------------------------------------------------------------

	private static String name(Entity entity) {
		return entity.getName().getString();
	}

	/** True if a named armor stand right next to this one has your name in it ("Spawned by: ..."). */
	private static boolean isOwnedByPlayer(Minecraft client, ArmorStand stand) {
		String playerName = client.player.getName().getString();
		AABB near = stand.getBoundingBox().inflate(0.1D, 1.5D, 0.1D);
		for (ArmorStand other : client.level.getEntitiesOfClass(ArmorStand.class, near, a -> a != stand && a.hasCustomName())) {
			if (name(other).contains(playerName)) {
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

	private static boolean hasChief(ChiefType type) {
		for (Chief chief : CHIEFS.values()) {
			if (chief.type == type) {
				return true;
			}
		}
		return false;
	}

	/** The sidebar says: Slayer Quest, Sven Packmaster V, (Slay the boss!). */
	private static void readSidebar(Minecraft client) {
		boolean tierV = false;
		boolean spawned = false;
		for (String line : DungeonInfo.sidebar(client)) {
			String text = line.trim();
			if (QUEST_TIER_V.matcher(text).find()) {
				tierV = true;
			} else if (text.equals("Slay the boss!")) {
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
			boss = null;
			CHIEFS.clear();
		}
		if (boss != null && (boss.isRemoved() || !boss.isAlive())) {
			boss = null;
		}
		if (boss == null) {
			target = null;
			possessed = null;
			possessing = false;
			status = bossTag == null ? "waiting for the boss (no name tag with 'Sven Packmaster' yet)"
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
			status = "boss visible: marked the boss";
			return;
		}
		creditChiefNearBoss();
		possessed = selectPossessed();
		target = possessed != null ? possessed.entity : null;
		status = possessed != null ? "marked the " + possessed.type + " chief (evidence " + String.format(Locale.ROOT, "%.1f", possessed.evidence) + ")"
				: "the boss hides in a chief but none is sure yet (chiefs known: " + CHIEFS.size() + ")";
	}

	/** Every few ticks: finds your boss (name tag + wolf) and the chiefs of your fight. */
	private static void scan(Minecraft client) {
		AABB around = client.player.getBoundingBox().inflate(SEARCH_RADIUS);
		List<ArmorStand> stands = client.level.getEntitiesOfClass(ArmorStand.class, around, ArmorStand::hasCustomName);

		if (bossTag == null || boss == null) {
			ArmorStand found = null;
			ArmorStand fallback = null;
			for (ArmorStand stand : stands) {
				if (!BOSS_TAG.matcher(name(stand)).find()) {
					continue;
				}
				if (isOwnedByPlayer(client, stand)) {
					found = stand;
					break;
				}
				if (fallback == null || stand.distanceToSqr(client.player) < fallback.distanceToSqr(client.player)) {
					fallback = stand;
				}
			}
			if (found == null) {
				found = fallback; // the name tag does not carry your name (a different layout): the nearest boss tag
			}
			if (found != null) {
				bossTag = found;
				boss = findBoss(client, found);
			}
		}

		// the chiefs: one per type and fight; the ones with your name next to them, or all of them if none has
		List<ArmorStand> chiefTags = new ArrayList<>();
		boolean anyOwned = false;
		for (ArmorStand stand : stands) {
			ChiefType type = ChiefType.fromName(name(stand));
			if (type == null || hasChief(type)) {
				continue;
			}
			chiefTags.add(stand);
			anyOwned |= isOwnedByPlayer(client, stand);
		}
		for (ArmorStand tag : chiefTags) {
			if (anyOwned && !isOwnedByPlayer(client, tag)) {
				continue;
			}
			ChiefType type = ChiefType.fromName(name(tag));
			if (type == null || hasChief(type)) {
				continue;
			}
			Entity body = findBody(client, tag);
			if (body != null) {
				CHIEFS.put(body.getId(), new Chief(body, type, tag));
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

	/** Letters and digits stay, every other character (the icons in front of a name) is written as its code, e.g. \\uE001. */
	private static String escape(String text) {
		StringBuilder sb = new StringBuilder();
		text.codePoints().forEach(c -> {
			if (c < 128 || Character.isLetterOrDigit(c)) {
				sb.appendCodePoint(c);
			} else {
				sb.append(String.format("\\u%04X", c));
			}
		});
		return sb.toString();
	}

	/** Lines for /pz sven: the state and every named armor stand and mob around you, to see what the game really has. */
	public static List<String> dump(Minecraft client) {
		List<String> lines = new ArrayList<>();
		lines.add("setting on: " + ParzConfigDefinition.SVEN_CHIEF.isEnabled() + ", Parz features active: " + SkyBlockDetector.featuresActive());
		lines.add("solver: " + status);
		lines.add("sidebar: quest tier V = " + questV + ", 'Slay the boss!' = " + bossSpawned);
		lines.add("boss tag: " + (bossTag == null ? "none" : "[" + escape(name(bossTag)) + "]") + ", boss wolf: "
				+ (boss == null ? "none" : "found" + (boss.isInvisible() ? " (invisible = hidden in a chief)" : " (visible)")));
		for (Chief chief : CHIEFS.values()) {
			lines.add(String.format(Locale.ROOT, "chief %s: evidence %.1f%s at %.1f %.1f %.1f, name tag: [%s]", chief.type, chief.evidence,
					chief.isStunned() ? " (stunned)" : "", chief.entity.getX(), chief.entity.getY(), chief.entity.getZ(), escape(name(chief.tag))));
		}
		if (client.level == null || client.player == null) {
			return lines;
		}
		AABB around = client.player.getBoundingBox().inflate(40);
		lines.add("named armor stands within 40 blocks (name | blocks away | x y z):");
		for (ArmorStand stand : client.level.getEntitiesOfClass(ArmorStand.class, around, ArmorStand::hasCustomName)) {
			lines.add(String.format(Locale.ROOT, "  [%s] %.1f | %.1f %.1f %.1f%s", escape(stand.getName().getString()), stand.distanceTo(client.player),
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
