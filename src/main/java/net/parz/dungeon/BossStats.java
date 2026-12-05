package net.parz.dungeon;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.parz.Debug;
import net.parz.config.ParzConfigDefinition;
import net.parz.gui.HudEditorScreen;
import net.parz.hud.HudTrackers;
import net.parz.skyblock.SkyBlockDetector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Your numbers in the boss fight of a dungeon run, next to the same numbers for the whole run so far: damage (DMG),
 * damage taken (DEF) and health regained (HEAL). Shown as a box during the boss fight and a few seconds after it, and
 * written to the chat once the run is over.
 *
 * <p>Hypixel tells the client none of your own damage or healing while you play: the damage numbers above the mobs
 * belong to everybody. So only what is exact is counted:
 * <ul>
 *   <li>DMG: the "Your Witherborn hit 3 enemies for 1,234 damage." messages (abilities, pets and items), which are
 *       exact, plus your beam and melee hits, which are estimated (see {@link #onAttack()}). Arrows are not in it.</li>
 *   <li>DEF and HEAL: every drop and rise of the health on your action bar.</li>
 * </ul>
 * The end-of-run summary of Hypixel adds its own totals for the whole run (Total Damage, capped at 2,147,483,647 by
 * Hypixel, and Ally Healing) to the chat message.
 *
 * <p>Messages are read from the network ({@code ServerChatMixin}), before other mods can hide them.
 */
public final class BossStats {
	private static final Pattern FORMATTING = Pattern.compile("§.");
	/** Health is the first number pair of the action bar: "5,946/5,571" and then the heart of Hypixel's pack. */
	private static final Pattern HEALTH = Pattern.compile("^([\\d,]+)/([\\d,]+)");
	private static final Pattern ABILITY = Pattern.compile("^Your (.+?) hit ([\\d,]+) enem(?:y|ies) for ([\\d,.]+) damage");
	private static final Pattern BOSS_LINE = Pattern.compile("^\\[BOSS] ([^:]+):");
	private static final Pattern RUN_DAMAGE = Pattern.compile("Total Damage as [A-Za-z]+: ([\\d,]+)");
	private static final Pattern ALLY_HEALING = Pattern.compile("Ally Healing: ([\\d,]+)");
	private static final Pattern DEFEATED = Pattern.compile("Defeated .+ in \\d");
	/** The boss who talks during the clear, not in a boss fight. */
	private static final String WATCHER = "The Watcher";
	private static final double HYPIXEL_DAMAGE_CAP = Integer.MAX_VALUE;
	/** The name of a damage number above a mob: "12,345" or "✧12,345✧" (colors and pack icons removed). */
	private static final Pattern SPLASH = Pattern.compile("^[^\\p{L}\\d\\s]{0,3}(\\d[\\d,]*)[^\\p{L}\\d\\s]{0,3}$");
	private static final Pattern PACK_ICONS = Pattern.compile("\\p{Co}");

	// a click is matched with the damage numbers that appear on its line of sight once the server had time to answer
	/** How far the beam reaches, in blocks. */
	private static final double SHOT_RANGE = 32;
	/** How far a damage number may be from the line of sight (they appear around the mob, big bosses are wide). */
	private static final double SHOT_WIDTH = 3;
	/** Two numbers of one click closer than this are one mob hit twice: only the first counts. */
	private static final double SAME_MOB = 1.5;
	private static final long SHOT_EARLY_MS = 80;
	private static final long SHOT_LATE_MS = 300;
	private static final int MAX_SHOTS = 40;

	/** How long the box stays up after the boss fight. */
	private static final long SHOW_AFTER_MS = 10_000;
	/** Waits for Hypixel's summary lines before writing the chat message. */
	private static final long SUMMARY_DELAY_MS = 3_000;
	/** Two health readings further apart than this are not compared (you were dead or away). */
	private static final long HEALTH_GAP_MS = 5_000;
	/** A new world needs this long before the sidebar is trusted again (it is read once a second). */
	private static final long LEVEL_SETTLE_MS = 2_000;

	private static final int DMG = 0;
	private static final int DEF = 1;
	private static final int HEAL = 2;
	private static final String[] LABELS = {"DMG", "DEF", "HEAL"};
	private static final String[] MEANINGS = {"damage", "damage taken", "health regained"};
	/** What the box shows in /pz hud while there is no fight yet. */
	private static final double[][] PREVIEW = {{4_600_000, 133_000, 2_000_000}, {26_300_000, 443_000, 4_900_000}};

	private static final double[] run = new double[3];
	private static final double[] boss = new double[3];
	/** The part of DMG that are estimated beam and melee hits: whole run, boss fight. */
	private static final double[] hits = new double[2];

	/** One left click: when, from where, where to, and the damage numbers already given to it. */
	private record Shot(long at, long ping, Vec3 eye, Vec3 direction, List<Vec3> taken) {
	}

	private static final ArrayDeque<Shot> shots = new ArrayDeque<>();
	/** Damage numbers already looked at in this world (entity ids). */
	private static final Set<Integer> seenSplashes = new HashSet<>();
	private static boolean inRun = false;
	private static boolean inBoss = false;
	private static String floor = "";
	private static long bossStartedAt = -1;
	private static long bossEndedAt = -1;
	private static long summaryAt = -1;
	private static double hypixelDamage = -1;
	private static double allyHealing = -1;
	private static Object runLevel = null;
	private static Object lastLevel = null;
	private static long levelChangedAt = 0;
	private static int lastHealth = -1;
	private static int lastMaxHealth = -1;
	private static long lastHealthAt = 0;

	private BossStats() {
	}

	public static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(Debug.tick("boss stats", BossStats::tick));
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath("parz", "boss_stats"),
				Debug.hud("boss stats", (graphics, deltaTracker) -> render(graphics)));
	}

	private static boolean enabled() {
		return ParzConfigDefinition.BOSS_STATS.isEnabled() && SkyBlockDetector.featuresActive();
	}

	// ---- the run -------------------------------------------------------------------------------

	private static void tick(Minecraft client) {
		long now = System.currentTimeMillis();
		if (client.level != lastLevel) {
			lastLevel = client.level;
			levelChangedAt = now;
		}
		if (!enabled() || client.level == null || client.player == null) {
			inRun = inBoss = false;
			summaryAt = -1;
			shots.clear();
			return;
		}
		if (levelChangedAt == now) {
			seenSplashes.clear();
			shots.clear();
		}
		if (inRun && client.level != runLevel) {
			// left the dungeon: a boss fight that had no summary from Hypixel yet gets its message now
			if (inBoss) {
				endBoss(now);
			}
			if (summaryAt > 0) {
				summaryAt = now;
			}
			inRun = false;
			Debug.log("boss stats", () -> "left the dungeon");
		}
		// the sidebar is not checked again during the run: it stops showing the dungeon in the Wither King fight
		if (!inRun && DungeonInfo.inCatacombs() && now - levelChangedAt > LEVEL_SETTLE_MS) {
			startRun(client);
		}
		if (inRun && !DungeonInfo.floor().isEmpty()) {
			floor = DungeonInfo.floor();
		}
		if (inRun) {
			readSplashes(client, now);
		}
		if (summaryAt > 0 && now >= summaryAt) {
			summaryAt = -1;
			postSummary(client);
		}
	}

	private static void startRun(Minecraft client) {
		java.util.Arrays.fill(run, 0);
		java.util.Arrays.fill(boss, 0);
		java.util.Arrays.fill(hits, 0);
		shots.clear();
		inRun = true;
		inBoss = false;
		runLevel = client.level;
		floor = DungeonInfo.floor();
		bossStartedAt = bossEndedAt = summaryAt = -1;
		hypixelDamage = allyHealing = -1;
		lastHealth = lastMaxHealth = -1;
		Debug.log("boss stats", () -> "run started (" + floor + ")");
	}

	private static void startBoss(String name) {
		inBoss = true;
		bossStartedAt = System.currentTimeMillis();
		Debug.log("boss stats", () -> "boss fight started: " + name);
	}

	private static void endBoss(long now) {
		if (!inBoss) {
			return;
		}
		inBoss = false;
		bossEndedAt = now;
		summaryAt = now + SUMMARY_DELAY_MS;
		Debug.log("boss stats", () -> "boss fight over: " + describe());
	}

	private static void add(int stat, double amount) {
		run[stat] += amount;
		if (inBoss) {
			boss[stat] += amount;
		}
	}

	// ---- beam and melee hits -------------------------------------------------------------------

	/**
	 * A left click (called by {@code MinecraftAttackMixin}): a beam of the Mage or a melee hit. Hypixel does not say
	 * whose damage a damage number is, and the numbers of your teammates appear too. So a number counts as yours only
	 * if it appears on your line of sight, about one ping after your click, and only one number per mob and click.
	 * In a boss fight a teammate's number on the same boss can still be taken for yours: this part is an estimate.
	 */
	public static void onAttack() {
		Minecraft client = Minecraft.getInstance();
		if (!inRun || !enabled() || client.player == null || client.getConnection() == null) {
			return;
		}
		var info = client.getConnection().getPlayerInfo(client.player.getUUID());
		long ping = info == null ? 0 : Math.max(0, Math.min(1500, info.getLatency()));
		shots.addLast(new Shot(System.currentTimeMillis(), ping, client.player.getEyePosition(),
				client.player.getViewVector(1f).normalize(), new ArrayList<>()));
		while (shots.size() > MAX_SHOTS) {
			shots.removeFirst();
		}
	}

	private static void readSplashes(Minecraft client, long now) {
		if (client.level == null) {
			return;
		}
		for (Entity entity : client.level.entitiesForRendering()) {
			if (!(entity instanceof ArmorStand) || seenSplashes.contains(entity.getId()) || entity.getCustomName() == null) {
				continue;
			}
			// the name comes a moment after the armor stand: unnamed ones are looked at again next tick
			seenSplashes.add(entity.getId());
			String name = PACK_ICONS.matcher(strip(entity.getCustomName().getString())).replaceAll("").trim();
			Matcher m = SPLASH.matcher(name);
			if (m.matches()) {
				claim(entity.position(), number(m.group(1)), now);
			}
		}
		if (seenSplashes.size() > 20_000) {
			seenSplashes.clear(); // old ids are gone long ago; the numbers on screen are only seen once more
		}
		shots.removeIf(shot -> now - shot.at() > shot.ping() + SHOT_LATE_MS + 1000);
	}

	/** Gives a damage number to the newest click it fits, if there is one. */
	private static void claim(Vec3 where, double damage, long now) {
		Iterator<Shot> newestFirst = shots.descendingIterator();
		while (newestFirst.hasNext()) {
			Shot shot = newestFirst.next();
			long after = now - shot.at();
			if (after < Math.max(0, shot.ping() - SHOT_EARLY_MS) || after > shot.ping() + SHOT_LATE_MS) {
				continue;
			}
			Vec3 offset = where.subtract(shot.eye());
			double along = offset.dot(shot.direction());
			if (along < -1 || along > SHOT_RANGE) {
				continue;
			}
			if (offset.subtract(shot.direction().scale(along)).length() > SHOT_WIDTH) {
				continue;
			}
			if (shot.taken().stream().anyMatch(other -> other.distanceTo(where) < SAME_MOB)) {
				continue;
			}
			shot.taken().add(where);
			add(DMG, damage);
			hits[0] += damage;
			if (inBoss) {
				hits[1] += damage;
			}
			return;
		}
	}

	/** True if this armor stand name is a damage number above a mob. */
	public static boolean isDamageNumber(String name) {
		return SPLASH.matcher(PACK_ICONS.matcher(strip(name)).replaceAll("").trim()).matches();
	}

	// ---- messages ------------------------------------------------------------------------------

	/** A chat line of the server (called on the game thread). */
	public static void onServerMessage(Component message) {
		if (!inRun || !enabled()) {
			return;
		}
		long now = System.currentTimeMillis();
		for (String raw : strip(message.getString()).split("\n")) {
			String line = raw.trim();
			if (line.isEmpty()) {
				continue;
			}
			Matcher m = ABILITY.matcher(line);
			if (m.find()) {
				add(DMG, number(m.group(3)));
				continue;
			}
			m = BOSS_LINE.matcher(line);
			if (m.find()) {
				String name = m.group(1).trim();
				if (!inBoss && bossEndedAt < 0 && !name.equals(WATCHER)) {
					startBoss(name);
				}
				continue;
			}
			if (line.startsWith("☠")) {
				lastHealth = -1; // a death or a revive: the next health is not a hit or a heal
			}
			m = RUN_DAMAGE.matcher(line);
			if (m.find()) {
				hypixelDamage = number(m.group(1));
				endBoss(now);
			}
			m = ALLY_HEALING.matcher(line);
			if (m.find()) {
				allyHealing = number(m.group(1));
				endBoss(now);
			}
			if (DEFEATED.matcher(line).find() || line.contains("EXTRA STATS")) {
				endBoss(now);
			}
		}
	}

	/** The action bar (called on the game thread). */
	public static void onActionBar(Component message) {
		if (!inRun || !enabled()) {
			return;
		}
		Matcher m = HEALTH.matcher(strip(message.getString()).trim());
		if (!m.find()) {
			return;
		}
		int health = (int) number(m.group(1));
		int max = (int) number(m.group(2));
		long now = System.currentTimeMillis();
		// a new maximum (other armor, a blessing) moves the health too: that is no hit and no heal
		if (lastHealth >= 0 && max == lastMaxHealth && now - lastHealthAt <= HEALTH_GAP_MS) {
			int change = health - lastHealth;
			if (change < 0) {
				add(DEF, -change);
			} else if (change > 0 && lastHealth > 0) {
				add(HEAL, change);
			}
		}
		lastHealth = health;
		lastMaxHealth = max;
		lastHealthAt = now;
	}

	private static String strip(String text) {
		return FORMATTING.matcher(text).replaceAll("");
	}

	private static double number(String text) {
		try {
			return Double.parseDouble(text.replace(",", ""));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	// ---- chat summary --------------------------------------------------------------------------

	private static void postSummary(Minecraft client) {
		if (client.player == null || bossStartedAt < 0 || bossEndedAt < 0) {
			return;
		}
		long seconds = Math.max(0, (bossEndedAt - bossStartedAt) / 1000);
		MutableComponent text = Component.literal("[Parz] ").withStyle(ChatFormatting.DARK_AQUA)
				.append(Component.literal("Boss fight" + (floor.isEmpty() ? "" : " " + floor) + " ("
						+ seconds / 60 + "m " + seconds % 60 + "s), boss / whole run:").withStyle(ChatFormatting.GREEN));
		for (int i = 0; i < 3; i++) {
			text.append(Component.literal("\n  " + LABELS[i] + " ").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
					.append(Component.literal(shortNumber(boss[i])).withStyle(ChatFormatting.LIGHT_PURPLE))
					.append(Component.literal("/" + shortNumber(run[i])).withStyle(ChatFormatting.WHITE))
					.append(Component.literal(" (" + percent(boss[i], run[i]) + ") " + MEANINGS[i]).withStyle(ChatFormatting.GRAY));
			if (i == DMG) {
				text.append(Component.literal(" (beam/melee " + shortNumber(hits[1]) + "/" + shortNumber(hits[0])
						+ " estimated, abilities " + shortNumber(boss[DMG] - hits[1]) + "/" + shortNumber(run[DMG] - hits[0])
						+ " exact)").withStyle(ChatFormatting.DARK_GRAY));
			}
		}
		if (hypixelDamage >= 0 || allyHealing >= 0) {
			text.append(Component.literal("\n  Hypixel, whole run:").withStyle(ChatFormatting.GRAY));
			if (hypixelDamage >= 0) {
				text.append(Component.literal(" Total Damage ").withStyle(ChatFormatting.GRAY))
						.append(Component.literal(String.format(Locale.ROOT, "%,.0f", hypixelDamage)).withStyle(ChatFormatting.WHITE))
						.append(Component.literal(hypixelDamage >= HYPIXEL_DAMAGE_CAP ? " (Hypixel's maximum)" : "")
								.withStyle(ChatFormatting.DARK_GRAY));
			}
			if (allyHealing >= 0) {
				text.append(Component.literal(" Ally Healing ").withStyle(ChatFormatting.GRAY))
						.append(Component.literal(String.format(Locale.ROOT, "%,.0f", allyHealing)).withStyle(ChatFormatting.WHITE));
			}
		}
		client.player.sendSystemMessage(text);
	}

	private static String describe() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 3; i++) {
			sb.append(LABELS[i]).append(' ').append(shortNumber(boss[i])).append('/').append(shortNumber(run[i])).append("  ");
		}
		return sb.toString().trim();
	}

	// ---- the box -------------------------------------------------------------------------------

	/** True while the box is on the screen: in the boss fight and a few seconds after it. */
	public static boolean visible() {
		return inBoss || (bossEndedAt > 0 && System.currentTimeMillis() - bossEndedAt < SHOW_AFTER_MS);
	}

	private static void render(GuiGraphicsExtractor graphics) {
		Minecraft client = Minecraft.getInstance();
		if (!visible() || !enabled() || client.gui.screen() instanceof HudEditorScreen) {
			return;
		}
		int[] position = HudTrackers.position(HudTrackers.BOSS_KEY, 0, client.getWindow().getGuiScaledWidth(),
				client.getWindow().getGuiScaledHeight());
		HudTrackers.draw(graphics, client.font, HudTrackers.BOSS_KEY, position[0], position[1]);
	}

	private static int labelWidth(Font font) {
		return font.width("HEAL") + 6;
	}

	public static int width() {
		Font font = Minecraft.getInstance().font;
		return 4 + labelWidth(font) + 4 + font.width("999.9M/999.9M (100.00%)") + 4;
	}

	public static int height() {
		return 17 + 3 * 12 + 2;
	}

	public static void drawUnscaled(GuiGraphicsExtractor graphics, Font font, int x, int y) {
		int w = width();
		graphics.fill(x, y, x + w, y + height(), 0xA0101014);
		graphics.outline(x, y, w, height(), 0x80555560);
		Component title = Component.literal("Statistics").withStyle(ChatFormatting.BOLD);
		graphics.text(font, title, x + (w - font.width(title)) / 2, y + 4, 0xFF55FF55, true);

		boolean preview = !visible() && bossStartedAt < 0;
		int labelW = labelWidth(font);
		for (int i = 0; i < 3; i++) {
			double part = preview ? PREVIEW[0][i] : boss[i];
			double whole = preview ? PREVIEW[1][i] : run[i];
			int rowY = y + 17 + i * 12;
			int boxX = x + 4;
			graphics.fill(boxX, rowY - 1, boxX + labelW, rowY + 9, 0xFF3FBF3F);
			graphics.outline(boxX, rowY - 1, labelW, 10, 0xFF0F4F0F);
			graphics.text(font, LABELS[i], boxX + (labelW - font.width(LABELS[i])) / 2, rowY, 0xFF0B2E0B, false);

			int textX = boxX + labelW + 4;
			String first = shortNumber(part);
			String second = "/" + shortNumber(whole);
			graphics.text(font, first, textX, rowY, 0xFFFF55FF, true);
			textX += font.width(first);
			graphics.text(font, second, textX, rowY, 0xFFFFFFFF, true);
			textX += font.width(second);
			graphics.text(font, " (" + percent(part, whole) + ")", textX, rowY, 0xFFAAAAAA, true);
		}
	}

	// ---- numbers -------------------------------------------------------------------------------

	/** 4.6M, 133K, 2M, 950. */
	static String shortNumber(double value) {
		if (value < 1000) {
			return String.valueOf(Math.round(value));
		}
		String[] units = {"K", "M", "B", "T"};
		double scaled = value;
		int unit = -1;
		while (scaled >= 1000 && unit < units.length - 1) {
			scaled /= 1000;
			unit++;
		}
		String text = String.format(Locale.ROOT, "%.1f", scaled);
		if (Double.parseDouble(text) >= 1000 && unit < units.length - 1) {
			text = "1.0"; // 999.95K is shown as 1M
			unit++;
		}
		if (text.endsWith(".0")) {
			text = text.substring(0, text.length() - 2);
		}
		return text + units[unit];
	}

	private static String percent(double part, double whole) {
		return String.format(Locale.ROOT, "%.2f%%", whole > 0 ? part * 100 / whole : 0);
	}
}
