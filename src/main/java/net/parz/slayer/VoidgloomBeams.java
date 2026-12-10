package net.parz.slayer;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.parz.config.ParzConfigDefinition;
import net.parz.skyblock.SkyBlockDetector;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Voidgloom Seraph (tier IV): the beams of "Broken Heart Radiation" as clean lines.
 *
 * <p>What the phase is (Hypixel SkyBlock wiki): the boss sits still and casts 12 beams, 4 groups of 3 beams that are
 * 20 blocks long and stacked 1 block on top of each other, the groups at 90° to each other. They start pointing to the
 * four directions of the compass and turn clockwise, a bit less than three quarters of a turn in 6 seconds (about
 * 2.25° per tick). They are made of particles (lines of dust and bubbles).
 *
 * <p>How it is found: every particle 3 to 24 blocks around the boss is looked at, whatever particle it is. Its direction
 * from the boss is taken modulo 90°, so the four groups fall on the same angle: the beams are a sharp peak there, all the
 * other particles around the boss are spread over all angles. From the particles of the peak come the angle, how fast
 * it turns (so the line keeps up with the beam) and the heights of the stacked beams. The beams are drawn as straight
 * lines (also through walls) and the particles on them are not shown. Nothing is sent to the server.
 */
public final class VoidgloomBeams {
	private static final String BOSS_NAME = "Voidgloom Seraph";
	private static final double SEARCH_RADIUS = 32;
	private static final double BEAM_LENGTH = 20;
	/** Particles between these distances (sideways) from the boss are looked at to find the beams. */
	private static final double DETECT_MIN = 3;
	private static final double DETECT_MAX = 24;
	/** Particles on a beam are hidden from this distance on (closer the boss's own particles are left alone). */
	private static final double HIDE_MIN = 1;
	private static final double MAX_HEIGHT = 6;
	private static final int WINDOW_TICKS = 3;
	private static final double QUARTER = Math.PI / 2;
	private static final int FOLD_BINS = 90; // 1 degree each, over the 90 degrees between two groups
	private static final int SMOOTH = 3; // bins on each side
	private static final int MIN_PEAK = 20; // particles in the peak
	private static final double PEAK_RATIO = 3.0; // the peak against an even spread
	private static final double MATCH = Math.toRadians(6);
	/** Ticks a phase is kept (and turned on) without new particles, so the lines do not flicker. */
	private static final int HOLD_TICKS = 6;
	private static final int MAX_SAMPLES = 8000;

	private record Sample(int tick, int boss, double angle, double distance, double y) {
	}

	/** The beams of one boss: the angle of one group (the others are 90°, 180°, 270° further), how fast it turns, the heights. */
	private static final class Phase {
		double angle;
		double speed; // radians per tick, positive = clockwise seen from above
		double lastMeasured;
		double[] heights = new double[0];
		int lastSeen = -1000;
		boolean found;
		double peakRatio;
		int peakCount;
	}

	private static final ArrayDeque<Sample> SAMPLES = new ArrayDeque<>();
	private static final List<Vec3> BOSSES = new ArrayList<>();
	private static final List<Phase> PHASES = new ArrayList<>();
	private static int tick = 0;

	/** For /pz beams: which particles were seen 3+ blocks around the boss (type -> count) since it was last asked. */
	private static final Map<String, Integer> SEEN = new HashMap<>();
	/** For /pz beams: the colors of the dust particles around the boss (#RRGGBB -> count). */
	private static final Map<String, Integer> DUST_COLORS = new HashMap<>();
	private static int hidden = 0;
	private static int phasesSeen = 0;

	private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
	private static Vec3 cameraPos;
	private static int screenW;
	private static int screenH;

	private VoidgloomBeams() {
	}

	public static void register() {
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
				net.parz.Debug.tick("voidgloom beams", VoidgloomBeams::tick));
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath("parz", "voidgloom_beams"),
				net.parz.Debug.hud("voidgloom beams", VoidgloomBeams::render));
	}

	private static boolean enabled() {
		return ParzConfigDefinition.VOIDGLOOM_BEAMS.isEnabled() && SkyBlockDetector.featuresActive();
	}

	private static void clear() {
		SAMPLES.clear();
		BOSSES.clear();
		PHASES.clear();
	}

	// ---- finding the boss and the beams ----------------------------------------------------------

	private static void tick(Minecraft client) {
		if (client.level == null || client.player == null || !enabled()) {
			clear();
			return;
		}
		tick++;
		if (tick % 5 == 0) {
			findBosses(client);
		}
		while (!SAMPLES.isEmpty() && SAMPLES.peekFirst().tick() < tick - WINDOW_TICKS) {
			SAMPLES.pollFirst();
		}
		for (int b = 0; b < BOSSES.size(); b++) {
			update(b, PHASES.get(b));
		}
	}

	/** The Voidgloom Seraphs around you: the enderman under each "Voidgloom Seraph" name tag. */
	private static void findBosses(Minecraft client) {
		List<Vec3> found = new ArrayList<>();
		AABB around = client.player.getBoundingBox().inflate(SEARCH_RADIUS);
		for (ArmorStand tag : client.level.getEntitiesOfClass(ArmorStand.class, around,
				stand -> stand.hasCustomName() && stand.getName().getString().contains(BOSS_NAME))) {
			LivingEntity body = null;
			double best = Double.MAX_VALUE;
			for (LivingEntity enderman : client.level.getEntitiesOfClass(LivingEntity.class, tag.getBoundingBox().inflate(0.6, 4.5, 0.6),
					e -> e.getType() == EntityTypes.ENDERMAN && e.isAlive())) {
				double distance = enderman.distanceToSqr(tag);
				if (distance < best) {
					best = distance;
					body = enderman;
				}
			}
			Vec3 at = body != null ? body.position() : tag.position().add(0, -3, 0);
			boolean known = false;
			for (Vec3 other : found) {
				known |= other.distanceToSqr(at) < 1;
			}
			if (!known && found.size() < 6) {
				found.add(at);
			}
		}
		if (found.size() != BOSSES.size()) {
			SAMPLES.clear(); // the boss numbers of the samples would point to other bosses
			PHASES.clear();
			for (int i = 0; i < found.size(); i++) {
				PHASES.add(new Phase());
			}
		}
		BOSSES.clear();
		BOSSES.addAll(found);
	}

	/** The direction modulo 90° (0 .. 90° in radians): the four groups of beams fall on the same value. */
	private static double fold(double angle) {
		double f = angle % QUARTER;
		return f < 0 ? f + QUARTER : f;
	}

	/** The difference of two folded angles (-45° .. 45°). */
	private static double foldedDiff(double a, double b) {
		double d = fold(a) - fold(b);
		if (d > QUARTER / 2) {
			d -= QUARTER;
		} else if (d < -QUARTER / 2) {
			d += QUARTER;
		}
		return d;
	}

	/** Looks for the beams of one boss in the newest particles and follows them. */
	private static void update(int boss, Phase phase) {
		double[] bins = new double[FOLD_BINS];
		int total = 0;
		for (Sample sample : SAMPLES) {
			if (sample.boss() != boss || sample.distance() < DETECT_MIN) {
				continue;
			}
			int bin = (int) (fold(sample.angle()) / QUARTER * FOLD_BINS);
			bins[Math.max(0, Math.min(FOLD_BINS - 1, bin))]++;
			total++;
		}
		phase.found = false;
		if (total >= MIN_PEAK) {
			// the peak: the most particles within +-SMOOTH bins
			int best = 0;
			double bestSum = -1;
			for (int i = 0; i < FOLD_BINS; i++) {
				double sum = 0;
				for (int k = -SMOOTH; k <= SMOOTH; k++) {
					sum += bins[(i + k + FOLD_BINS) % FOLD_BINS];
				}
				if (sum > bestSum) {
					bestSum = sum;
					best = i;
				}
			}
			double even = total * (2.0 * SMOOTH + 1) / FOLD_BINS;
			phase.peakRatio = bestSum / Math.max(1e-6, even);
			phase.peakCount = (int) bestSum;
			if (bestSum >= MIN_PEAK && phase.peakRatio >= PEAK_RATIO) {
				double center = (best + 0.5) / FOLD_BINS * QUARTER;
				refine(boss, phase, center);
			}
		}
		if (!phase.found && tick - phase.lastSeen <= HOLD_TICKS) {
			phase.angle += phase.speed; // no new particles this tick: the beams keep turning
		}
	}

	/** The exact angle (newer particles count more), how fast it turns and the heights, from the particles of the peak. */
	private static void refine(int boss, Phase phase, double center) {
		double sin = 0;
		double cos = 0;
		List<Double> ys = new ArrayList<>();
		for (Sample sample : SAMPLES) {
			if (sample.boss() != boss || sample.distance() < DETECT_MIN || Math.abs(foldedDiff(sample.angle(), center)) > MATCH) {
				continue;
			}
			double weight = 1 + (sample.tick() - (tick - WINDOW_TICKS));
			double a4 = fold(sample.angle()) * 4; // a full turn for 90 degrees: the mean works across 0/90
			sin += Math.sin(a4) * weight;
			cos += Math.cos(a4) * weight;
			ys.add(sample.y());
		}
		if (ys.size() < MIN_PEAK / 2) {
			return;
		}
		double measured = fold(Math.atan2(sin, cos) / 4);
		// the weighted particles are about one tick old: the beams have turned a bit further since
		boolean wasOn = tick - phase.lastSeen <= HOLD_TICKS;
		if (wasOn) {
			// how far the measured angle moved since the last measurement, per tick
			double perTick = foldedDiff(measured, phase.lastMeasured) / Math.max(1, tick - phase.lastSeen);
			perTick = Math.max(Math.toRadians(-6), Math.min(Math.toRadians(6), perTick));
			phase.speed = phase.speed * 0.7 + perTick * 0.3;
		} else {
			phase.speed = 0;
			phasesSeen++;
		}
		phase.lastMeasured = measured;
		phase.angle = measured + phase.speed;
		phase.heights = heights(ys);
		phase.lastSeen = tick;
		phase.found = true;
	}

	/** Up to three heights the particles of the beams are at (the beams are stacked 1 block on top of each other). */
	private static double[] heights(List<Double> ys) {
		double[] values = ys.stream().mapToDouble(Double::doubleValue).sorted().toArray();
		double low = values[0];
		double high = values[values.length - 1];
		if (high - low < 0.8) {
			return new double[]{Arrays.stream(values).average().orElse(low)};
		}
		// three groups: k-means from the lowest, the middle and the highest
		double[] centers = {low, values[values.length / 2], high};
		for (int round = 0; round < 8; round++) {
			double[] sum = new double[3];
			int[] count = new int[3];
			for (double y : values) {
				int nearest = 0;
				for (int c = 1; c < 3; c++) {
					if (Math.abs(y - centers[c]) < Math.abs(y - centers[nearest])) {
						nearest = c;
					}
				}
				sum[nearest] += y;
				count[nearest]++;
			}
			for (int c = 0; c < 3; c++) {
				if (count[c] > 0) {
					centers[c] = sum[c] / count[c];
				}
			}
		}
		List<Double> result = new ArrayList<>();
		Arrays.sort(centers);
		for (double c : centers) {
			if (result.isEmpty() || c - result.getLast() >= 0.5) {
				result.add(c);
			}
		}
		return result.stream().mapToDouble(Double::doubleValue).toArray();
	}

	/** True while the beams of this boss are on (found now or a moment ago). */
	private static boolean on(Phase phase) {
		return tick - phase.lastSeen <= HOLD_TICKS && phase.heights.length > 0;
	}

	/**
	 * Every particle packet (on the game thread): remembered if it is around a Voidgloom Seraph. Returns true if it lies
	 * on a beam that is drawn as a line (then it is not shown).
	 */
	public static boolean onParticles(ClientboundLevelParticlesPacket packet) {
		Minecraft client = Minecraft.getInstance();
		if (BOSSES.isEmpty() || !client.isSameThread() || !enabled()) {
			return false;
		}
		double x = SvenChief.number(packet, "getX", "x");
		double y = SvenChief.number(packet, "getY", "y");
		double z = SvenChief.number(packet, "getZ", "z");
		if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(z)) {
			return false;
		}
		ParticleOptions options = SvenChief.read(packet, "getParticle", "particle") instanceof ParticleOptions o ? o : null;
		boolean hide = false;
		for (int b = 0; b < BOSSES.size() && b < PHASES.size(); b++) {
			Vec3 boss = BOSSES.get(b);
			double dx = x - boss.x;
			double dz = z - boss.z;
			double distance = Math.sqrt(dx * dx + dz * dz);
			if (distance < HIDE_MIN || distance > DETECT_MAX || Math.abs(y - boss.y) > MAX_HEIGHT) {
				continue;
			}
			double angle = Math.atan2(dz, dx);
			if (distance >= DETECT_MIN) {
				if (SAMPLES.size() < MAX_SAMPLES) {
					SAMPLES.addLast(new Sample(tick, b, angle, distance, y));
				}
				count(options);
			}
			Phase phase = PHASES.get(b);
			if (on(phase) && distance <= BEAM_LENGTH + 1.5) {
				double tolerance = Math.atan2(1.0, distance) + Math.toRadians(5);
				if (Math.abs(foldedDiff(angle, phase.angle)) <= tolerance) {
					for (double h : phase.heights) {
						if (Math.abs(y - h) <= 1.0) {
							hide = true;
							break;
						}
					}
				}
			}
		}
		if (hide) {
			hidden++;
		}
		return hide;
	}

	private static void count(ParticleOptions options) {
		if (options == null) {
			return;
		}
		Identifier id = BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType());
		String key = id == null ? "?" : id.getPath();
		if (SEEN.size() < 64 || SEEN.containsKey(key)) {
			SEEN.merge(key, 1, Integer::sum);
		}
		if (options instanceof DustParticleOptions dust) {
			org.joml.Vector3f c = dust.getColor();
			String hex = String.format("#%02X%02X%02X", Math.round(c.x() * 255), Math.round(c.y() * 255), Math.round(c.z() * 255));
			if (DUST_COLORS.size() < 32 || DUST_COLORS.containsKey(hex)) {
				DUST_COLORS.merge(hex, 1, Integer::sum);
			}
		}
	}

	// ---- drawing ---------------------------------------------------------------------------------

	private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		if (PHASES.isEmpty() || client.level == null || client.player == null || !enabled()) {
			return;
		}
		net.minecraft.client.Camera camera = client.gameRenderer.mainCamera();
		cameraPos = camera.position();
		camera.getViewRotationProjectionMatrix(VIEW_PROJECTION);
		screenW = client.getWindow().getGuiScaledWidth();
		screenH = client.getWindow().getGuiScaledHeight();
		float partial = deltaTracker.getGameTimeDeltaPartialTick(false);
		for (int b = 0; b < BOSSES.size() && b < PHASES.size(); b++) {
			Phase phase = PHASES.get(b);
			if (!on(phase)) {
				continue;
			}
			Vec3 boss = BOSSES.get(b);
			double base = phase.angle + phase.speed * partial; // turns smoothly between the ticks
			for (int group = 0; group < 4; group++) {
				double angle = base + group * QUARTER;
				double cos = Math.cos(angle);
				double sin = Math.sin(angle);
				for (double h : phase.heights) {
					segment(graphics, new Vec3(boss.x, h, boss.z), new Vec3(boss.x + cos * BEAM_LENGTH, h, boss.z + sin * BEAM_LENGTH));
				}
			}
		}
	}

	/** The line between two points of the world, cut where it goes behind the camera. */
	private static void segment(GuiGraphicsExtractor graphics, Vec3 from, Vec3 to) {
		Vector4f a = clip(from);
		Vector4f b = clip(to);
		float near = 0.05f;
		if (a.w < near && b.w < near) {
			return;
		}
		if (a.w < near) {
			a = lerp(a, b, (near - a.w) / (b.w - a.w));
		} else if (b.w < near) {
			b = lerp(b, a, (near - b.w) / (a.w - b.w));
		}
		line(graphics, screenX(a), screenY(a), screenX(b), screenY(b));
	}

	private static Vector4f clip(Vec3 point) {
		Vector4f v = new Vector4f((float) (point.x - cameraPos.x), (float) (point.y - cameraPos.y), (float) (point.z - cameraPos.z), 1f);
		VIEW_PROJECTION.transform(v);
		return v;
	}

	private static Vector4f lerp(Vector4f from, Vector4f to, float t) {
		return new Vector4f(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t, from.z + (to.z - from.z) * t, from.w + (to.w - from.w) * t);
	}

	private static double screenX(Vector4f v) {
		return (v.x / v.w * 0.5 + 0.5) * screenW;
	}

	private static double screenY(Vector4f v) {
		return (0.5 - v.y / v.w * 0.5) * screenH;
	}

	/** How thick the line is (in pixels of the HUD). */
	private static final float THICKNESS = 1.5f;

	/**
	 * One straight, smooth line: a thin rectangle turned along the line (not a row of squares). Only the part on the
	 * screen is drawn (a point close behind you is far off the screen).
	 */
	private static void line(GuiGraphicsExtractor graphics, double x1, double y1, double x2, double y2) {
		double[] cut = clipToScreen(x1, y1, x2, y2, -20, -20, screenW + 20, screenH + 20);
		if (cut == null) {
			return;
		}
		double dx = cut[2] - cut[0];
		double dy = cut[3] - cut[1];
		float length = (float) Math.hypot(dx, dy);
		if (length < 0.5f) {
			return;
		}
		int color = ParzConfigDefinition.VOIDGLOOM_BEAMS.color(); // chosen under the setting in /pz
		var pose = graphics.pose();
		pose.pushMatrix();
		pose.translate((float) cut[0], (float) cut[1]);
		pose.rotate((float) Math.atan2(dy, dx));
		pose.translate(0f, -THICKNESS / 2f);
		pose.scale(length / 1000f, THICKNESS);
		graphics.fill(0, 0, 1000, 1, color); // 1000 x 1 scaled to length x thickness
		pose.popMatrix();
	}

	/** The part of the line inside the rectangle (Liang-Barsky), or null if none: {x1, y1, x2, y2}. */
	private static double[] clipToScreen(double x1, double y1, double x2, double y2, double minX, double minY, double maxX, double maxY) {
		double dx = x2 - x1;
		double dy = y2 - y1;
		double t0 = 0;
		double t1 = 1;
		double[] p = {-dx, dx, -dy, dy};
		double[] q = {x1 - minX, maxX - x1, y1 - minY, maxY - y1};
		for (int i = 0; i < 4; i++) {
			if (p[i] == 0) {
				if (q[i] < 0) {
					return null;
				}
				continue;
			}
			double t = q[i] / p[i];
			if (p[i] < 0) {
				t0 = Math.max(t0, t);
			} else {
				t1 = Math.min(t1, t);
			}
			if (t0 > t1) {
				return null;
			}
		}
		return new double[]{x1 + t0 * dx, y1 + t0 * dy, x1 + t1 * dx, y1 + t1 * dy};
	}

	// ---- /pz beams -------------------------------------------------------------------------------

	/** Lines for /pz beams: the bosses, the beams found and which particles were seen around the boss. */
	public static List<String> dump() {
		List<String> lines = new ArrayList<>();
		lines.add("setting on: " + ParzConfigDefinition.VOIDGLOOM_BEAMS.isEnabled() + ", Parz features active: " + SkyBlockDetector.featuresActive());
		lines.add("Voidgloom Seraphs around you: " + BOSSES.size() + ", beam phases seen since the last /pz beams: " + phasesSeen
				+ ", particles hidden: " + hidden);
		for (int b = 0; b < BOSSES.size() && b < PHASES.size(); b++) {
			Phase phase = PHASES.get(b);
			Vec3 boss = BOSSES.get(b);
			lines.add(String.format(Locale.ROOT, "boss %d at %.1f %.1f %.1f: beams %s, angle %.0f°, turning %.2f°/tick, heights %s, peak %d particles (%.1fx an even spread)",
					b + 1, boss.x, boss.y, boss.z, on(phase) ? "ON" : "off", Math.toDegrees(fold(phase.angle)), Math.toDegrees(phase.speed),
					Arrays.toString(Arrays.stream(phase.heights).map(h -> Math.round(h * 10) / 10.0).toArray()), phase.peakCount, phase.peakRatio));
		}
		lines.add("particles seen 3+ blocks around the boss since the last /pz beams (type: count):");
		SEEN.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
				.forEach(entry -> lines.add("  " + entry.getKey() + ": " + entry.getValue()));
		lines.add("colors of the dust particles around the boss (color: count):");
		DUST_COLORS.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
				.forEach(entry -> lines.add("  " + entry.getKey() + ": " + entry.getValue()));
		SEEN.clear();
		DUST_COLORS.clear();
		hidden = 0;
		phasesSeen = 0;
		return lines;
	}
}
