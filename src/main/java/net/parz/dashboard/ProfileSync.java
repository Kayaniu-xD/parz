package net.parz.dashboard;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.parz.Debug;
import net.parz.config.ParzConfigDefinition;
import net.parz.pv.PvApi;
import net.parz.pv.PvDetails;
import net.parz.pv.PvSummary;
import net.parz.skyblock.HypixelResources;
import net.parz.skyblock.SkyBlockCatalog;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Fills the dashboard with the player's own profile from the same place as /pz pv (skyprizm.com), so the menus of the
 * game don't have to be opened first. Runs when /pz dash is opened; the setting "Load from SkyPrizm" turns it off.
 * <p>
 * What was read in the game can be newer than the website's data, so a value is only lowered if it was not updated for a
 * day, or if it belongs to another SkyBlock profile.
 */
public final class ProfileSync {
	/** After this long without an update a value of the game is no longer trusted over a lower one of the website. */
	private static final long OLD_MS = 24 * 60 * 60_000L;
	/** The weight of a Kuudra run in its collection, by tier. */
	private static final Map<String, Integer> KUUDRA = Map.of("none", 1, "hot", 2, "burning", 3, "fiery", 4, "infernal", 5);

	/** What the dashboard says about the loading; empty while there is nothing to say. */
	private static String status = "";
	private static boolean failed = false;
	private static boolean running = false;

	private record Loaded(PvDetails details, PvSummary summary) {
	}

	private ProfileSync() {
	}

	public static String status() {
		return ParzConfigDefinition.PROFILE_DATA.isEnabled() ? status : "";
	}

	/** True if the status is a problem. */
	public static boolean failed() {
		return failed;
	}

	/** Loads the profile and puts it into the dashboard. Answers are kept for a few minutes, so this is cheap to repeat. */
	public static void refresh() {
		if (running || !ParzConfigDefinition.PROFILE_DATA.isEnabled()) {
			return;
		}
		Minecraft client = Minecraft.getInstance();
		String name = client.getUser().getName();
		if (!net.parz.pv.PvScreen.NAME.matcher(name).matches()) {
			return;
		}
		running = true;
		failed = false;
		if (status.isEmpty()) {
			status = "Loading your profile from skyprizm.com ...";
		}
		String played = DashboardTracker.profileName();
		PvApi.details(name, null)
				.thenCompose(first -> {
					// the profile named in the tab list is the one being played, whatever the website marks as selected
					for (PvDetails.Profile one : first.profiles()) {
						if (one.name().equalsIgnoreCase(played) && !one.id().equals(first.profileId())) {
							return PvApi.details(name, one.id());
						}
					}
					return CompletableFuture.completedFuture(first);
				})
				.thenCompose(details -> PvApi.summary(name, details.profileId()).thenApply(summary -> new Loaded(details, summary)))
				.whenComplete((loaded, error) -> client.execute(() -> {
					running = false;
					if (!client.getUser().getName().equals(name)) {
						status = "";
						return;
					}
					try {
						if (error != null) {
							throw new CompletionException(error);
						}
						apply(loaded.details(), loaded.summary());
					} catch (RuntimeException e) {
						failed = true;
						status = problem(e);
					}
				}));
	}

	private static String problem(Throwable error) {
		for (Throwable cause = error; cause != null; cause = cause.getCause()) {
			if (cause instanceof PvApi.Problem) {
				return cause.getMessage();
			}
		}
		Debug.error("dashboard profile", error);
		return "Your profile could not be loaded from skyprizm.com.";
	}

	private static void apply(PvDetails details, PvSummary summary) {
		DashboardData data = DashboardData.get();
		long now = System.currentTimeMillis();
		boolean switched = data.profileId != null && !data.profileId.isEmpty() && !data.profileId.equals(details.profileId());
		boolean skills = skills(data, details, summary, switched, now);
		boolean collections = collections(data, details, switched, now);
		bosses(data, details.member(), switched, now);
		data.profileId = details.profileId();
		DashboardData.save();

		String profile = details.profiles().stream().filter(one -> one.id().equals(details.profileId()))
				.map(PvDetails.Profile::name).findFirst().orElse("");
		status = "From skyprizm.com" + (profile.isEmpty() ? "" : " (" + profile + ")")
				+ (skills && collections ? "" : !skills && !collections ? ": skills and collections are hidden by your API settings"
				: !skills ? ": skills are hidden by your API settings" : ": collections are hidden by your API settings");
	}

	/** True if the website's value should replace the one that is saved. */
	private static boolean take(double theirs, double mine, long updated, boolean switched, long now) {
		return mine < 0 || theirs > mine || theirs < mine && (switched || now - updated > OLD_MS);
	}

	// ---- skills --------------------------------------------------------------------------------

	private static boolean skills(DashboardData data, PvDetails details, PvSummary summary, boolean switched, long now) {
		JsonObject own = object(object(details.member(), "player_data"), "experience");
		if (own.size() == 0) {
			return false;
		}
		Map<String, PvSummary.Progress> known = new HashMap<>();
		summary.skills().forEach(skill -> known.put(skill.key().toLowerCase(Locale.ROOT), skill));
		for (SkyBlockCatalog.Entry entry : SkyBlockCatalog.SKILLS) {
			HypixelResources.SkillInfo table = HypixelResources.skill(entry.name());
			DashboardData.Skill skill = data.skills.get(entry.key());
			if (table == null || skill == null) {
				continue;
			}
			PvSummary.Progress listed = known.get(entry.key());
			double xp;
			int cap = summary.skillCaps().getOrDefault(entry.key(), table.maxLevel());
			cap = cap > 0 ? Math.min(cap, table.maxLevel()) : table.maxLevel();
			int level;
			if (listed != null) {
				xp = listed.xp();
				level = Math.min(listed.level(), cap);
			} else {
				// Runecrafting and Social are not in the website's overview; Social XP is shared by the co-op
				String key = "SKILL_" + entry.name().toUpperCase(Locale.ROOT);
				if (entry.name().equals("Social")) {
					xp = details.members().stream()
							.mapToDouble(member -> number(object(object(member, "player_data"), "experience"), key)).sum();
				} else if (own.has(key)) {
					xp = number(own, key);
				} else {
					continue;
				}
				level = 0;
				while (level < cap && table.totalXpFor(level + 1) <= xp) {
					level++;
				}
			}
			double mine = skill.known() ? skill.totalXp() : -1;
			if (!take(xp, mine, skill.lastUpdate, switched, now)) {
				continue;
			}
			skill.level = level;
			skill.maxed = level >= cap;
			double from = table.totalXpFor(level);
			double span = skill.maxed ? 0 : table.totalXpFor(level + 1) - from;
			skill.current = skill.maxed ? 0 : Math.max(0, xp - from);
			skill.needed = Math.max(0, span);
			skill.percent = skill.maxed ? 100 : span > 0 ? Math.min(100, skill.current / span * 100) : -1;
			skill.lastUpdate = now;
		}
		return true;
	}

	// ---- collections ---------------------------------------------------------------------------

	private static boolean collections(DashboardData data, PvDetails details, boolean switched, long now) {
		// the whole co-op collects together, as in the menu of the game
		Map<String, Double> totals = new HashMap<>();
		boolean shown = false;
		for (JsonObject member : details.members()) {
			for (Map.Entry<String, JsonElement> entry : object(member, "collection").entrySet()) {
				if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
					totals.merge(entry.getKey(), entry.getValue().getAsDouble(), Double::sum);
					shown = true;
				}
			}
		}
		if (!shown) {
			return false;
		}
		Set<String> categories = new HashSet<>();
		HypixelResources.allCollections().forEach((key, info) -> {
			DashboardData.Collection c = data.collections.get(key);
			if (c == null) {
				return;
			}
			categories.add(info.category().toLowerCase(Locale.ROOT));
			double total = totals.getOrDefault(info.id(), 0.0);
			boolean unknown = "UNKNOWN".equals(c.status);
			if (!take(total, unknown ? -1 : c.total, c.lastUpdate, switched, now)) {
				return;
			}
			// the game's menu does not always name the total of a maxed collection
			if ("MAXED".equals(c.status) && total < info.maxAmount() && !switched && now - c.lastUpdate <= OLD_MS) {
				return;
			}
			if (total <= 0) {
				c.status = "LOCKED";
				c.total = 0;
				c.current = 0;
				c.needed = 0;
				c.percent = 0;
				c.tierNumber = 0;
			} else {
				c.status = "PROGRESS";
				c.setTotal(total);
			}
			c.lastUpdate = now;
		});
		// the summaries of the game's menu would now be older than the cards
		data.categorySummary.keySet().removeIf(name -> categories.contains(name.toLowerCase(Locale.ROOT)));
		return true;
	}

	/** The boss collections count runs: a Catacombs floor 1 point (Master Mode 2), Kuudra by its tier. */
	private static void bosses(DashboardData data, JsonObject member, boolean switched, long now) {
		JsonObject types = object(object(member, "dungeons"), "dungeon_types");
		if (types.size() > 0) {
			JsonObject normal = object(object(types, "catacombs"), "tier_completions");
			JsonObject master = object(object(types, "master_catacombs"), "tier_completions");
			List<String> bosses = DashboardData.FLOOR_BOSSES;
			for (int floor = 1; floor <= bosses.size(); floor++) {
				String key = String.valueOf(floor);
				boss(data, bosses.get(floor - 1), number(normal, key) + 2 * number(master, key), switched, now);
			}
		}
		JsonObject nether = object(member, "nether_island_player_data");
		if (nether.size() > 0) {
			JsonObject runs = object(nether, "kuudra_completed_tiers");
			double points = KUUDRA.entrySet().stream().mapToDouble(tier -> number(runs, tier.getKey()) * tier.getValue()).sum();
			boss(data, "Kuudra", points, switched, now);
		}
	}

	private static void boss(DashboardData data, String name, double kills, boolean switched, long now) {
		DashboardData.Collection c = data.collections.computeIfAbsent(name.toLowerCase(Locale.ROOT),
				key -> new DashboardData.Collection());
		c.name = name;
		c.category = DashboardData.BOSS_CATEGORY;
		if (c.itemId == null || c.itemId.isEmpty()) {
			c.itemId = name.equals("Kuudra") ? "magma_cream" : "skeleton_skull";
		}
		boolean unknown = "UNKNOWN".equals(c.status);
		if (!take(kills, unknown ? -1 : c.current, c.lastUpdate, switched, now)) {
			return;
		}
		if ("MAXED".equals(c.status) && kills < DashboardData.lastBossTier(name) && !switched && now - c.lastUpdate <= OLD_MS) {
			return;
		}
		c.setKills(kills);
		c.lastUpdate = now;
	}

	// ---- reading -------------------------------------------------------------------------------

	private static JsonObject object(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
	}

	private static double number(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : 0;
	}
}
