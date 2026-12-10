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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Voidgloom Seraph: the beams of the beam phase as clean lines. The beams are long spirals of dust particles that go out
 * from the boss and turn around it (seen with /pz beams: around the boss there are also many witch, crit, smoke and
 * flame particles, those are not looked at). Where many dust particles lie in one direction from the boss and reach far
 * out, that is a beam. The beam is drawn as one line from the boss
 * to its end (also through walls) and its particles are not shown. Nothing is sent to the server.
 */
public final class VoidgloomBeams {
	private static final String BOSS_NAME = "Voidgloom Seraph";
	private static final double SEARCH_RADIUS = 32;
	/** Particles closer to the boss than this belong to the boss itself (its portal particles, hits). */
	private static final double MIN_DISTANCE = 1.0;
	/** The direction of a beam is found from its particles at least this far out (near the boss a spiral is wide). */
	private static final double DETECT_DISTANCE = 2.5;
	private static final double MAX_DISTANCE = 30;
	private static final double MAX_HEIGHT = 5;
	/** How long a particle counts (in ticks): the beams turn, so only the newest ones. */
	private static final int WINDOW_TICKS = 4;
	private static final int BINS = 120; // 3 degrees each
	private static final int MIN_PARTICLES = 6;
	private static final double MIN_LENGTH = 3;
	private static final double MAX_WIDTH_DEGREES = 40;
	private static final int MAX_SAMPLES = 6000;

	private record Sample(int tick, int boss, double angle, double distance, double y) {
	}

	/** One beam: from the boss along angle (radians, like atan2(z, x)) to length, its height rises by slope per block. */
	private record Beam(int boss, double angle, double length, double y0, double slope) {
	}

	private static final ArrayDeque<Sample> SAMPLES = new ArrayDeque<>();
	private static final List<Vec3> BOSSES = new ArrayList<>();
	private static List<Beam> beams = List.of();
	private static int tick = 0;

	/** For /pz beams: which particles were seen around the boss (type -> count) since it was last asked. */
	private static final Map<String, Integer> SEEN = new HashMap<>();
	/** For /pz beams: the colors of the dust particles around the boss (#RRGGBB -> count). */
	private static final Map<String, Integer> DUST_COLORS = new HashMap<>();
	private static int hidden = 0;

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
		beams = List.of();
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
		beams = BOSSES.isEmpty() ? List.of() : findBeams();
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
		}
		BOSSES.clear();
		BOSSES.addAll(found);
	}

	/** The directions from a boss in which many particles lie, reaching far out: the beams. */
	private static List<Beam> findBeams() {
		List<Beam> result = new ArrayList<>();
		for (int b = 0; b < BOSSES.size(); b++) {
			int[] count = new int[BINS];
			double[] min = new double[BINS];
			double[] max = new double[BINS];
			java.util.Arrays.fill(min, Double.MAX_VALUE);
			for (Sample sample : SAMPLES) {
				if (sample.boss() != b || sample.distance() < DETECT_DISTANCE) {
					continue;
				}
				int bin = bin(sample.angle());
				count[bin]++;
				min[bin] = Math.min(min[bin], sample.distance());
				max[bin] = Math.max(max[bin], sample.distance());
			}
			boolean[] beamBin = new boolean[BINS];
			boolean any = false;
			for (int i = 0; i < BINS; i++) {
				// a bin counts if it has particles at all, a beam is several bins next to each other with many of them
				beamBin[i] = count[i] >= 2;
				any |= beamBin[i];
			}
			if (!any) {
				continue;
			}
			// the runs of bins next to each other (around the circle)
			int start = 0;
			while (start < BINS && beamBin[start]) {
				start++;
			}
			if (start == BINS) {
				continue; // particles in every direction: no beam to see
			}
			int i = (start + 1) % BINS;
			for (int steps = 0; steps < BINS; steps++, i = (i + 1) % BINS) {
				if (!beamBin[i] || beamBin[(i - 1 + BINS) % BINS]) {
					continue;
				}
				int first = i;
				int width = 0;
				int total = 0;
				double lo = Double.MAX_VALUE;
				double hi = 0;
				int j = first;
				while (beamBin[j] && width < BINS) {
					total += count[j];
					lo = Math.min(lo, min[j]);
					hi = Math.max(hi, max[j]);
					width++;
					j = (j + 1) % BINS;
				}
				if (total < MIN_PARTICLES || hi - lo < MIN_LENGTH || width * 360.0 / BINS > MAX_WIDTH_DEGREES) {
					continue;
				}
				Beam beam = fit(b, first, width);
				if (beam != null) {
					result.add(beam);
				}
			}
		}
		return result;
	}

	/** The beam through the particles of these bins: mean direction (the newest particles count more), length, height. */
	private static Beam fit(int boss, int firstBin, int width) {
		double sin = 0;
		double cos = 0;
		double length = 0;
		double n = 0;
		double sd = 0;
		double sy = 0;
		double sdd = 0;
		double sdy = 0;
		for (Sample sample : SAMPLES) {
			if (sample.boss() != boss || sample.distance() < DETECT_DISTANCE || (bin(sample.angle()) - firstBin + BINS) % BINS >= width) {
				continue;
			}
			double weight = 1 + (sample.tick() - (tick - WINDOW_TICKS)); // newer = heavier: the beam turns
			sin += Math.sin(sample.angle()) * weight;
			cos += Math.cos(sample.angle()) * weight;
			length = Math.max(length, sample.distance());
			n++;
			sd += sample.distance();
			sy += sample.y();
			sdd += sample.distance() * sample.distance();
			sdy += sample.distance() * sample.y();
		}
		if (n < MIN_PARTICLES) {
			return null;
		}
		double varD = sdd / n - (sd / n) * (sd / n);
		double slope = varD > 0.25 ? (sdy / n - (sd / n) * (sy / n)) / varD : 0;
		slope = Math.max(-1.5, Math.min(1.5, slope));
		double y0 = sy / n - slope * (sd / n);
		return new Beam(boss, Math.atan2(sin, cos), length, y0, slope);
	}

	private static int bin(double angle) {
		int bin = (int) Math.floor((angle + Math.PI) / (2 * Math.PI) * BINS);
		return Math.max(0, Math.min(BINS - 1, bin));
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
		boolean dust = options instanceof DustParticleOptions;
		boolean hide = false;
		for (int b = 0; b < BOSSES.size(); b++) {
			Vec3 boss = BOSSES.get(b);
			double dx = x - boss.x;
			double dz = z - boss.z;
			double distance = Math.sqrt(dx * dx + dz * dz);
			if (distance < MIN_DISTANCE || distance > MAX_DISTANCE || Math.abs(y - boss.y) > MAX_HEIGHT) {
				continue;
			}
			if (SEEN.size() < 64 && options != null) {
				Identifier id = BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType());
				SEEN.merge(id == null ? "?" : id.getPath(), 1, Integer::sum);
			}
			if (!dust) {
				continue; // the beams are dust; the witch, crit, smoke ... particles around the boss are not
			}
			org.joml.Vector3f c = ((DustParticleOptions) options).getColor();
			String hex = String.format("#%02X%02X%02X", Math.round(c.x() * 255), Math.round(c.y() * 255), Math.round(c.z() * 255));
			if (DUST_COLORS.size() < 32 || DUST_COLORS.containsKey(hex)) {
				DUST_COLORS.merge(hex, 1, Integer::sum);
			}
			double angle = Math.atan2(dz, dx);
			if (SAMPLES.size() < MAX_SAMPLES) {
				SAMPLES.addLast(new Sample(tick, b, angle, distance, y));
			}
			for (Beam beam : beams) {
				if (beam.boss() != b || distance > beam.length() + 1.5) {
					continue;
				}
				double diff = Math.abs(Math.IEEEremainder(angle - beam.angle(), 2 * Math.PI));
				double tolerance = Math.atan2(1.2, distance) + Math.toRadians(6); // the beam is about a block wide and turns
				double expectedY = beam.y0() + beam.slope() * distance;
				if (diff <= tolerance && Math.abs(y - expectedY) <= 1.5) {
					hide = true;
				}
			}
		}
		if (hide) {
			hidden++;
		}
		return hide;
	}

	// ---- drawing ---------------------------------------------------------------------------------

	private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft client = Minecraft.getInstance();
		List<Beam> drawn = beams;
		if (drawn.isEmpty() || client.level == null || client.player == null || !enabled()) {
			return;
		}
		net.minecraft.client.Camera camera = client.gameRenderer.mainCamera();
		cameraPos = camera.position();
		camera.getViewRotationProjectionMatrix(VIEW_PROJECTION);
		screenW = client.getWindow().getGuiScaledWidth();
		screenH = client.getWindow().getGuiScaledHeight();
		for (Beam beam : drawn) {
			if (beam.boss() >= BOSSES.size()) {
				continue;
			}
			Vec3 boss = BOSSES.get(beam.boss());
			double cos = Math.cos(beam.angle());
			double sin = Math.sin(beam.angle());
			Vec3 from = new Vec3(boss.x, beam.y0(), boss.z);
			Vec3 to = new Vec3(boss.x + cos * beam.length(), beam.y0() + beam.slope() * beam.length(), boss.z + sin * beam.length());
			segment(graphics, from, to);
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

	private static int screenX(Vector4f v) {
		return (int) Math.round((v.x / v.w * 0.5 + 0.5) * screenW);
	}

	private static int screenY(Vector4f v) {
		return (int) Math.round((0.5 - v.y / v.w * 0.5) * screenH);
	}

	/** A line of small squares (2 px thick), only the part on the screen. */
	private static void line(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2) {
		int color = ParzConfigDefinition.VOIDGLOOM_BEAMS.color(); // chosen under the setting in /pz
		double length = Math.hypot(x2 - x1, y2 - y1);
		int steps = (int) Math.max(1, Math.min(2000, Math.ceil(length / 1.5)));
		for (int i = 0; i <= steps; i++) {
			double t = i / (double) steps;
			int px = (int) Math.round(x1 + (x2 - x1) * t);
			int py = (int) Math.round(y1 + (y2 - y1) * t);
			if (px < -2 || py < -2 || px > screenW + 2 || py > screenH + 2) {
				continue;
			}
			graphics.fill(px - 1, py - 1, px + 1, py + 1, color);
		}
	}

	// ---- /pz beams -------------------------------------------------------------------------------

	/** Lines for /pz beams: the bosses, the beams found and which particles were seen around the boss. */
	public static List<String> dump() {
		List<String> lines = new ArrayList<>();
		lines.add("setting on: " + ParzConfigDefinition.VOIDGLOOM_BEAMS.isEnabled() + ", Parz features active: " + SkyBlockDetector.featuresActive());
		lines.add("Voidgloom Seraphs around you: " + BOSSES.size() + ", beams right now: " + beams.size()
				+ ", particles hidden since the last /pz beams: " + hidden);
		for (Beam beam : beams) {
			lines.add(String.format(Locale.ROOT, "beam: direction %.0f°, %.1f blocks long, height %.1f, slope %.2f",
					Math.toDegrees(beam.angle()), beam.length(), beam.y0(), beam.slope()));
		}
		lines.add("particles seen around the boss since the last /pz beams (type: count):");
		SEEN.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
				.forEach(entry -> lines.add("  " + entry.getKey() + ": " + entry.getValue()));
		lines.add("colors of the dust particles around the boss (color: count):");
		DUST_COLORS.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
				.forEach(entry -> lines.add("  " + entry.getKey() + ": " + entry.getValue()));
		SEEN.clear();
		DUST_COLORS.clear();
		hidden = 0;
		return lines;
	}
}
