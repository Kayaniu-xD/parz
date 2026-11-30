package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.parz.pv.PvAnalysis.clamp;
import static net.parz.pv.PvAnalysis.done;
import static net.parz.pv.PvAnalysis.first;
import static net.parz.pv.PvAnalysis.lists;
import static net.parz.pv.PvAnalysis.name;
import static net.parz.pv.PvAnalysis.number;
import static net.parz.pv.PvAnalysis.progress;
import static net.parz.pv.PvAnalysis.strings;
import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.bool;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/**
 * The areas of the Profile Analysis that need more than the profile alone (the garden, the museum, or the website's
 * lists): slaying tasks, bestiary, collections, minions, museum, the Rift, farming, foraging and event tasks.
 */
final class PvWorldAreas {
	/** "+4 SkyBlock XP" in the rewards of a collection tier. */
	private static final Pattern SKYBLOCK_XP = Pattern.compile("([+-]?\\d[\\d,]*)\\s*SkyBlock XP", Pattern.CASE_INSENSITIVE);
	private static final Set<String> NOT_CATEGORIES = Set.of("brackets", "bracketsets");
	private static final Set<String> CATEGORY_FIELDS = Set.of("name", "icon", "hassubcategories", "bracket", "brackets");
	/** Mob types a player has to claim by hand; the API cannot tell. */
	private static final Set<String> MANUAL_TYPES = Set.of("Critter", "Timid");

	/** A mob family of the bestiary with the player's kills. */
	private record Family(String name, double kills, int tier, int maxTier) {
	}

	private record Zone(String name, List<Family> families) {
	}

	private PvWorldAreas() {
	}

	static void register(PvAnalysis.Data data, Map<String, Consumer<PvAnalysis.Area>> areas) {
		JsonObject member = data.member;
		PvExtras extras = data.extras;
		areas.put("slaying-tasks", area -> {
			area.available = extras.bestiary().size() > 0 && member.has("bestiary");
			slaying(data, area);
		});
		areas.put("bestiary", area -> {
			area.available = extras.bestiary().size() > 0 && member.has("bestiary");
			bestiary(data, area);
		});
		areas.put("collections", area -> {
			area.available = extras.collections().size() > 0
					&& data.details.members().stream().anyMatch(one -> one.has("collection"));
			collections(data, area);
		});
		areas.put("minions", area -> {
			area.available = data.details.members().stream().anyMatch(one -> obj(one, "player_data").has("crafted_generators"));
			minions(data, area);
		});
		areas.put("museum", area -> {
			area.available = extras.museum().size() > 0 && extras.museumItems().size() > 0;
			museum(data, area);
		});
		areas.put("rift", area -> {
			area.available = member.has("rift");
			rift(data, area);
		});
		areas.put("farming", area -> farming(data, area));
		areas.put("foraging", area -> {
			area.available = member.has("foraging") || member.has("foraging_core") || member.has("skill_tree");
			foraging(data, area);
		});
		areas.put("event-tasks", area -> events(data, area));
	}

	// ---- bestiary ------------------------------------------------------------------------------

	private static List<Zone> zones(PvAnalysis.Data data) {
		JsonObject lists = data.extras.bestiary();
		Map<String, Double> kills = new HashMap<>();
		for (Map.Entry<String, JsonElement> entry : obj(obj(data.member, "bestiary"), "kills").entrySet()) {
			if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
				kills.put(entry.getKey(), entry.getValue().getAsDouble());
				kills.putIfAbsent(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue().getAsDouble());
			}
		}
		List<Zone> zones = new ArrayList<>();
		for (Map.Entry<String, JsonElement> entry : lists.entrySet()) {
			if (NOT_CATEGORIES.contains(entry.getKey().toLowerCase(Locale.ROOT)) || !entry.getValue().isJsonObject()) {
				continue;
			}
			JsonObject category = entry.getValue().getAsJsonObject();
			String title = plain(str(category, "name").isEmpty() ? entry.getKey() : str(category, "name"));
			if (bool(category, "hasSubcategories")) {
				for (Map.Entry<String, JsonElement> sub : category.entrySet()) {
					if (!CATEGORY_FIELDS.contains(sub.getKey().toLowerCase(Locale.ROOT)) && sub.getValue().isJsonObject()) {
						JsonObject part = sub.getValue().getAsJsonObject();
						zone(zones, str(part, "name").isEmpty() ? title + " - " + name(sub.getKey()) : plain(str(part, "name")), part, lists,
								kills);
					}
				}
			} else {
				zone(zones, title, category, lists, kills);
			}
		}
		return zones;
	}

	private static void zone(List<Zone> zones, String title, JsonObject category, JsonObject lists, Map<String, Double> kills) {
		List<Family> families = new ArrayList<>();
		for (JsonElement element : arr(category, "mobs")) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject mob = element.getAsJsonObject();
			List<String> ids = strings(arr(mob, "mobs"));
			if (ids.isEmpty()) {
				ids = List.of(str(mob, "name"));
			}
			double count = 0;
			for (String id : ids) {
				count += kills.getOrDefault(id, kills.getOrDefault(id.toLowerCase(Locale.ROOT), 0.0));
			}
			String bracket = has(mob, "bracket") ? str(mob, "bracket") : "1";
			JsonArray steps = arr(obj(obj(lists, "bracketSets"), str(mob, "bracketType")), bracket);
			if (steps.isEmpty()) {
				steps = arr(obj(lists, "brackets"), bracket);
			}
			double cap = num(mob, "cap");
			List<Double> counted = new ArrayList<>();
			for (JsonElement step : steps) {
				if (cap <= 0 || step.getAsDouble() <= cap) {
					counted.add(step.getAsDouble());
				}
			}
			int max = counted.isEmpty() ? steps.size() : counted.size();
			int tier = max;
			for (int i = 0; i < counted.size(); i++) {
				if (count < counted.get(i)) {
					tier = i;
					break;
				}
			}
			families.add(new Family(plain(str(mob, "name")), count, tier, max));
		}
		if (!families.isEmpty()) {
			zones.add(new Zone(title, families));
		}
	}

	private static String plain(String text) {
		return text.replaceAll("§.", "").trim();
	}

	private static void bestiary(PvAnalysis.Data data, PvAnalysis.Area area) {
		long tiers = 0;
		long max = 0;
		for (Zone zone : zones(data)) {
			List<PvAnalysis.Entry> entries = area.group(zone.name());
			for (Family family : zone.families()) {
				tiers += family.tier();
				max += family.maxTier();
				entries.add(new PvAnalysis.Entry(family.name(), family.maxTier() > 0 ? clamp((double) family.tier() / family.maxTier()) : 0,
						"Tier " + family.tier() + "/" + family.maxTier() + " (" + number(family.kills()) + ")"));
			}
		}
		area.metric("Family tiers", tiers, max, max);
		// every 100 tiers are worth 10 more
		area.metric("Bonus for every 100 tiers", 10 * (tiers / 100), 10 * (max / 100), 10 * (max / 100));
	}

	// ---- slaying tasks -------------------------------------------------------------------------

	private static void slaying(PvAnalysis.Data data, PvAnalysis.Area area) {
		double mythological = mythological(data);
		area.metric("Mythological kills", mythological, 10_000, 100);
		List<PvAnalysis.Entry> tasks = area.group("Tasks");
		tasks.add(progress("Mythological creature kills", mythological, 10_000));
		if (data.hasTasks) {
			int arachne = 0;
			for (int tier = 1; tier <= 2; tier++) {
				boolean killed = data.tasks.contains("KILL_ARACHNE_TIER_" + tier);
				arachne += killed ? 1 : 0;
				tasks.add(done("Kill Arachne tier " + tier, killed));
			}
			area.metric("Arachne", arachne, 2, 60);
		}

		Map<String, Double> kills = new HashMap<>();
		for (Zone zone : zones(data)) {
			for (Family family : zone.families()) {
				kills.merge(letters(family.name()), family.kills(), Math::max);
			}
		}
		Set<String> types = new java.util.TreeSet<>();
		Set<String> killed = new HashSet<>();
		for (JsonElement element : arr(lists(), "mobTypes")) {
			JsonArray mob = element.getAsJsonArray(); // name, types
			List<String> own = strings(mob.get(1).getAsJsonArray());
			types.addAll(own);
			if (kills.getOrDefault(letters(mob.get(0).getAsString()), 0.0) > 0) {
				own.stream().filter(type -> !MANUAL_TYPES.contains(type)).forEach(killed::add);
			}
		}
		int manual = (int) types.stream().filter(MANUAL_TYPES::contains).count();
		List<PvAnalysis.Entry> entries = area.group("Mob types");
		for (String type : types) {
			entries.add(MANUAL_TYPES.contains(type) ? new PvAnalysis.Entry(type, 0, "Claimed by hand") : done(type, killed.contains(type)));
		}
		if (manual == 0) {
			double bonus = !types.isEmpty() && killed.size() >= types.size() ? 10 : 0;
			area.metric("Mob types", killed.size() + bonus, types.size() + 10, types.size() + 10);
		} else {
			area.metric("Mob types", Math.min(killed.size(), types.size() - manual), types.size() - manual, types.size() - manual);
		}
	}

	/** Kills of the mythological creatures, whose names in the kill list may end in a level number. */
	private static double mythological(PvAnalysis.Data data) {
		Map<String, Double> kills = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> entry : obj(obj(data.member, "bestiary"), "kills").entrySet()) {
			if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
				kills.put(entry.getKey().trim().toLowerCase(Locale.ROOT), Math.max(0, entry.getValue().getAsDouble()));
			}
		}
		Set<String> counted = new HashSet<>();
		double total = 0;
		for (JsonElement element : arr(obj(data.extras.bestiary(), "mythological_creatures"), "mobs")) {
			if (!element.isJsonObject()) {
				continue;
			}
			Set<String> ids = new HashSet<>();
			strings(arr(element.getAsJsonObject(), "mobs")).forEach(id -> ids.add(id.trim().toLowerCase(Locale.ROOT)));
			List<String> bases = ids.stream().map(id -> id.replaceFirst("_\\d+$", "")).toList();
			for (Map.Entry<String, Double> kill : kills.entrySet()) {
				String key = kill.getKey();
				if (key.isEmpty() || counted.contains(key)) {
					continue;
				}
				if (ids.contains(key) || bases.stream().anyMatch(base -> key.equals(base)
						|| key.startsWith(base + "_") && key.substring(base.length() + 1).matches("\\d+"))) {
					counted.add(key);
					total += kill.getValue();
				}
			}
		}
		return total;
	}

	private static String letters(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	// ---- collections and minions ---------------------------------------------------------------

	/** What everybody on the profile has collected together. */
	private static Map<String, Double> collected(PvAnalysis.Data data) {
		Map<String, Double> collected = new HashMap<>();
		for (JsonObject one : data.details.members()) {
			for (Map.Entry<String, JsonElement> entry : obj(one, "collection").entrySet()) {
				if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
					collected.merge(entry.getKey(), entry.getValue().getAsDouble(), Double::sum);
				}
			}
		}
		return collected;
	}

	private static void collections(PvAnalysis.Data data, PvAnalysis.Area area) {
		Map<String, Double> collected = collected(data);
		double earned = 0;
		double max = 0;
		for (Map.Entry<String, JsonElement> category : data.extras.collections().entrySet()) {
			if (!category.getValue().isJsonObject()) {
				continue;
			}
			JsonObject group = category.getValue().getAsJsonObject();
			List<PvAnalysis.Entry> entries = area.group(str(group, "name").isEmpty() ? name(category.getKey()) : str(group, "name"));
			for (Map.Entry<String, JsonElement> item : obj(group, "items").entrySet()) {
				if (!item.getValue().isJsonObject()) {
					continue;
				}
				JsonObject collection = item.getValue().getAsJsonObject();
				double have = collected.getOrDefault(item.getKey(), 0.0);
				int reached = 0;
				int tiers = 0;
				boolean open = false;
				for (JsonElement element : arr(collection, "tiers")) {
					JsonObject tier = element.getAsJsonObject();
					double needed = num(tier, "amountRequired");
					if (needed <= 0) {
						continue;
					}
					tiers++;
					double xp = 0;
					for (String unlock : strings(arr(tier, "unlocks"))) {
						Matcher matcher = SKYBLOCK_XP.matcher(unlock);
						if (matcher.find()) {
							xp += Math.max(0, Double.parseDouble(matcher.group(1).replace(",", "")));
						}
					}
					max += xp;
					open |= have < needed;
					if (!open) {
						reached++;
						earned += xp;
					}
				}
				int most = Math.max((int) num(collection, "maxTiers"), tiers);
				entries.add(new PvAnalysis.Entry(str(collection, "name").isEmpty() ? name(item.getKey()) : str(collection, "name"),
						most > 0 ? clamp((double) reached / most) : 0, "Tier " + reached + "/" + most + " (" + number(have) + ")"));
			}
			entries.sort(java.util.Comparator.comparing(PvAnalysis.Entry::name));
		}
		area.metric("Collection tiers", earned, max, max);
	}

	/** The tiers of every minion that somebody on the profile has crafted. */
	static Map<String, Set<Integer>> craftedMinions(PvAnalysis.Data data) {
		Map<String, Set<Integer>> crafted = new HashMap<>();
		for (JsonObject one : data.details.members()) {
			for (String minion : strings(arr(obj(one, "player_data"), "crafted_generators"))) {
				int split = minion.lastIndexOf('_');
				if (split > 0 && minion.substring(split + 1).matches("\\d{1,3}")) {
					crafted.computeIfAbsent(minion.substring(0, split), id -> new HashSet<>()).add(Integer.parseInt(minion.substring(split + 1)));
				}
			}
		}
		return crafted;
	}

	private static void minions(PvAnalysis.Data data, PvAnalysis.Area area) {
		Map<String, Set<Integer>> crafted = craftedMinions(data);
		int[] worth = {0, 1, 1, 1, 1, 1, 1, 2, 3, 4, 6, 12, 24};
		double earned = 0;
		double max = 0;
		for (JsonElement element : arr(lists(), "minions")) {
			JsonArray category = element.getAsJsonArray(); // category, {minion: highest tier}
			List<PvAnalysis.Entry> entries = area.group(name(category.get(0).getAsString()) + " minions");
			for (Map.Entry<String, JsonElement> minion : category.get(1).getAsJsonObject().entrySet()) {
				int highest = minion.getValue().getAsInt();
				Set<Integer> have = crafted.getOrDefault(minion.getKey(), Set.of());
				for (int tier : have) {
					earned += tier > 0 && tier < worth.length ? worth[tier] : 0;
				}
				for (int tier = 1; tier <= highest && tier < worth.length; tier++) {
					max += worth[tier];
				}
				int best = have.stream().mapToInt(Integer::intValue).max().orElse(0);
				long within = have.stream().filter(tier -> tier <= highest).count();
				entries.add(new PvAnalysis.Entry(name(minion.getKey()), highest > 0 ? clamp((double) within / highest) : 0,
						"Tier " + best + "/" + highest));
			}
			entries.sort(java.util.Comparator.comparing(PvAnalysis.Entry::name));
		}
		area.metric("Crafted minion tiers", earned, max, max);
	}

	// ---- museum --------------------------------------------------------------------------------

	/** The id the museum list uses for an item. */
	static String museumId(JsonObject items, String text) {
		String upper = text.trim().toUpperCase(Locale.ROOT);
		JsonObject renamed = obj(items, "mapped_ids");
		return has(renamed, upper) ? str(renamed, upper) : upper;
	}

	/** Everything that counts as donated by somebody on the profile. */
	static Set<String> donated(JsonObject items, JsonObject museum) {
		java.util.function.UnaryOperator<String> id = text -> museumId(items, text);
		Set<String> donated = new LinkedHashSet<>();
		for (Map.Entry<String, JsonElement> member : museum.entrySet()) {
			if (member.getValue().isJsonObject()) {
				obj(member.getValue().getAsJsonObject(), "items").keySet().stream().filter(key -> !key.isBlank())
						.forEach(key -> donated.add(id.apply(key)));
			}
		}
		// a donated item also counts for the weaker ones it was made from
		JsonObject children = obj(items, "children");
		for (String one : new ArrayList<>(donated)) {
			Set<String> seen = new HashSet<>();
			String at = one;
			while (seen.add(at) && has(children, at)) {
				at = id.apply(str(children, at));
				donated.add(at);
			}
		}
		return donated;
	}

	private static void museum(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject items = data.extras.museumItems();
		java.util.function.UnaryOperator<String> id = text -> museumId(items, text);
		Set<String> donated = donated(items, data.extras.museum());
		JsonObject worth = obj(items, "itemToXp");
		double earned = 0;
		double max = 0;
		for (String category : strings(arr(items, "category_order"))) {
			Set<String> wanted = new LinkedHashSet<>();
			strings(arr(obj(items, "categories"), category)).stream().filter(key -> !key.isBlank()).forEach(key -> wanted.add(id.apply(key)));
			if (wanted.isEmpty()) {
				continue;
			}
			String title = str(obj(items, "category_names"), category);
			List<PvAnalysis.Entry> entries = area.group(title.isEmpty() ? name(category) : title);
			List<PvAnalysis.Entry> given = new ArrayList<>();
			for (String item : wanted) {
				double xp = num(worth, item);
				max += xp;
				if (donated.contains(item)) {
					earned += xp;
					given.add(new PvAnalysis.Entry(name(item), 1, "Donated"));
				} else {
					entries.add(new PvAnalysis.Entry(name(item), 0, "+" + number(xp) + " XP"));
				}
			}
			entries.sort(java.util.Comparator.comparing(PvAnalysis.Entry::name));
			entries.addAll(given);
		}
		area.metric("Donations", earned, max, max);
	}

	// ---- the Rift ------------------------------------------------------------------------------

	private static void rift(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject rift = obj(data.member, "rift");
		List<String> cats = strings(arr(obj(rift, "dead_cats"), "found_cats"));
		List<String> eyes = strings(arr(obj(rift, "wither_cage"), "killed_eyes"));
		JsonObject lagoon = obj(rift, "black_lagoon");
		int charms = cats.size() + eyes.size();
		if (bool(lagoon, "delivered_science_paper") && bool(lagoon, "received_science_paper") && bool(lagoon, "talked_to_edwin")) {
			charms++;
		}
		if (num(obj(rift, "wizard_tower"), "wizard_quest_step") >= 4) {
			charms++;
		}
		charms = Math.min(charms, 8);
		area.metric("Timecharms", charms, 8, 800);
		area.group("Timecharms").add(progress("Timecharms", charms, 8));

		int finished = 0;
		int all = 0;
		for (JsonElement element : arr(lists(), "riftTasks")) {
			JsonArray zone = element.getAsJsonArray(); // area, tasks
			List<PvAnalysis.Entry> entries = area.group(zone.get(0).getAsString());
			for (JsonElement one : zone.get(1).getAsJsonArray()) {
				JsonObject task = one.getAsJsonObject();
				String value = str(task, "value");
				boolean complete = switch (str(task, "type")) {
					case "objective" -> data.objective(str(task, "id"));
					case "riftDeadCat" -> cats.contains(value) || value.equals("eight") && cats.contains("eighth")
							|| value.equals("eighth") && cats.contains("eight");
					case "witherEye" -> eyes.contains(value);
					case "riftFlag" -> set(rift, str(task, "path"));
					default -> false;
				};
				all++;
				finished += complete ? 1 : 0;
				entries.add(done(str(task, "label"), complete));
			}
		}
		area.metric("Rift guide", finished, all, 3 * all);
	}

	/** True if the value at this path ("enigma.bought_cloak") is set. */
	private static boolean set(JsonObject from, String path) {
		JsonElement at = from;
		for (String step : path.split("\\.")) {
			at = at != null && at.isJsonObject() ? at.getAsJsonObject().get(step) : null;
		}
		if (at == null || at.isJsonNull()) {
			return false;
		}
		if (!at.isJsonPrimitive()) {
			return true;
		}
		var value = at.getAsJsonPrimitive();
		return value.isBoolean() ? value.getAsBoolean() : value.isNumber() ? value.getAsDouble() != 0 : !value.getAsString().isEmpty();
	}

	// ---- farming -------------------------------------------------------------------------------

	private static void farming(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject member = data.member;
		JsonObject own = first(obj(member, "garden_player_data"), obj(member, "garden"));
		JsonObject garden = data.extras.garden();
		boolean known = garden.size() > 0;
		JsonObject contest = obj(member, "jacobs_contest");
		List<PvAnalysis.Entry> overview = area.group("Garden");
		JsonArray crops = arr(lists(), "crops");
		if (known) {
			double xp = num(garden, "garden_experience");
			JsonArray levels = arr(lists(), "gardenLevels");
			int level = 0;
			for (int i = levels.size() - 1; i >= 0 && level == 0; i--) {
				if (xp > 0 && xp >= levels.get(i).getAsDouble()) {
					level = i;
				}
			}
			area.metric("Garden level", Math.max(0, level - 1), 14, 140);
			overview.add(progress("Garden level", level, 15));
			int plots = (int) num(lists(), "plots");
			int unlocked = arr(garden, "unlocked_plots_ids").size();
			area.metric("Plots", unlocked, plots, plots * 5);
			overview.add(progress("Plots unlocked", unlocked, plots));
			JsonObject commissions = obj(garden, "commission_data");
			double visitors = has(garden, "unique_visitors") ? num(garden, "unique_visitors") : num(commissions, "unique_npcs_served");
			steps(area, overview, "Visitor milestones", visitors, arr(lists(), "visitorSteps"), 3);
			steps(area, overview, "Commission milestones", num(commissions, "total_completed"), arr(lists(), "commissionSteps"), 3);
		}
		JsonObject perks = obj(contest, "perks");
		if (has(perks, "farming_level_cap")) {
			area.metric("Anita level cap", num(perks, "farming_level_cap"), 10, 100);
			overview.add(progress("Anita level cap", num(perks, "farming_level_cap"), 10));
		}
		if (has(perks, "double_drops")) {
			area.metric("Anita extra fortune", num(perks, "double_drops"), 15, 150);
			overview.add(progress("Anita extra fortune", num(perks, "double_drops"), 15));
		}
		if (known) {
			JsonObject composter = obj(obj(garden, "composter_data"), "upgrades");
			if (garden.has("composter_data")) {
				List<PvAnalysis.Entry> entries = area.group("Composter upgrades");
				double sum = 0;
				for (String key : new String[]{"speed", "multi_drop", "fuel_cap", "organic_matter_cap", "cost_reduction"}) {
					sum += clamp(num(composter, key) / 25);
					entries.add(progress(name(key), num(composter, key), 25));
				}
				area.metric("Composter", sum, 5, 305);
			}
			List<PvAnalysis.Entry> entries = area.group("Crop upgrades");
			double sum = 0;
			for (JsonElement element : crops) {
				JsonArray crop = element.getAsJsonArray(); // id, name
				double level = num(obj(garden, "crop_upgrade_levels"), crop.get(0).getAsString());
				sum += clamp(level / 9);
				entries.add(progress(crop.get(1).getAsString(), level, 9));
			}
			area.metric("Crop upgrades", sum, crops.size(), 9 * crops.size());
		}
		medals(area, contest, crops);
		milestones(data, area, garden, own);
		if (known) {
			JsonObject upgrades = first(obj(garden, "garden_upgrades"), obj(own, "garden_upgrades"), obj(member, "garden_upgrades"));
			List<PvAnalysis.Entry> entries = area.group("Greenhouse upgrades");
			double sum = 0;
			int count = 0;
			double highest = 0;
			for (Map.Entry<String, JsonElement> upgrade : obj(lists(), "greenhouse").entrySet()) {
				double level = has(upgrades, upgrade.getKey()) ? num(upgrades, upgrade.getKey())
						: num(upgrades, upgrade.getKey().toLowerCase(Locale.ROOT));
				double cap = upgrade.getValue().getAsDouble();
				sum += clamp(level / cap);
				count++;
				highest += cap;
				entries.add(progress(name(upgrade.getKey()), level, cap));
			}
			area.metric("Greenhouse upgrades", sum, count, 5 * highest);

			JsonObject chips = first(obj(member, "garden_chips"), obj(obj(member, "player_data"), "garden_chips"),
					obj(own, "garden_chips"), obj(garden, "garden_chips"));
			List<PvAnalysis.Entry> owned = area.group("Garden chips");
			int have = 0;
			for (Map.Entry<String, JsonElement> chip : chips.entrySet()) {
				boolean unlocked = num(chips, chip.getKey()) > 0;
				have += unlocked ? 1 : 0;
				owned.add(done(name(chip.getKey()), unlocked));
			}
			area.metric("Garden chips", have, chips.size(), chips.size());

			JsonArray analysed = own.has("analyzed_greenhouse_crops") ? arr(own, "analyzed_greenhouse_crops")
					: arr(garden, "analyzed_greenhouse_crops");
			steps(area, overview, "Greenhouse crops analysed", analysed.size(), arr(lists(), "analyzedSteps"), 15);
		}
	}

	/** A milestone track: how many of its steps are reached; every step is worth the same XP. */
	private static void steps(PvAnalysis.Area area, List<PvAnalysis.Entry> entries, String label, double count, JsonArray steps, int worth) {
		int reached = 0;
		for (JsonElement step : steps) {
			reached += count >= step.getAsDouble() ? 1 : 0;
		}
		area.metric(label, reached, steps.size(), worth * steps.size());
		entries.add(new PvAnalysis.Entry(label, steps.isEmpty() ? 0 : (double) reached / steps.size(),
				reached + "/" + steps.size() + " (" + number(count) + ")"));
	}

	/** Gold medals of the farming contests, one per crop. */
	private static void medals(PvAnalysis.Area area, JsonObject contest, JsonArray crops) {
		Map<String, Integer> ranks = Map.of("bronze", 1, "silver", 2, "gold", 3, "platinum", 4, "diamond", 5);
		JsonObject named = obj(lists(), "medalCrops");
		Map<String, String> best = new HashMap<>();
		java.util.function.BiConsumer<String, String> note = (crop, medal) -> {
			String name = named.has(crop) ? str(named, crop) : crop;
			if (ranks.containsKey(medal) && ranks.get(medal) > ranks.getOrDefault(best.getOrDefault(name, ""), 0)) {
				best.put(name, medal);
			}
		};
		for (String medal : new String[]{"bronze", "silver", "gold", "platinum", "diamond"}) {
			strings(arr(obj(contest, "unique_brackets"), medal)).forEach(crop -> note.accept(crop, medal));
		}
		for (Map.Entry<String, JsonElement> one : obj(contest, "contests").entrySet()) {
			if (one.getKey().contains(":") && one.getValue().isJsonObject()) {
				String[] parts = one.getKey().split(":", 3);
				note.accept(parts.length > 2 ? parts[2] : "", str(one.getValue().getAsJsonObject(), "claimed_medal"));
			}
		}
		long golds = best.values().stream().filter(medal -> ranks.get(medal) >= 3).count();
		for (String key : new String[]{"unique_golds2", "unique_golds"}) {
			if (contest.has(key)) {
				golds = (long) num(contest, key);
				break;
			}
		}
		List<PvAnalysis.Entry> entries = area.group("Contest medals");
		for (JsonElement element : crops) {
			String crop = element.getAsJsonArray().get(1).getAsString();
			String medal = best.get(crop);
			entries.add(new PvAnalysis.Entry(crop, medal == null ? 0 : clamp(ranks.get(medal) / 3.0), medal == null ? "No medal" : name(medal)));
		}
		if (!crops.isEmpty()) {
			area.metric("Gold medals", Math.max(0, Math.min(13, golds)), 13, 10 * crops.size());
		}
	}

	private static void milestones(PvAnalysis.Data data, PvAnalysis.Area area, JsonObject garden, JsonObject own) {
		JsonObject counted = first(obj(garden, "resources_collected"), obj(own, "resources_collected"));
		Map<String, Double> collected = new HashMap<>();
		if (counted.size() > 0) {
			counted.keySet().forEach(key -> collected.put(key, num(counted, key)));
		} else {
			collected.putAll(collected(data));
		}
		if (collected.isEmpty()) {
			return;
		}
		JsonObject ids = obj(lists(), "cropIds");
		List<PvAnalysis.Entry> entries = area.group("Crop milestones");
		int earned = 0;
		int max = 0;
		for (Map.Entry<String, JsonElement> crop : obj(lists(), "cropMilestones").entrySet()) {
			double have = Math.max(0, collected.getOrDefault(ids.has(crop.getKey()) ? str(ids, crop.getKey()) : crop.getKey(), 0.0));
			JsonArray tiers = crop.getValue().getAsJsonArray();
			double needed = 0;
			int tier = 0;
			for (JsonElement step : tiers) {
				needed += step.getAsDouble();
				if (have < needed) {
					break;
				}
				tier++;
			}
			earned += tier;
			max += tiers.size();
			entries.add(progress(name(crop.getKey()), tier, tiers.size()));
		}
		area.metric("Crop milestones", earned, max, max);
	}

	// ---- foraging ------------------------------------------------------------------------------

	private static void foraging(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject member = data.member;
		JsonObject foraging = obj(member, "foraging");
		JsonObject player = obj(member, "player_data");
		JsonObject tree = obj(member, "skill_tree");
		JsonObject core = first(obj(member, "foraging_core"), obj(player, "foraging_core"), obj(foraging, "foraging_core"));
		JsonObject gifts = first(obj(member, "tree_gifts"), obj(player, "tree_gifts"), obj(foraging, "tree_gifts"),
				obj(obj(player, "foraging"), "tree_gifts"));

		int tier = 0;
		if (has(obj(tree, "experience"), "foraging")) {
			JsonArray levels = arr(lists(), "forestXp");
			double xp = num(obj(tree, "experience"), "foraging");
			tier = 1;
			while (tier < levels.size() && xp >= levels.get(tier).getAsDouble()) {
				tier++;
			}
		}
		JsonArray tierWorth = arr(lists(), "forestTiers");
		double tierXp = sum(tierWorth, tier);
		// all whispers ever earned; older data keeps the unspent and the spent ones apart
		JsonObject forest = obj(obj(core, "whispers"), "forest");
		double whispers = whisperXp(has(forest, "total") ? num(forest, "total")
				: num(core, "forests_whispers") + num(core, "forests_whispers_spent"));
		double desert = whisperXp(num(obj(obj(core, "whispers"), "desert"), "total"));
		double center = num(obj(obj(tree, "nodes"), "foraging"), "center_of_the_forest");
		JsonArray centerWorth = arr(lists(), "forestCenter");
		double centerXp = sum(centerWorth, (int) center);

		int milestones = 0;
		JsonArray giftSteps = arr(lists(), "giftSteps");
		for (String kind : new String[]{"FIG", "MANGROVE", "HELIX"}) {
			double given = has(gifts, kind) ? num(gifts, kind) : num(gifts, kind.toLowerCase(Locale.ROOT));
			int reached = 0;
			for (int i = 0; i < giftSteps.size(); i++) {
				if (given >= giftSteps.get(i).getAsDouble()) {
					reached = i + 1;
				}
			}
			JsonObject claimed = obj(gifts, "milestone_tier_claimed");
			milestones += Math.max(reached, (int) (has(claimed, kind) ? num(claimed, kind) : num(claimed, kind.toLowerCase(Locale.ROOT))));
		}
		milestones = Math.max(0, Math.min(21, milestones));

		double tierMax = sum(tierWorth, tierWorth.size());
		double centerMax = sum(centerWorth, centerWorth.size());
		double earned = tierXp + whispers + desert + centerXp + 4 * milestones;
		double max = tierMax + 2 * 620 + centerMax + 84;
		List<PvAnalysis.Entry> entries = area.group("Heart of the Forest (SkyBlock XP)");
		entries.add(progress("Tiers", tierXp, tierMax));
		entries.add(progress("Forest whispers", whispers, 620));
		entries.add(progress("Desert whispers", desert, 620));
		entries.add(progress("Center of the Forest", centerXp, centerMax));
		entries.add(progress("Tree gift milestones", 4 * milestones, 84));

		if (member.has("safari")) {
			JsonObject safari = obj(member, "safari");
			JsonArray captureSteps = arr(lists(), "safariSteps");
			List<PvAnalysis.Entry> biomes = area.group("Safari (SkyBlock XP)");
			double safariXp = 0;
			for (JsonElement element : arr(lists(), "safariBiomes")) {
				JsonArray biome = element.getAsJsonArray(); // id, name
				String id = biome.get(0).getAsString();
				double captures = Math.max(0, num(obj(safari, "biome_captures"), id));
				int reached = 0;
				for (JsonElement step : captureSteps) {
					reached += captures >= step.getAsDouble() ? 1 : 0;
				}
				JsonObject claimed = obj(safari, "milestone_claimed_tiers");
				int taken = has(claimed, id) ? (int) Math.max(0, Math.min(captureSteps.size(), num(claimed, id))) : reached;
				int milestone = Math.max(reached, taken);
				double xp = milestone * (milestone + 1) / 2.0;
				safariXp += xp;
				biomes.add(progress(biome.get(1).getAsString(), xp, 55));
			}
			earned += safariXp;
			max += 220;
		}
		area.metric("Foraging tasks", earned, max, max);
	}

	/** The sum of the first "count" values. */
	private static double sum(JsonArray values, int count) {
		double sum = 0;
		for (int i = 0; i < Math.min(count, values.size()); i++) {
			sum += values.get(i).getAsDouble();
		}
		return sum;
	}

	/** SkyBlock XP of whispers: 1 for every 2,400 up to 600,000, then slower up to 620 at 12.5 million. */
	private static double whisperXp(double whispers) {
		double counted = Math.max(0, Math.min(12_500_000, whispers));
		if (counted <= 600_000) {
			return Math.floor(counted / 2400);
		}
		return Math.max(0, Math.min(620, 250 + Math.floor(Math.log(counted / 600_000) / Math.log(12_500_000.0 / 600_000) * 370)));
	}

	// ---- events --------------------------------------------------------------------------------

	private static void events(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject member = data.member;
		JsonObject leveling = obj(member, "leveling");
		JsonObject easter = obj(obj(member, "events"), "easter");
		area.available = data.hasTasks || easter.size() > 0;
		List<PvAnalysis.Entry> overview = area.group("Events");
		if (data.hasTasks && has(leveling, "mining_fiesta_ores_mined")) {
			area.metric("Mining Fiesta", num(leveling, "mining_fiesta_ores_mined"), 1_000_000, 200);
			overview.add(progress("Mining Fiesta ores", num(leveling, "mining_fiesta_ores_mined"), 1_000_000));
		}
		if (data.hasTasks && has(leveling, "fishing_festival_sharks_killed")) {
			area.metric("Fishing Festival", num(leveling, "fishing_festival_sharks_killed"), 5000, 100);
			overview.add(progress("Fishing Festival sharks", num(leveling, "fishing_festival_sharks_killed"), 5000));
		}
		if (data.hasTasks) {
			List<PvAnalysis.Entry> spooky = area.group("Spooky Festival");
			double earned = 0;
			double max = 0;
			for (Map.Entry<String, JsonElement> task : obj(lists(), "spooky").entrySet()) {
				double worth = task.getValue().getAsDouble();
				max += worth;
				earned += data.tasks.contains(task.getKey()) ? worth : 0;
				spooky.add(done(name(task.getKey().replace("SPOOKY_FESTIVAL_", "")), data.tasks.contains(task.getKey())));
			}
			area.metric("Spooky Festival", earned, max, max);
		}
		if (has(easter, "chocolate_level")) {
			area.metric("Chocolate Factory prestige", Math.max(0, num(easter, "chocolate_level") - 1), 5, 125);
			overview.add(progress("Chocolate Factory prestige", num(easter, "chocolate_level"), 6));
		}
		JsonArray rabbits = arr(lists(), "rabbits");
		List<PvAnalysis.Entry> found = area.group("Mythic and divine rabbits");
		int have = 0;
		for (JsonElement element : rabbits) {
			JsonArray rabbit = element.getAsJsonArray(); // id, name
			boolean collected = num(obj(easter, "rabbits"), rabbit.get(0).getAsString()) > 0;
			have += collected ? 1 : 0;
			found.add(done(rabbit.get(1).getAsString(), collected));
		}
		area.metric("Rare rabbits", have, rabbits.size(), 10 * rabbits.size());

		// the gold medals are worked out like in the farming area
		PvAnalysis.Area medals = new PvAnalysis.Area();
		medals(medals, obj(member, "jacobs_contest"), arr(lists(), "crops"));
		if (!medals.metrics.isEmpty()) {
			double golds = medals.metrics.getFirst().value();
			area.metric("Farming contest gold medals", golds, 1, 130);
			overview.add(progress("Crops with a gold medal", Math.round(golds * 13), 13));
		}
		if (data.hasTasks) {
			JsonArray stews = arr(lists(), "stews");
			List<PvAnalysis.Entry> eaten = area.group("Year of the Witch stews");
			strings(stews).forEach(id -> eaten.add(done(name(id.replace("YOTW_STEW_", "")), data.tasks.contains(id))));
			area.metric("Year of the Witch", data.finished(stews), stews.size(), 105);

			JsonArray weights = arr(lists(), "essenceWeights");
			double shares = 0;
			int shops = 0;
			double worth = 0;
			for (JsonElement element : arr(lists(), "perkShops")) {
				JsonArray shop = element.getAsJsonArray(); // name, task prefix, [upgrade, highest level]
				List<PvAnalysis.Entry> entries = area.group(shop.get(0).getAsString());
				double levels = 0;
				double highest = 0;
				for (JsonElement one : shop.get(2).getAsJsonArray()) {
					JsonArray upgrade = one.getAsJsonArray();
					int cap = upgrade.get(1).getAsInt();
					int level = Math.max(0, Math.min(cap, data.taskLevels.getOrDefault(shop.get(1).getAsString() + upgrade.get(0).getAsString(), 0)));
					levels += level;
					highest += cap;
					worth += sum(weights, cap);
					entries.add(progress(name(upgrade.get(0).getAsString()), level, cap));
				}
				if (highest > 0) {
					shares += clamp(levels / highest);
					shops++;
				}
			}
			area.metric("Perk shops", shares, shops, worth);
		}
	}
}
