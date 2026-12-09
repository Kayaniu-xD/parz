package net.parz.slayer;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.parz.config.ParzConfigDefinition;
import net.parz.skyblock.SkyBlockDetector;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Sven Packmaster, tier V: the Alpha Chief solver. In this fight four chiefs stand around the arena (Warrior, Ranger,
 * Howling and Explosive Wolf) and the boss hides in one of them: the boss itself is invisible, only its name tag floats
 * above the chief it has taken over. That chief is the one to hit. The name tag of the boss and the chiefs are read from
 * the armor stands of the world (nothing is sent to the server); the chief whose body is under the name tag of YOUR boss
 * is marked with a box and a line from the middle of the screen, drawn through walls.
 */
public final class SvenChief {
	private static final String BOSS_NAME = "sven packmaster";
	private static final String[] CHIEF_NAMES = {"warrior wolf", "ranger wolf", "howling wolf", "explosive wolf"};
	/** How far (blocks, sideways) the name tag of the boss may be from the body of the chief it sits in. */
	private static final double TAG_RADIUS = 2.0;
	/** A chief that is further from the tag than this is let go; a closer one has to win by SWITCH_MARGIN. */
	private static final double KEEP_RADIUS = 3.0;
	private static final double SWITCH_MARGIN = 0.6;
	/** The name tag and the body of a mob are within this height of each other. */
	private static final double TAG_HEIGHT = 4.0;
	private static final double SEARCH_RADIUS = 48;
	private static final int SCAN_EVERY_TICKS = 2;

	private static final int LINE_COLOR = 0xFF55FF55;
	private static final int BOX_COLOR = 0xFF55FF55;
	private static final int BOX_FILL = 0x2855FF55;

	private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
	private static final Vector4f CLIP = new Vector4f();
	private static Vec3 cameraPos;
	private static int screenW;
	private static int screenH;

	private static int tick = 0;
	private static LivingEntity target = null;
	/** Why nothing is marked (or what is): shown by /pz sven. */
	private static String status = "not looked yet";
	private static net.minecraft.client.multiplayer.ClientLevel lastLevel = null;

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

	// ---- finding the chief ---------------------------------------------------------------------

	private static String name(ArmorStand stand) {
		return stand.getName().getString().toLowerCase(Locale.ROOT);
	}

	private static boolean isChiefName(String name) {
		for (String chief : CHIEF_NAMES) {
			if (name.contains(chief)) {
				return true;
			}
		}
		return false;
	}

	/** True if one of the armor stands is a name tag of yours ("... PlayerName ...") right next to this one. */
	private static boolean isYours(ArmorStand stand, List<ArmorStand> stands, String playerName) {
		AABB near = stand.getBoundingBox().inflate(0.1, 1.5, 0.1);
		for (ArmorStand other : stands) {
			if (other != stand && near.intersects(other.getBoundingBox()) && name(other).contains(playerName)) {
				return true;
			}
		}
		return false;
	}

	private static void tick(Minecraft client) {
		if (client.level != lastLevel) {
			lastLevel = client.level;
			target = null;
		}
		if (client.level == null || client.player == null || !enabled()) {
			target = null;
			return;
		}
		if (++tick % SCAN_EVERY_TICKS != 0) {
			return;
		}
		if (target != null && (!target.isAlive() || target.isRemoved())) {
			target = null;
		}
		String playerName = client.player.getName().getString().toLowerCase(Locale.ROOT);
		AABB around = client.player.getBoundingBox().inflate(SEARCH_RADIUS);
		List<ArmorStand> stands = client.level.getEntitiesOfClass(ArmorStand.class, around, ArmorStand::hasCustomName);

		// the name tag of the boss (Sven Packmaster) and the tags of the chiefs. The ones with your name next to them are
		// yours; if no tag has your name next to it (the name tag looks different than expected) all of them are used
		List<ArmorStand> bossTags = new ArrayList<>();
		List<ArmorStand> chiefTags = new ArrayList<>();
		for (ArmorStand stand : stands) {
			String name = name(stand);
			if (name.contains(BOSS_NAME)) {
				bossTags.add(stand);
			} else if (isChiefName(name)) {
				chiefTags.add(stand);
			}
		}
		List<ArmorStand> ownBoss = new ArrayList<>();
		for (ArmorStand tag : bossTags) {
			if (isYours(tag, stands, playerName)) {
				ownBoss.add(tag);
			}
		}
		List<ArmorStand> ownChiefs = new ArrayList<>();
		for (ArmorStand tag : chiefTags) {
			if (isYours(tag, stands, playerName)) {
				ownChiefs.add(tag);
			}
		}
		if (!ownBoss.isEmpty()) {
			bossTags = ownBoss;
		}
		if (!ownChiefs.isEmpty()) {
			chiefTags = ownChiefs;
		}
		if (bossTags.isEmpty() || chiefTags.isEmpty()) {
			target = null; // no such fight, or the boss is not inside a chief
			status = bossTags.isEmpty() ? "no name tag with 'Sven Packmaster' within " + (int) SEARCH_RADIUS + " blocks"
					: "boss tag found but no chief tag (Warrior/Ranger/Howling/Explosive Wolf)";
			return;
		}
		ArmorStand bossTag = bossTags.getFirst();
		double playerDistance = Double.MAX_VALUE;
		for (ArmorStand tag : bossTags) {
			double d = tag.distanceToSqr(client.player);
			if (d < playerDistance) {
				playerDistance = d;
				bossTag = tag;
			}
		}

		// the bodies of the chiefs
		double bestDistance = Double.MAX_VALUE;
		LivingEntity best = null;
		double targetDistance = Double.MAX_VALUE;
		int bodies = 0;
		for (ArmorStand tag : chiefTags) {
			LivingEntity body = bodyOf(client, tag);
			if (body == null) {
				continue;
			}
			bodies++;
			if (body.getHealth() <= 1.0F) {
				continue; // a stunned chief has no boss in it
			}
			double distance = Math.hypot(body.getX() - bossTag.getX(), body.getZ() - bossTag.getZ());
			if (body == target) {
				targetDistance = distance;
			}
			if (distance < bestDistance) {
				bestDistance = distance;
				best = body;
			}
		}
		if (best == null || bestDistance > TAG_RADIUS) {
			if (target == null || targetDistance > KEEP_RADIUS) {
				target = null;
			}
			status = best == null ? "chief tags: " + chiefTags.size() + ", bodies found: " + bodies + " (none usable)"
					: String.format(Locale.ROOT, "the boss tag is %.1f blocks from the nearest chief (limit %.1f): the boss is not inside a chief", bestDistance, TAG_RADIUS);
			return;
		}
		// keep the chief that is already marked unless another one is clearly closer to the tag
		if (target == null || target == best || targetDistance > KEEP_RADIUS || bestDistance + SWITCH_MARGIN < targetDistance) {
			target = best;
		}
		status = "marked " + target.getName().getString() + " (" + String.format(Locale.ROOT, "%.1f", bestDistance) + " blocks from the boss tag)";
	}

	/** The mob that stands under the name tag of a chief: the nearest living thing that is not a player or an armor stand. */
	private static LivingEntity bodyOf(Minecraft client, ArmorStand tag) {
		AABB box = tag.getBoundingBox().inflate(0.8, TAG_HEIGHT, 0.8);
		LivingEntity nearest = null;
		double nearestDistance = Double.MAX_VALUE;
		for (LivingEntity entity : client.level.getEntitiesOfClass(LivingEntity.class, box,
				e -> !(e instanceof ArmorStand) && !(e instanceof Player) && e.isAlive())) {
			double distance = Math.hypot(entity.getX() - tag.getX(), entity.getZ() - tag.getZ());
			if (distance < nearestDistance) {
				nearestDistance = distance;
				nearest = entity;
			}
		}
		return nearest;
	}

	// ---- drawing -------------------------------------------------------------------------------

	private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		LivingEntity chief = target;
		if (chief == null || client.level == null || client.player == null || !enabled() || chief.level() != client.level) {
			return;
		}
		Camera camera = client.gameRenderer.mainCamera();
		cameraPos = camera.position();
		camera.getViewRotationProjectionMatrix(VIEW_PROJECTION);
		screenW = client.getWindow().getGuiScaledWidth();
		screenH = client.getWindow().getGuiScaledHeight();

		float partial = deltaTracker.getGameTimeDeltaPartialTick(false);
		double x = Mth.lerp(partial, chief.xo, chief.getX());
		double y = Mth.lerp(partial, chief.yo, chief.getY());
		double z = Mth.lerp(partial, chief.zo, chief.getZ());
		double halfWidth = chief.getBbWidth() / 2.0;
		double height = chief.getBbHeight();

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
		// the line from the middle of the screen (where you aim) to the chief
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

	/** Lines for /pz sven: the state and every named armor stand and mob around you, to see what the game really has. */
	public static List<String> dump(Minecraft client) {
		List<String> lines = new ArrayList<>();
		lines.add("setting on: " + ParzConfigDefinition.SVEN_CHIEF.isEnabled() + ", Parz features active: " + SkyBlockDetector.featuresActive());
		lines.add("solver: " + status);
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
			lines.add(String.format(Locale.ROOT, "  %s | [%s] | %.0f | %.1f | %.1f %.1f %.1f%s", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath(),
					entity.getName().getString(), entity.getHealth(), entity.distanceTo(client.player), entity.getX(), entity.getY(), entity.getZ(),
					entity.isInvisible() ? " (invisible)" : ""));
		}
		return lines;
	}
}
