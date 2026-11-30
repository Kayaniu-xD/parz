package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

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
 * The areas of the Profile Analysis that follow from the profile alone: skills, slayers, dungeons, pets, accessories,
 * powers, mining, fishing, the Crimson Isle, the essence shop, harp songs, contacts, consumables, objectives and the
 * general tasks.
 */
final class PvAreas {
	private PvAreas() {
	}

	static void register(PvAnalysis.Data data, Map<String, Consumer<PvAnalysis.Area>> areas) {
		JsonObject member = data.member;
		areas.put("skills", area -> skills(data, area));
		areas.put("slayers", area -> slayers(data, area));
		areas.put("dungeons", area -> dungeons(data, area));
		areas.put("pets", area -> {
			area.available = member.has("pets_data");
			pets(data, area);
		});
		areas.put("accessories", area -> {
			area.available = member.has("accessory_bag_storage");
			accessories(data, area);
		});
		areas.put("powers", area -> {
			area.available = member.has("accessory_bag_storage");
			powers(data, area);
		});
		areas.put("mining", area -> {
			area.available = member.has("mining_core") || member.has("skill_tree");
			mining(data, area);
		});
		areas.put("fishing", area -> {
			area.available = member.has("trophy_fish");
			fishing(data, area);
		});
		areas.put("crimson", area -> {
			area.available = member.has("nether_island_player_data");
			crimson(data, area);
		});
		areas.put("essence", area -> {
			area.available = data.hasTasks;
			essence(data, area);
		});
		areas.put("harp", area -> harp(data, area));
		areas.put("abiphone", area -> {
			area.available = data.hasTasks || obj(obj(member, "nether_island_player_data"), "abiphone").has("active_contacts");
			abiphone(data, area);
		});
		areas.put("consumables", area -> consumables(data, area));
		areas.put("objectives", area -> {
			area.available = member.has("objectives");
			objectives(data, area);
		});
		areas.put("general", area -> general(data, area));
	}

	private static void skills(PvAnalysis.Data data, PvAnalysis.Area area) {
		double sum = 0;
		int count = 0;
		double weight = 0;
		List<PvAnalysis.Entry> entries = area.group("Skills");
		for (PvSummary.Progress skill : data.summary.skills()) {
			int cap = data.summary.skillCaps().getOrDefault(skill.key(), 0);
			if (cap <= 0) {
				continue;
			}
			sum += clamp((double) skill.level() / cap);
			count++;
			for (int level = 1; level <= cap; level++) {
				weight += level <= 10 ? 5 : level <= 25 ? 10 : level <= 50 ? 20 : 30;
			}
			entries.add(progress(name(skill.key()), skill.level(), cap));
		}
		area.metric("Skill levels", sum, count, weight);
	}

	private static void slayers(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonArray weights = arr(lists(), "slayerWeights");
		double sum = 0;
		double weight = 0;
		List<PvAnalysis.Entry> entries = area.group("Slayers");
		for (PvSummary.Progress slayer : data.summary.slayers()) {
			int max = slayer.key().equals("vampire") ? 5 : 9;
			sum += clamp((double) slayer.level() / max);
			for (int i = 0; i < max && i < weights.size(); i++) {
				weight += weights.get(i).getAsDouble();
			}
			entries.add(progress(name(slayer.key()), slayer.level(), max));
		}
		area.metric("Slayer levels", sum, data.summary.slayers().size(), weight);
	}

	private static void dungeons(PvAnalysis.Data data, PvAnalysis.Area area) {
		PvSummary summary = data.summary;
		area.metric("Catacombs level", summary.catacombs(), 50, 1220);
		List<PvAnalysis.Entry> levels = area.group("Levels (up to 50)");
		levels.add(progress("Catacombs", summary.catacombs(), 50));
		double classes = 0;
		for (PvSummary.Progress one : summary.classes()) {
			classes += clamp(one.level() / 50.0);
			levels.add(progress(name(one.key()), one.level(), 50));
		}
		area.metric("Class levels", classes, summary.classes().size(), 200 * summary.classes().size());

		List<PvAnalysis.Entry> floors = area.group("Floors");
		int normal = 0;
		for (PvDetails.Floor floor : data.details.floors()) {
			if (floor.floor() > 0) {
				normal += floor.runs() > 0 ? 1 : 0;
				floors.add(done("Floor " + floor.floor(), floor.runs() > 0));
			}
		}
		List<PvAnalysis.Entry> masters = area.group("Master Mode");
		int master = 0;
		for (PvDetails.Floor floor : data.details.masterFloors()) {
			master += floor.runs() > 0 ? 1 : 0;
			masters.add(done("Master Floor " + floor.floor(), floor.runs() > 0));
		}
		area.metric("Floors completed", normal, 7, 190);
		area.metric("Master floors completed", master, 7, 350);
	}

	private static void pets(PvAnalysis.Data data, PvAnalysis.Area area) {
		List<String> types = PvAnalysis.petTypes(data.summary.gameMode().equalsIgnoreCase("bingo"));
		Set<String> owned = PvAnalysis.collectedPets(data.details.pets());
		List<PvAnalysis.Entry> missing = area.group("Missing pets");
		List<PvAnalysis.Entry> have = area.group("Collected pets");
		for (String type : types) {
			(owned.contains(type) ? have : missing).add(done(PvPets.name(type), owned.contains(type)));
		}
		area.metric("Pets collected", have.size(), types.size(), 6 * types.size());
	}

	private static void accessories(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject bag = obj(data.member, "accessory_bag_storage");
		List<PvAnalysis.Entry> entries = area.group("Accessory bag");
		double power = data.reference.magicalPower();
		if (has(bag, "highest_magical_power")) {
			area.metric("Magical power", num(bag, "highest_magical_power"), power, power);
			entries.add(progress("Highest magical power", num(bag, "highest_magical_power"), power));
		}
		// bag upgrades gave XP until the update of 2026-11-17, so they no longer count
	}

	/** The unlocked powers, as lower case letters and digits. */
	static Set<String> unlockedPowers(JsonObject member) {
		Set<String> unlocked = new HashSet<>();
		strings(arr(obj(member, "accessory_bag_storage"), "unlocked_powers")).forEach(power -> unlocked.add(letters(power)));
		return unlocked;
	}

	private static void powers(PvAnalysis.Data data, PvAnalysis.Area area) {
		Set<String> unlocked = unlockedPowers(data.member);
		JsonArray powers = arr(lists(), "powers");
		List<PvAnalysis.Entry> entries = area.group("Power stones");
		int have = 0;
		for (JsonElement element : powers) {
			JsonArray power = element.getAsJsonArray(); // name, the item that unlocks it
			boolean has = unlocked.contains(letters(power.get(0).getAsString())) || unlocked.contains(letters(power.get(1).getAsString()));
			have += has ? 1 : 0;
			entries.add(done(power.get(0).getAsString(), has));
		}
		area.metric("Powers unlocked", have, powers.size(), 15 * powers.size());
	}

	private static String letters(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	private static void mining(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject core = obj(data.member, "mining_core");
		JsonObject glacite = obj(data.member, "glacite_player_data");
		List<PvAnalysis.Entry> parts = area.group("Progress (each counts the same)");
		parts.add(progress("Mithril powder", powder(core, "mithril"), 12_500_000));
		parts.add(progress("Gemstone powder", powder(core, "gemstone"), 20_000_000));
		parts.add(progress("Glacite powder", powder(core, "glacite"), 20_000_000));
		parts.add(progress("Nucleus runs", num(obj(obj(data.member, "leveling"), "completions"), "NUCLEUS_RUNS"), 50));
		parts.add(progress("Fossils donated", arr(glacite, "fossils_donated").size(), 8));

		// the corpse milestone: the highest tier reached and how far the next one is
		JsonObject looted = obj(glacite, "corpses_looted");
		JsonArray tiers = arr(lists(), "corpses");
		int reached = 0;
		for (int i = 0; i < tiers.size(); i++) {
			if (needs(tiers.get(i)).entrySet().stream().allMatch(need -> num(looted, need.getKey()) >= need.getValue().getAsDouble())) {
				reached = i + 1;
			}
		}
		double next = reached >= tiers.size() ? 0 : needs(tiers.get(reached)).entrySet().stream()
				.mapToDouble(need -> clamp(num(looted, need.getKey()) / need.getValue().getAsDouble())).min().orElse(1);
		parts.add(new PvAnalysis.Entry("Corpse milestone", tiers.isEmpty() ? 0 : clamp((reached + next) / tiers.size()),
				reached + " / " + tiers.size()));

		int commissions = 0;
		List<String> tutorial = strings(arr(obj(data.member, "objectives"), "tutorial"));
		for (int tier = 6; tier >= 1 && commissions == 0; tier--) {
			if (tutorial.contains("commission_milestone_reward_skyblock_xp_tier_" + tier)) {
				commissions = tier;
			}
		}
		parts.add(progress("Commission milestone", commissions, 6));
		parts.add(progress("Ores mined for the rock pet", num(obj(obj(obj(data.member, "player_stats"), "pets"), "milestone"), "ores_mined"),
				250_000));

		JsonObject tree = obj(data.member, "skill_tree");
		JsonObject nodes = obj(obj(tree, "nodes"), "mining");
		if (has(nodes, "core_of_the_mountain")) {
			parts.add(progress("Core of the Mountain", num(nodes, "core_of_the_mountain"), 10));
		}
		JsonObject experience = obj(tree, "experience");
		if (has(experience, "mining") || has(core, "experience")) {
			double xp = has(experience, "mining") ? num(experience, "mining") : num(core, "experience");
			double[] levels = {0, 3000, 12000, 37000, 97000, 197000, 347000, 557000, 847000, 1247000};
			int tier = 1;
			while (tier < levels.length && xp >= levels[tier]) {
				tier++;
			}
			parts.add(progress("Heart of the Mountain tier", tier, 10));
		}
		double weight = 4752;
		for (JsonElement tier : tiers) {
			weight += tier.getAsJsonArray().get(0).getAsDouble();
		}
		area.metric("Heart of the Mountain progress", parts.stream().mapToDouble(PvAnalysis.Entry::value).sum(), parts.size(), weight);
	}

	/** The corpses a milestone tier asks for (a tier is stored as [XP, {corpse: count}]). */
	private static JsonObject needs(JsonElement tier) {
		return tier.getAsJsonArray().get(1).getAsJsonObject();
	}

	/** All powder of a kind, counted the way the website counts it. */
	private static double powder(JsonObject core, String kind) {
		return has(core, "powder_" + kind) ? num(core, "powder_" + kind)
				: num(core, "powder_" + kind + "_total") + num(core, "powder_spent_" + kind);
	}

	private static void fishing(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject catches = obj(data.member, "trophy_fish");
		Set<String> fish = new java.util.LinkedHashSet<>(strings(arr(lists(), "trophyFish")));
		Set<String> caught = new HashSet<>();
		for (Map.Entry<String, JsonElement> entry : catches.entrySet()) {
			String key = entry.getKey();
			if (entry.getValue().isJsonPrimitive() && key.matches(".+_(bronze|silver|gold|diamond)")
					&& entry.getValue().getAsDouble() > 0) {
				caught.add(key);
				fish.add(key.substring(0, key.lastIndexOf('_')));
			}
		}
		List<PvAnalysis.Entry> entries = area.group("Trophy fish (tiers caught)");
		for (String one : fish) {
			int tiers = 0;
			for (String tier : new String[]{"bronze", "silver", "gold", "diamond"}) {
				tiers += caught.contains(one + "_" + tier) ? 1 : 0;
			}
			entries.add(progress(name(one), tiers, 4));
		}
		area.metric("Trophy fish tiers", caught.size(), 72, 1080);
	}

	private static void crimson(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject nether = obj(data.member, "nether_island_player_data");
		double barbarian = Math.min(12, Math.floor(Math.max(0, num(nether, "barbarians_reputation")) / 1000));
		double mage = Math.min(12, Math.floor(Math.max(0, num(nether, "mages_reputation")) / 1000));
		List<PvAnalysis.Entry> factions = area.group("Faction reputation");
		factions.add(progress("Barbarians", Math.max(0, num(nether, "barbarians_reputation")), 12000));
		factions.add(progress("Mages", Math.max(0, num(nether, "mages_reputation")), 12000));
		area.metric("Faction reputation", barbarian / 12 + mage / 12, 2, 150);

		JsonObject kuudra = obj(nether, "kuudra_completed_tiers");
		List<PvAnalysis.Entry> bosses = area.group("Kuudra");
		String[][] names = {{"none", "Basic"}, {"hot", "Hot"}, {"burning", "Burning"}, {"fiery", "Fiery"}, {"infernal", "Infernal"}};
		int tiers = 0;
		for (String[] tier : names) {
			tiers += num(kuudra, tier[0]) > 0 ? 1 : 0;
			bosses.add(new PvAnalysis.Entry(tier[1], num(kuudra, tier[0]) > 0 ? 1 : 0, number(num(kuudra, tier[0])) + " runs"));
		}
		area.metric("Kuudra tiers", tiers, 5, 300);

		JsonObject dojo = obj(nether, "dojo");
		String[][] tests = {{"mob_kb", "Test of Force"}, {"wall_jump", "Test of Stamina"}, {"archer", "Test of Mastery"},
				{"lock_head", "Test of Discipline"}, {"snake", "Test of Swiftness"}, {"fireball", "Test of Control"},
				{"sword_swap", "Test of Tenacity"}};
		List<PvAnalysis.Entry> trials = area.group("Dojo");
		double points = 0;
		for (String[] test : tests) {
			points += num(dojo, "dojo_points_" + test[0]);
			trials.add(progress(test[1], num(dojo, "dojo_points_" + test[0]), 1000));
		}
		area.metric("Dojo points", points, 7000, 425);

		JsonArray exports = arr(lists(), "exports");
		List<PvAnalysis.Entry> crops = area.group("Exportable crops");
		strings(exports).forEach(id -> crops.add(done(name(id.replace("CARROLYN_EXPORT_CROP_", "")), data.tasks.contains(id))));
		area.metric("Exportable crops", data.finished(exports), exports.size(), 5 * exports.size());
	}

	private static void essence(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonArray weights = arr(lists(), "essenceWeights");
		Map<String, List<PvAnalysis.Entry>> shops = new HashMap<>();
		double earned = 0;
		double max = 0;
		for (JsonElement element : arr(lists(), "essencePerks")) {
			JsonArray perk = element.getAsJsonArray(); // id, highest level
			String id = perk.get(0).getAsString();
			int cap = perk.get(1).getAsInt();
			int level = Math.min(data.taskLevels.getOrDefault(id, 0), cap);
			for (int i = 0; i < cap && i < weights.size(); i++) {
				max += weights.get(i).getAsDouble();
				if (i < level) {
					earned += weights.get(i).getAsDouble();
				}
			}
			int split = id.indexOf("_ESSENCE_");
			if (split > 0) {
				shops.computeIfAbsent(id.substring(0, split), shop -> area.group(name(shop) + " Essence"))
						.add(progress(name(id.substring(split + 9)), level, cap));
			}
		}
		area.metric("Essence shop levels", earned, max, max);
	}

	private static void harp(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject member = data.member;
		JsonObject played = first(obj(obj(obj(member, "foraging"), "songs"), "harp"),
				obj(obj(obj(member, "player_data"), "songs"), "harp"), obj(obj(member, "songs"), "harp"));
		area.available = data.hasTasks || played.size() > 0;
		int finished = 0;
		int all = 0;
		double weight = 0;
		for (JsonElement element : arr(lists(), "songs")) {
			JsonArray group = element.getAsJsonArray(); // difficulty, song ids
			String difficulty = group.get(0).getAsString();
			List<String> songs = strings(group.get(1).getAsJsonArray());
			weight += 4.0 * songs.size() * num(obj(lists(), "songWeights"), difficulty);
			List<PvAnalysis.Entry> entries = area.group(name(difficulty.replaceAll("([a-z])([A-Z])", "$1_$2")));
			for (String id : songs) {
				all++;
				String key = id.toLowerCase(Locale.ROOT).replaceFirst("^song_", "").replaceFirst("_100$", "")
						.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
				double best = num(played, "song_" + key + "_best_completion");
				best = best > 1 ? best / 100 : best;
				boolean complete = data.tasks.contains(id) || best >= 0.9 || num(played, "song_" + key + "_perfect_completions") > 0;
				finished += complete ? 1 : 0;
				entries.add(complete ? done(name(key), true)
						: new PvAnalysis.Entry(name(key), clamp(best), best > 0 ? Math.round(best * 100) + "%" : "Missing"));
			}
		}
		area.metric("Songs completed", finished, all, weight);
	}

	/** The ids (lower case) of the Abiphone contacts the player has. */
	static Set<String> contacts(PvAnalysis.Data data) {
		Map<String, String> known = new HashMap<>();
		JsonArray contacts = arr(lists(), "contacts");
		for (JsonElement element : contacts) {
			JsonArray contact = element.getAsJsonArray(); // id, name
			String id = contact.get(0).getAsString().toLowerCase(Locale.ROOT);
			known.put(id, id);
			known.put(slug(id), id);
			known.put(slug(contact.get(1).getAsString()), id);
		}
		List<String> named = new ArrayList<>(strings(arr(obj(obj(data.member, "nether_island_player_data"), "abiphone"), "active_contacts")));
		data.tasks.stream().filter(task -> task.toUpperCase(Locale.ROOT).startsWith("ABIPHONE_"))
				.forEach(task -> named.add(task.substring(9)));
		Set<String> have = new HashSet<>();
		for (String name : named) {
			String id = known.get(slug(name));
			if (id != null) {
				have.add(id);
			}
		}
		return have;
	}

	private static void abiphone(PvAnalysis.Data data, PvAnalysis.Area area) {
		Set<String> have = contacts(data);
		JsonArray contacts = arr(lists(), "contacts");
		List<PvAnalysis.Entry> entries = area.group("Contacts");
		for (JsonElement element : contacts) {
			JsonArray contact = element.getAsJsonArray();
			entries.add(done(contact.get(1).getAsString(), have.contains(contact.get(0).getAsString().toLowerCase(Locale.ROOT))));
		}
		area.metric("Contacts", have.size(), contacts.size(), 10 * contacts.size());
	}

	private static String slug(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
	}

	/** A consumable: how often it was used, how often it can be, and whether the profile tells. */
	record Eaten(String name, double count, double max, boolean known) {
	}

	static List<Eaten> eaten(JsonObject member) {
		JsonObject player = obj(member, "player_data");
		JsonObject garden = obj(member, "garden_player_data");
		return List.of(
				new Eaten("Reaper Pepper", num(player, "reaper_peppers_eaten"), 5, true),
				new Eaten("Wriggling Larva", num(garden, "larva_consumed"), 5, member.has("garden_player_data")),
				new Eaten("Metaphysical Serum", num(obj(member, "experimentation"), "serums_drank"), 3, true),
				new Eaten("McGrubber's Burger", num(obj(obj(member, "rift"), "castle"), "grubber_stacks"), 5, true),
				new Eaten("Refined Dark Cacao Truffle", num(obj(obj(member, "events"), "easter"), "refined_dark_cacao_truffles"), 5, true),
				new Eaten("Refined Bottle of Jyrre", num(obj(member, "winter_player_data"), "refined_jyrre_uses"), 5, true),
				new Eaten("Bee Saliva", num(player, "bee_saliva_eaten"), 5, true),
				new Eaten("Isopod Husk", num(player, "isopod_husks_eaten"), 5, true),
				new Eaten("Hunting Toolkit", bool(obj(obj(member, "foraging"), "hunting_toolkit"), "IS_UNLOCKED") ? 1 : 0, 1, true),
				new Eaten("Farming Toolkit", bool(obj(garden, "farming_toolkit"), "IS_UNLOCKED") ? 1 : 0, 1, true));
	}

	private static void consumables(PvAnalysis.Data data, PvAnalysis.Area area) {
		List<Eaten> list = eaten(data.member);
		JsonObject weights = obj(lists(), "consumableWeights");
		List<PvAnalysis.Entry> entries = area.group("Consumables");
		double earned = 0;
		double max = 0;
		double weight = 0;
		for (Eaten one : list) {
			double worth = num(weights, one.name());
			weight += worth * one.max();
			if (one.known()) {
				earned += Math.max(0, one.count()) * worth;
				max += Math.max(one.count(), one.max()) * worth;
				entries.add(progress(one.name(), one.count(), one.max()));
			}
		}
		area.metric("Consumables used", earned, max, weight);
	}

	private static void objectives(PvAnalysis.Data data, PvAnalysis.Area area) {
		List<String> all = strings(arr(lists(), "objectives"));
		List<PvAnalysis.Entry> entries = area.group("Objectives");
		int finished = 0;
		double weight = 0;
		for (String id : all) {
			String lower = id.toLowerCase(Locale.ROOT);
			weight += lower.contains("talk_to_agatha") || lower.contains("talk_to_teddy") ? 1 : 5;
			boolean complete = data.objective(id);
			finished += complete ? 1 : 0;
			entries.add(done(name(id.replaceFirst("^OBJECTIVE_", "")), complete));
		}
		area.metric("Objectives completed", finished, all.size(), weight);
	}

	private static void general(PvAnalysis.Data data, PvAnalysis.Area area) {
		JsonObject member = data.member;
		JsonObject souls = member.has("fairy_soul") ? obj(member, "fairy_soul") : obj(member, "fairy_souls");
		List<PvAnalysis.Entry> overview = area.group("Collections");
		if (has(souls, "total_collected") || has(souls, "fairy_souls_collected")) {
			double collected = has(souls, "total_collected") ? num(souls, "total_collected") : num(souls, "fairy_souls_collected");
			double most = Math.max(data.reference.fairySouls(), collected);
			area.metric("Fairy souls", soulXp(collected), soulXp(most), soulXp(most));
			overview.add(progress("Fairy souls", collected, most));
		}
		if (data.hasTasks) {
			tasks(data, area, "Bank upgrades", arr(lists(), "bank"), "BANK_UPGRADE_", 200);
			tasks(data, area, "Personal bank", arr(lists(), "personalBank"), "PERSONAL_BANK_", 110);
			JsonArray travel = arr(lists(), "fastTravel");
			tasks(data, area, "Fast travel scrolls", travel, "FAST_TRAVEL_", 15 * travel.size());
		}
		if (member.has("pets_data")) {
			Set<String> given = new HashSet<>();
			strings(arr(obj(obj(member, "pets_data"), "pet_care"), "pet_types_sacrificed"))
					.forEach(pet -> given.add(pet.toUpperCase(Locale.ROOT)));
			List<String> pets = strings(arr(lists(), "tamingPets"));
			List<PvAnalysis.Entry> entries = area.group("Taming cap pets given to George");
			pets.forEach(pet -> entries.add(done(PvPets.name(pet), given.contains(pet))));
			area.metric("Taming level cap", pets.stream().filter(given::contains).count(), pets.size(), 10 * pets.size());
		}
		List<PvAnalysis.Entry> community = area.group("Community upgrades");
		int bought = 0;
		int most = 0;
		for (Map.Entry<String, JsonElement> upgrade : obj(lists(), "community").entrySet()) {
			int cap = upgrade.getValue().getAsInt();
			int tier = Math.min(data.details.communityUpgrades().getOrDefault(upgrade.getKey(), 0), cap);
			most += cap;
			bought += tier;
			community.add(progress(name(upgrade.getKey()), tier, cap));
		}
		area.metric("Community upgrades", bought, most, 10 * most);

		int count = fishCount(member);
		area.metric("Fish family", count, 15, 45);
		overview.add(progress("Fish family", count, 15));
	}

	/** The fish of the family the player has (item ids). */
	static Set<String> fishFamily(JsonObject member) {
		JsonObject foraging = obj(member, "foraging");
		JsonArray family = foraging.has("fish_family") ? arr(foraging, "fish_family")
				: arr(obj(obj(member, "player_data"), "foraging"), "fish_family");
		Set<String> fish = new HashSet<>();
		strings(family).forEach(one -> fish.add(one.trim().toUpperCase(Locale.ROOT)));
		return fish;
	}

	/** How far the fish family is, of 15. */
	static int fishCount(JsonObject member) {
		boolean shown = strings(arr(obj(obj(obj(member, "foraging"), "hina"), "tasks"), "completed_tasks"))
				.contains("SHOW_15_FISH_TO_CORAL");
		return shown ? 15 : Math.min(15, fishFamily(member).size());
	}

	private static void tasks(PvAnalysis.Data data, PvAnalysis.Area area, String title, JsonArray ids, String prefix, double weight) {
		List<PvAnalysis.Entry> entries = area.group(title);
		strings(ids).forEach(id -> entries.add(done(name(id.replace(prefix, "")), data.tasks.contains(id))));
		area.metric(title, data.finished(ids), ids.size(), weight);
	}

	/** SkyBlock XP of fairy souls: 10 for every 5. */
	private static double soulXp(double souls) {
		return 10 * Math.floor(Math.max(0, souls) / 5);
	}
}
