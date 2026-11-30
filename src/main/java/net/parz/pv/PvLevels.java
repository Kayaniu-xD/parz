package net.parz.pv;

import net.parz.skyblock.HypixelResources;

/** How much XP a level needs: skills (from the Hypixel API), slayers and the Catacombs. */
public final class PvLevels {
	/**
	 * Where a level stands: the level to show, the XP gained inside it and what it needs for the next one (0 = there is
	 * no next one); maxed = the normal cap is reached.
	 */
	public record Step(int level, double into, double needed, boolean maxed) {
		public double fraction() {
			return needed > 0 ? Math.max(0, Math.min(1, into / needed)) : 1;
		}
	}

	/** XP of each Catacombs and class level. */
	private static final double[] DUNGEON = {50, 75, 110, 160, 230, 330, 470, 670, 950, 1340, 1890, 2665, 3760, 5260, 7380,
			10300, 14400, 20000, 27600, 38000, 52500, 71500, 97000, 132000, 180000, 243000, 328000, 445000, 600000, 800000,
			1065000, 1410000, 1900000, 2500000, 3300000, 4300000, 5600000, 7200000, 9200000, 12000000, 15000000, 19000000,
			24000000, 30000000, 38000000, 48000000, 60000000, 75000000, 93000000, 116250000};
	/** Past level 50 every further level costs this much. */
	private static final double DUNGEON_OVERFLOW = 200_000_000;

	/** The XP a slayer has at each level, starting with level 1. */
	private static final double[] ZOMBIE_SPIDER = {5, 15, 200, 1000, 5000, 20000, 100000, 400000, 1000000};
	private static final double[] OTHERS = {10, 30, 250, 1500, 5000, 20000, 100000, 400000, 1000000};
	private static final double[] VAMPIRE = {20, 75, 240, 840, 2400};

	private PvLevels() {
	}

	/** A Catacombs or class level from all its XP; levels above 50 are the overflow levels. */
	public static Step dungeon(double xp) {
		double left = xp;
		int level = 0;
		while (level < DUNGEON.length && left >= DUNGEON[level]) {
			left -= DUNGEON[level++];
		}
		if (level < DUNGEON.length) {
			return new Step(level, left, DUNGEON[level], false);
		}
		int extra = (int) (left / DUNGEON_OVERFLOW);
		return new Step(level + extra, left - extra * DUNGEON_OVERFLOW, DUNGEON_OVERFLOW, true);
	}

	public static Step slayer(String key, double xp) {
		double[] table = switch (key) {
			case "zombie", "spider" -> ZOMBIE_SPIDER;
			case "vampire" -> VAMPIRE;
			default -> OTHERS;
		};
		int level = 0;
		while (level < table.length && xp >= table[level]) {
			level++;
		}
		if (level == table.length) {
			return new Step(level, xp - table[level - 1], 0, true);
		}
		double from = level == 0 ? 0 : table[level - 1];
		return new Step(level, xp - from, table[level] - from, false);
	}

	/** A skill at the level SkyPrizm names, with the cap it names; without the XP table the bar stays empty. */
	public static Step skill(String key, int level, int cap, double xp) {
		HypixelResources.SkillInfo table = HypixelResources.skill(key);
		boolean maxed = cap > 0 && level >= cap;
		if (table == null || table.totalXp().length == 0) {
			return new Step(level, maxed ? 1 : 0, maxed ? 0 : 1, maxed);
		}
		int shown = cap > 0 ? Math.min(level, cap) : level;
		double from = table.totalXpFor(shown);
		if (maxed || shown >= table.totalXp().length) {
			return new Step(shown, Math.max(0, xp - from), 0, true);
		}
		return new Step(shown, Math.max(0, xp - from), table.totalXpFor(shown + 1) - from, false);
	}
}
