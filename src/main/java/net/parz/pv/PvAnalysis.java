package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.parz.Debug;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.bool;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/**
 * The Profile Analysis of SkyPrizm: how far a profile is in each area of SkyBlock, compared with the best players. The
 * rules, weights and lists (resource parz/pv_analysis.json) are the ones of the website, used with the permission of
 * its owner. An area's score weighs its parts by the SkyBlock XP they are worth. Areas the website scores from data
 * Parz does not read yet are named in {@link Result#missing()}.
 */
public final class PvAnalysis {
	/** One part of an area: how far it is (0 to 1) and the SkyBlock XP it is worth. */
	public record Metric(String label, double value, double weight) {
	}

	/** One area; not available = the player's API settings hide its data. */
	public record Card(String id, String label, boolean available, List<Metric> metrics) {
		public double max() {
			return metrics.stream().mapToDouble(Metric::weight).filter(weight -> weight > 0).sum();
		}

		public double earned() {
			return metrics.stream().filter(metric -> metric.weight() > 0).mapToDouble(metric -> metric.weight() * metric.value()).sum();
		}

		public double completion() {
			double max = max();
			return max > 0 ? earned() / max : 0;
		}
	}

	/** The reference the website compares with: its best players. */
	public record Reference(double skyblockLevel, double magicalPower, int fairySouls) {
		/** What the website assumes when it cannot name them. */
		public static final Reference FALLBACK = new Reference(568, 2066, 273);
	}

	/** overall and stagePercent compare the SkyBlock level with the reference. */
	public record Result(double overall, String stage, Reference reference, List<Card> cards, List<String> missing) {
	}

	private static final Pattern TASK_LEVEL = Pattern.compile("^(.*)_(\\d+)$");
	private static JsonObject lists;

	private PvAnalysis() {
	}

	private static synchronized JsonObject lists() {
		if (lists == null) {
			lists = new JsonObject();
			try (InputStream in = PvAnalysis.class.getResourceAsStream("/parz/pv_analysis.json")) {
				if (in != null) {
					lists = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}
			} catch (Exception e) {
				Debug.error("profile analysis lists", e);
			}
		}
		return lists;
	}

	static Result analyse(PvSummary summary, PvDetails details, Reference reference) {
		JsonObject member = details.member();
		Data data = new Data(member);

		Map<String, Card> cards = new HashMap<>();
		add(cards, "skills", !summary.skills().isEmpty(), skills(summary));
		add(cards, "slayers", !summary.slayers().isEmpty(), slayers(summary));
		add(cards, "dungeons", true, dungeons(summary, details));
		add(cards, "pets", member.has("pets_data"), pets(summary, details));
		add(cards, "accessories", member.has("accessory_bag_storage"), accessories(data, reference));
		add(cards, "powers", member.has("accessory_bag_storage"), powers(data));
		add(cards, "mining", member.has("mining_core") || member.has("skill_tree"), mining(data));
		add(cards, "fishing", member.has("trophy_fish"), fishing(data));
		add(cards, "crimson", member.has("nether_island_player_data"), crimson(data));
		add(cards, "essence", data.hasTasks, essence(data));
		add(cards, "harp", data.hasTasks || data.harp.size() > 0, harp(data));
		add(cards, "abiphone", data.hasTasks || obj(data.nether, "abiphone").has("active_contacts"), abiphone(data));
		add(cards, "consumables", true, consumables(data));
		add(cards, "objectives", member.has("objectives"), objectives(data));
		add(cards, "general", true, general(data, details.communityUpgrades(), reference));

		List<Card> ordered = new ArrayList<>();
		List<String> missing = new ArrayList<>();
		for (JsonElement id : arr(lists(), "radar")) {
			Card card = cards.get(id.getAsString());
			if (card != null) {
				ordered.add(card);
			} else {
				missing.add(label(id.getAsString()));
			}
		}
		double overall = reference.skyblockLevel() > 0 ? clamp(summary.level() / reference.skyblockLevel()) : 0;
		String stage = "Endgame";
		for (JsonElement element : arr(lists(), "stages")) {
			if (overall * 100 <= num(element.getAsJsonObject(), "maxPercent")) {
				stage = str(element.getAsJsonObject(), "label");
				break;
			}
		}
		return new Result(overall, stage, reference, ordered, missing);
	}

	/** The pets that count for the collection (the Bingo pet only on a Bingo profile). */
	static List<String> petTypes(boolean bingo) {
		return strings(arr(lists(), "petTypes")).stream().filter(type -> bingo || !type.equals("BINGO")).toList();
	}

	private static String label(String id) {
		String label = str(obj(lists(), "cards"), id);
		return label.isEmpty() ? PvPets.title(id.replace('-', '_')) : label;
	}

	private static void add(Map<String, Card> cards, String id, boolean available, List<Metric> metrics) {
		cards.put(id, new Card(id, label(id), available && !metrics.isEmpty(), metrics));
	}

	private static double clamp(double value) {
		return Math.max(0, Math.min(1, value));
	}

	private static Metric metric(String label, double done, double of, double weight) {
		return new Metric(label, of > 0 ? clamp(done / of) : 0, weight);
	}

	/** The parts of a member's data that several areas read. */
	private static final class Data {
		final JsonObject member;
		final boolean hasTasks;
		/** The finished SkyBlock level tasks. */
		final Set<String> tasks = new HashSet<>();
		/** The highest level reached of tasks that end in a number. */
		final Map<String, Integer> taskLevels = new HashMap<>();
		final JsonObject nether;
		final JsonObject harp;

		Data(JsonObject member) {
			this.member = member;
			JsonObject leveling = obj(member, "leveling");
			hasTasks = leveling.has("completed_tasks");
			for (String key : new String[]{"completed_tasks", "completed"}) {
				for (String task : strings(arr(leveling, key))) {
					tasks.add(task);
					Matcher level = TASK_LEVEL.matcher(task);
					boolean numbered = level.matches() && level.group(2).length() < 9;
					taskLevels.merge(numbered ? level.group(1) : task, numbered ? Integer.parseInt(level.group(2)) : 1, Math::max);
				}
			}
			nether = obj(member, "nether_island_player_data");
			JsonObject songs = obj(obj(obj(member, "foraging"), "songs"), "harp");
			if (songs.size() == 0) {
				songs = obj(obj(obj(member, "player_data"), "songs"), "harp");
			}
			harp = songs.size() > 0 ? songs : obj(obj(member, "songs"), "harp");
		}

		/** How many of these tasks are finished. */
		int finished(JsonArray ids) {
			return (int) strings(ids).stream().filter(tasks::contains).count();
		}
	}

	private static List<String> strings(JsonArray array) {
		List<String> list = new ArrayList<>(array.size());
		for (JsonElement element : array) {
			if (element.isJsonPrimitive()) {
				list.add(element.getAsString());
			}
		}
		return list;
	}

	// ---- the areas -----------------------------------------------------------------------------

	private static List<Metric> skills(PvSummary summary) {
		double sum = 0;
		int count = 0;
		double weight = 0;
		for (PvSummary.Progress skill : summary.skills()) {
			int cap = summary.skillCaps().getOrDefault(skill.key(), 0);
			if (cap <= 0) {
				continue;
			}
			sum += clamp((double) skill.level() / cap);
			count++;
			for (int level = 1; level <= cap; level++) {
				weight += level <= 10 ? 5 : level <= 25 ? 10 : level <= 50 ? 20 : 30;
			}
		}
		return count == 0 ? List.of() : List.of(new Metric("Skill levels", sum / count, weight));
	}

	private static List<Metric> slayers(PvSummary summary) {
		JsonArray weights = arr(lists(), "slayerWeights");
		double sum = 0;
		double weight = 0;
		for (PvSummary.Progress slayer : summary.slayers()) {
			int max = slayer.key().equals("vampire") ? 5 : 9;
			sum += clamp((double) slayer.level() / max);
			for (int i = 0; i < max && i < weights.size(); i++) {
				weight += weights.get(i).getAsDouble();
			}
		}
		return summary.slayers().isEmpty() ? List.of() : List.of(new Metric("Slayer levels", sum / summary.slayers().size(), weight));
	}

	private static List<Metric> dungeons(PvSummary summary, PvDetails details) {
		List<Metric> metrics = new ArrayList<>();
		metrics.add(metric("Catacombs level", summary.catacombs(), 50, 1220));
		if (!summary.classes().isEmpty()) {
			double average = summary.classes().stream().mapToDouble(one -> clamp(one.level() / 50.0)).average().orElse(0);
			metrics.add(new Metric("Class levels", average, 200 * summary.classes().size()));
		}
		metrics.add(metric("Floors completed", details.floors().stream().filter(f -> f.floor() > 0 && f.runs() > 0).count(), 7, 190));
		metrics.add(metric("Master floors completed", details.masterFloors().stream().filter(f -> f.runs() > 0).count(), 7, 350));
		return metrics;
	}

	private static List<Metric> pets(PvSummary summary, PvDetails details) {
		List<String> types = petTypes(summary.gameMode().equalsIgnoreCase("bingo"));
		Set<String> owned = new HashSet<>();
		details.pets().forEach(pet -> owned.add(pet.type()));
		return List.of(metric("Pets collected", types.stream().filter(owned::contains).count(), types.size(), 6 * types.size()));
	}

	private static List<Metric> accessories(Data data, Reference reference) {
		JsonObject bag = obj(data.member, "accessory_bag_storage");
		List<Metric> metrics = new ArrayList<>();
		if (has(bag, "highest_magical_power")) {
			metrics.add(metric("Magical power", num(bag, "highest_magical_power"), reference.magicalPower(), reference.magicalPower()));
		}
		if (has(bag, "bag_upgrades_purchased")) {
			metrics.add(metric("Accessory bag upgrades", num(bag, "bag_upgrades_purchased"), 99, 198));
		}
		return metrics;
	}

	private static List<Metric> powers(Data data) {
		Set<String> unlocked = new HashSet<>();
		strings(arr(obj(data.member, "accessory_bag_storage"), "unlocked_powers")).forEach(power -> unlocked.add(letters(power)));
		JsonArray powers = arr(lists(), "powers");
		int have = 0;
		for (JsonElement element : powers) {
			JsonArray power = element.getAsJsonArray(); // name, the item that unlocks it
			if (unlocked.contains(letters(power.get(0).getAsString())) || unlocked.contains(letters(power.get(1).getAsString()))) {
				have++;
			}
		}
		return List.of(metric("Powers unlocked", have, powers.size(), 15 * powers.size()));
	}

	private static String letters(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	private static List<Metric> mining(Data data) {
		JsonObject core = obj(data.member, "mining_core");
		JsonObject glacite = obj(data.member, "glacite_player_data");
		List<Double> parts = new ArrayList<>();
		parts.add(clamp(powder(core, "mithril") / 12_500_000));
		parts.add(clamp(powder(core, "gemstone") / 20_000_000));
		parts.add(clamp(powder(core, "glacite") / 20_000_000));
		parts.add(clamp(num(obj(obj(data.member, "leveling"), "completions"), "NUCLEUS_RUNS") / 50));
		parts.add(clamp(arr(glacite, "fossils_donated").size() / 8.0));

		// the corpse milestone: the highest tier reached and how far the next one is
		JsonObject looted = obj(glacite, "corpses_looted");
		JsonArray tiers = arr(lists(), "corpses");
		int reached = 0;
		for (int i = 0; i < tiers.size(); i++) {
			boolean all = at(tiers.get(i).getAsJsonArray(), 1).entrySet().stream()
					.allMatch(need -> num(looted, need.getKey()) >= need.getValue().getAsDouble());
			if (all) {
				reached = i + 1;
			}
		}
		double next = 0;
		if (reached < tiers.size()) {
			next = at(tiers.get(reached).getAsJsonArray(), 1).entrySet().stream()
					.mapToDouble(need -> clamp(num(looted, need.getKey()) / need.getValue().getAsDouble())).min().orElse(1);
		}
		parts.add(tiers.isEmpty() ? 0 : clamp((reached + next) / tiers.size()));

		int commissions = 0;
		List<String> tutorial = strings(arr(obj(data.member, "objectives"), "tutorial"));
		for (int tier = 6; tier >= 1 && commissions == 0; tier--) {
			if (tutorial.contains("commission_milestone_reward_skyblock_xp_tier_" + tier)) {
				commissions = tier;
			}
		}
		parts.add(clamp(commissions / 6.0));
		parts.add(clamp(num(obj(obj(obj(data.member, "player_stats"), "pets"), "milestone"), "ores_mined") / 250_000));

		JsonObject tree = obj(data.member, "skill_tree");
		JsonObject nodes = obj(obj(tree, "nodes"), "mining");
		if (has(nodes, "core_of_the_mountain")) {
			parts.add(clamp(num(nodes, "core_of_the_mountain") / 10));
		}
		JsonObject experience = obj(tree, "experience");
		if (has(experience, "mining") || has(core, "experience")) {
			double xp = has(experience, "mining") ? num(experience, "mining") : num(core, "experience");
			double[] levels = {0, 3000, 12000, 37000, 97000, 197000, 347000, 557000, 847000, 1247000};
			int tier = 1;
			while (tier < levels.length && xp >= levels[tier]) {
				tier++;
			}
			parts.add(tier / 10.0);
		}
		double average = parts.stream().mapToDouble(Double::doubleValue).average().orElse(0);
		double weight = 4752;
		for (JsonElement tier : tiers) {
			weight += tier.getAsJsonArray().get(0).getAsDouble();
		}
		return List.of(new Metric("Heart of the Mountain progress", average, weight));
	}

	private static JsonObject at(JsonArray array, int index) {
		return array.size() > index && array.get(index).isJsonObject() ? array.get(index).getAsJsonObject() : new JsonObject();
	}

	/** All powder of a kind, counted the way the website counts it. */
	private static double powder(JsonObject core, String kind) {
		return has(core, "powder_" + kind) ? num(core, "powder_" + kind)
				: num(core, "powder_" + kind + "_total") + num(core, "powder_spent_" + kind);
	}

	private static List<Metric> fishing(Data data) {
		Set<String> caught = new HashSet<>();
		for (Map.Entry<String, JsonElement> entry : obj(data.member, "trophy_fish").entrySet()) {
			String key = entry.getKey();
			if (entry.getValue().isJsonPrimitive() && key.matches(".+_(bronze|silver|gold|diamond)")
					&& entry.getValue().getAsDouble() > 0) {
				caught.add(key);
			}
		}
		return List.of(metric("Trophy fish tiers", caught.size(), 72, 1080));
	}

	private static List<Metric> crimson(Data data) {
		double barbarian = Math.min(12, Math.floor(Math.max(0, num(data.nether, "barbarians_reputation")) / 1000));
		double mage = Math.min(12, Math.floor(Math.max(0, num(data.nether, "mages_reputation")) / 1000));
		JsonObject kuudra = obj(data.nether, "kuudra_completed_tiers");
		int tiers = 0;
		for (String tier : new String[]{"none", "hot", "burning", "fiery", "infernal"}) {
			if (num(kuudra, tier) > 0) {
				tiers++;
			}
		}
		JsonObject dojo = obj(data.nether, "dojo");
		double points = 0;
		for (String test : new String[]{"mob_kb", "wall_jump", "archer", "lock_head", "snake", "fireball", "sword_swap"}) {
			points += num(dojo, "dojo_points_" + test);
		}
		JsonArray exports = arr(lists(), "exports");
		return List.of(new Metric("Faction reputation", (barbarian / 12 + mage / 12) / 2, 150),
				metric("Kuudra tiers", tiers, 5, 300),
				metric("Dojo points", points, 7000, 425),
				metric("Exportable crops", data.finished(exports), exports.size(), 5 * exports.size()));
	}

	private static List<Metric> essence(Data data) {
		JsonArray weights = arr(lists(), "essenceWeights");
		double earned = 0;
		double max = 0;
		for (JsonElement element : arr(lists(), "essencePerks")) {
			JsonArray perk = element.getAsJsonArray(); // id, highest level
			int cap = perk.get(1).getAsInt();
			int level = Math.min(data.taskLevels.getOrDefault(perk.get(0).getAsString(), 0), cap);
			for (int i = 0; i < cap && i < weights.size(); i++) {
				max += weights.get(i).getAsDouble();
				if (i < level) {
					earned += weights.get(i).getAsDouble();
				}
			}
		}
		return List.of(metric("Essence shop levels", earned, max, max));
	}

	private static List<Metric> harp(Data data) {
		int done = 0;
		int all = 0;
		double weight = 0;
		for (JsonElement element : arr(lists(), "songs")) {
			JsonArray group = element.getAsJsonArray(); // difficulty, song ids
			List<String> songs = strings(group.get(1).getAsJsonArray());
			weight += 4.0 * songs.size() * num(obj(lists(), "songWeights"), group.get(0).getAsString());
			for (String id : songs) {
				all++;
				String key = id.toLowerCase(Locale.ROOT).replaceFirst("^song_", "").replaceFirst("_100$", "")
						.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
				double best = num(data.harp, "song_" + key + "_best_completion");
				if (data.tasks.contains(id) || (best > 1 ? best / 100 : best) >= 0.9
						|| num(data.harp, "song_" + key + "_perfect_completions") > 0) {
					done++;
				}
			}
		}
		return List.of(metric("Songs completed", done, all, weight));
	}

	private static List<Metric> abiphone(Data data) {
		Map<String, String> known = new HashMap<>();
		JsonArray contacts = arr(lists(), "contacts");
		for (JsonElement element : contacts) {
			JsonArray contact = element.getAsJsonArray(); // id, name
			String id = contact.get(0).getAsString().toLowerCase(Locale.ROOT);
			known.put(id, id);
			known.put(slug(id), id);
			known.put(slug(contact.get(1).getAsString()), id);
		}
		List<String> named = new ArrayList<>(strings(arr(obj(data.nether, "abiphone"), "active_contacts")));
		data.tasks.stream().filter(task -> task.toUpperCase(Locale.ROOT).startsWith("ABIPHONE_"))
				.forEach(task -> named.add(task.substring(9)));
		Set<String> have = new HashSet<>();
		for (String name : named) {
			String id = known.get(slug(name));
			if (id != null) {
				have.add(id);
			}
		}
		return List.of(metric("Contacts", have.size(), contacts.size(), 10 * contacts.size()));
	}

	private static String slug(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
	}

	private static List<Metric> consumables(Data data) {
		JsonObject member = data.member;
		JsonObject player = obj(member, "player_data");
		JsonObject garden = obj(member, "garden_player_data");
		record Eaten(String name, double count, double max, boolean known) {
		}
		List<Eaten> list = List.of(
				new Eaten("Reaper Pepper", num(player, "reaper_peppers_eaten"), 5, true),
				new Eaten("Wriggling Larva", num(garden, "larva_consumed"), 5, member.has("garden_player_data")),
				new Eaten("Metaphysical Serum", num(obj(member, "experimentation"), "serums_drank"), 3, true),
				new Eaten("McGrubber's Burger", num(obj(obj(member, "rift"), "castle"), "grubber_stacks"), 5, true),
				new Eaten("Refined Dark Cacao Truffle",
						num(obj(obj(member, "events"), "easter"), "refined_dark_cacao_truffles"), 5, true),
				new Eaten("Refined Bottle of Jyrre", num(obj(member, "winter_player_data"), "refined_jyrre_uses"), 5, true),
				new Eaten("Bee Saliva", num(player, "bee_saliva_eaten"), 5, true),
				new Eaten("Isopod Husk", num(player, "isopod_husks_eaten"), 5, true),
				new Eaten("Hunting Toolkit", bool(obj(obj(member, "foraging"), "hunting_toolkit"), "IS_UNLOCKED") ? 1 : 0, 1, true),
				new Eaten("Farming Toolkit", bool(obj(garden, "farming_toolkit"), "IS_UNLOCKED") ? 1 : 0, 1, true));
		JsonObject weights = obj(lists(), "consumableWeights");
		double earned = 0;
		double max = 0;
		double weight = 0;
		for (Eaten one : list) {
			double worth = num(weights, one.name());
			weight += worth * one.max();
			if (one.known()) {
				earned += Math.max(0, one.count()) * worth;
				max += Math.max(one.count(), one.max()) * worth;
			}
		}
		return List.of(metric("Consumables used", earned, max, weight));
	}

	private static List<Metric> objectives(Data data) {
		Map<String, JsonObject> states = new HashMap<>();
		for (Map.Entry<String, JsonElement> entry : obj(data.member, "objectives").entrySet()) {
			if (entry.getValue().isJsonObject()) {
				states.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue().getAsJsonObject());
			}
		}
		List<String> all = strings(arr(lists(), "objectives"));
		int done = 0;
		double weight = 0;
		for (String id : all) {
			String lower = id.toLowerCase(Locale.ROOT);
			weight += lower.contains("talk_to_agatha") || lower.contains("talk_to_teddy") ? 1 : 5;
			if (finished(data, states, id)) {
				done++;
			}
		}
		return List.of(metric("Objectives completed", done, all.size(), weight));
	}

	private static boolean finished(Data data, Map<String, JsonObject> states, String id) {
		if (data.tasks.contains(id) || complete(states, id)) {
			return true;
		}
		boolean prefixed = id.startsWith("OBJECTIVE_");
		String plain = prefixed ? id.substring("OBJECTIVE_".length()) : id;
		if (prefixed ? complete(states, plain) : data.tasks.contains("OBJECTIVE_" + task(id))) {
			return true;
		}
		// an objective that was renamed
		return plain.equalsIgnoreCase("talk_to_ryan_3")
				&& (complete(states, "talk_to_ryan_2") || data.tasks.contains("OBJECTIVE_TALK_TO_RYAN_2"));
	}

	private static boolean complete(Map<String, JsonObject> states, String id) {
		JsonObject state = states.get(id.toLowerCase(Locale.ROOT));
		return state != null && str(state, "status").equals("COMPLETE");
	}

	private static String task(String id) {
		return id.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_").replaceAll("__+", "_");
	}

	private static List<Metric> general(Data data, Map<String, Integer> community, Reference reference) {
		JsonObject member = data.member;
		List<Metric> metrics = new ArrayList<>();
		JsonObject souls = member.has("fairy_soul") ? obj(member, "fairy_soul") : obj(member, "fairy_souls");
		if (has(souls, "total_collected") || has(souls, "fairy_souls_collected")) {
			double collected = has(souls, "total_collected") ? num(souls, "total_collected") : num(souls, "fairy_souls_collected");
			double most = soulXp(Math.max(reference.fairySouls(), collected));
			metrics.add(metric("Fairy souls", soulXp(collected), most, most));
		}
		if (data.hasTasks) {
			JsonArray bank = arr(lists(), "bank");
			JsonArray personal = arr(lists(), "personalBank");
			JsonArray travel = arr(lists(), "fastTravel");
			metrics.add(metric("Bank upgrades", data.finished(bank), bank.size(), 200));
			metrics.add(metric("Personal bank", data.finished(personal), personal.size(), 110));
			metrics.add(metric("Fast travel scrolls", data.finished(travel), travel.size(), 15 * travel.size()));
		}
		if (member.has("pets_data")) {
			Set<String> given = new HashSet<>();
			strings(arr(obj(obj(member, "pets_data"), "pet_care"), "pet_types_sacrificed"))
					.forEach(pet -> given.add(pet.toUpperCase(Locale.ROOT)));
			List<String> pets = strings(arr(lists(), "tamingPets"));
			metrics.add(metric("Taming level cap", pets.stream().filter(given::contains).count(), pets.size(), 10 * pets.size()));
		}
		int bought = 0;
		int most = 0;
		for (Map.Entry<String, JsonElement> upgrade : obj(lists(), "community").entrySet()) {
			most += upgrade.getValue().getAsInt();
			bought += Math.min(community.getOrDefault(upgrade.getKey(), 0), upgrade.getValue().getAsInt());
		}
		metrics.add(metric("Community upgrades", bought, most, 10 * most));

		JsonObject foraging = obj(member, "foraging");
		JsonArray family = foraging.has("fish_family") ? arr(foraging, "fish_family")
				: arr(obj(obj(member, "player_data"), "foraging"), "fish_family");
		Set<String> fish = new HashSet<>();
		strings(family).forEach(one -> fish.add(one.trim().toUpperCase(Locale.ROOT)));
		boolean shown = strings(arr(obj(obj(foraging, "hina"), "tasks"), "completed_tasks")).contains("SHOW_15_FISH_TO_CORAL");
		metrics.add(metric("Fish family", shown ? 15 : fish.size(), 15, 45));
		return metrics;
	}

	/** SkyBlock XP of fairy souls: 10 for every 5. */
	private static double soulXp(double souls) {
		return 10 * Math.floor(Math.max(0, souls) / 5);
	}
}
