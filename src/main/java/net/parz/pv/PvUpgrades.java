package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.parz.Debug;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.parz.pv.PvAnalysis.lists;
import static net.parz.pv.PvAnalysis.name;
import static net.parz.pv.PvAnalysis.strings;
import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;
import static net.parz.pv.PvMarket.letters;

/**
 * The upgrades a profile can still buy, what each costs and the SkyBlock XP it gives, after the optimization pages of
 * SkyPrizm (the fixed costs are in the resource parz/pv_upgrades.json). Also finds the cheapest way to a SkyBlock
 * level. Nothing here talks to the network; it runs beside the game thread.
 */
final class PvUpgrades {
	/** Something that has to be paid for a step; unit and total are null without a price. */
	record Part(String name, double count, Double unit, Double total) {
	}

	/** One thing to buy: the SkyBlock XP it gives and its coins (null = no price is known). */
	record Step(String name, double xp, Double price, String note, List<Part> parts) {
		/** Coins for one SkyBlock XP; infinite without a price. */
		double rate() {
			return price == null || xp <= 0 ? Double.POSITIVE_INFINITY : price / xp;
		}
	}

	/** Steps that can only be taken one after the other (the tiers of one thing); most have a single step. */
	record Chain(List<Step> steps) {
		Step next() {
			return steps.getFirst();
		}
	}

	/** One page of upgrades. unavailable says why it cannot be shown, or is null. */
	record Section(String id, String title, boolean counted, String unavailable, List<Chain> chains) {
		double xp() {
			return chains.stream().flatMap(chain -> chain.steps().stream()).mapToDouble(Step::xp).sum();
		}

		/** The fewest coins for one XP among the things that can be bought now; infinite without any price. */
		double bestRate() {
			return chains.stream().mapToDouble(chain -> chain.next().rate()).min().orElse(Double.POSITIVE_INFINITY);
		}
	}

	record Pick(String section, Step step) {
	}

	/** The cheapest known steps that give the XP needed; enough is false if not that much can be bought. */
	record Plan(double needed, double xp, double coins, boolean enough, List<Pick> picks) {
	}

	private static final String[] RARITIES = {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE"};
	/** Magical power, and with it SkyBlock XP, of an accessory; Special ones give no XP since 2026-11-17. */
	private static final Map<String, Integer> ACCESSORY_XP = Map.of("COMMON", 3, "UNCOMMON", 5, "RARE", 8, "EPIC", 12,
			"LEGENDARY", 16, "MYTHIC", 22, "DIVINE", 28);
	/** XP of a minion tier. */
	private static final int[] MINION_XP = {0, 1, 1, 1, 1, 1, 1, 2, 3, 4, 6, 12, 24};
	private static final Pattern RECIPE_PART = Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)x(.+)$", Pattern.CASE_INSENSITIVE);
	/** Dungeon heads that the museum list names but that are never donated on their own. */
	private static final Pattern MUSEUM_SKIPPED = Pattern.compile("(DIAMOND|GOLD)_(BONZO|LIVID|NECRON|PROFESSOR|SADAN|SCARF|THORN)_HEAD");
	private static JsonObject costs;

	private final PvAnalysis.Data data;
	private final PvMarket market;
	private final PvMarket.Prices prices;
	/** Museum items that Rusty only sells again to somebody who had them: they cannot be bought. */
	private final List<Chain> notForSale = new ArrayList<>();
	private final Map<String, Cost> museumPrices = new HashMap<>();

	private PvUpgrades(PvAnalysis.Data data, PvMarket market) {
		this.data = data;
		this.market = market;
		this.prices = market.prices();
	}

	/** The fixed costs of the website. */
	static synchronized JsonObject costs() {
		if (costs == null) {
			costs = new JsonObject();
			try (InputStream in = PvUpgrades.class.getResourceAsStream("/parz/pv_upgrades.json")) {
				if (in != null) {
					costs = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}
			} catch (Exception e) {
				Debug.error("profile upgrade costs", e);
			}
		}
		return costs;
	}

	static List<Section> sections(PvAnalysis.Data data, PvMarket market) {
		PvUpgrades work = new PvUpgrades(data, market);
		JsonObject member = data.member;
		boolean garden = data.extras.garden().size() > 0;
		String tasks = data.hasTasks ? null : "The player's API settings hide the finished SkyBlock tasks.";
		String noGarden = garden ? null : "The garden is hidden by the API settings, or it could not be loaded.";
		String noPets = member.has("pets_data") ? null : "The pets are hidden by the API settings.";
		String noBag = member.has("accessory_bag_storage") ? null : "The accessory bag is hidden by the API settings.";
		List<Section> sections = new ArrayList<>();
		work.add(sections, "pets", "Pets", noPets, work::pets);
		work.add(sections, "accessories", "Accessories", noBag != null ? noBag : market.accessories().size() == 0
				? "The accessory list could not be loaded." : null, work::accessories);
		work.add(sections, "powers", "Power Stones", noBag, work::powers);
		work.add(sections, "attributes", "Attributes", obj(obj(member, "attributes"), "stacks").size() == 0
				? "No attributes: none yet, or hidden by the API settings."
				: market.attributes().size() == 0 ? "The attribute list could not be loaded." : null, work::attributes);
		work.add(sections, "fish", "Fish Family", null, work::fishFamily);
		work.add(sections, "minions", "Minions", null, work::minions);
		work.add(sections, "museum", "Museum", data.extras.museum().size() == 0 || data.extras.museumItems().size() == 0
				? "The museum is hidden by the API settings, or it could not be loaded." : null, work::museum);
		work.add(sections, "bank", "Bank", tasks, work::bank);
		work.add(sections, "abiphone", "Abiphone", data.hasTasks || obj(obj(member, "nether_island_player_data"), "abiphone")
				.has("active_contacts") ? null : tasks, work::abiphone);
		work.add(sections, "exports", "Exportable Crops", tasks, work::exports);
		work.add(sections, "plots", "Garden Plots", noGarden, work::plots);
		work.add(sections, "composter", "Composter", noGarden, work::composter);
		work.add(sections, "taming", "Taming Cap", noPets, work::taming);
		work.add(sections, "travel", "Fast Travel", tasks, work::travel);
		work.add(sections, "consumables", "Consumables", null, work::consumables);
		work.add(sections, "essence", "Essence Shop", tasks, work::essence);
		// last: the museum has to be worked out first
		List<Chain> untracked = new ArrayList<>(work.untracked());
		untracked.addAll(work.notForSale);
		sections.add(new Section("untracked", "Not Tracked", false, null, untracked));
		return sections;
	}

	private void add(List<Section> sections, String id, String title, String unavailable, Supplier<List<Chain>> chains) {
		if (unavailable == null) {
			try {
				List<Chain> found = new ArrayList<>(chains.get());
				found.removeIf(chain -> chain.steps().isEmpty());
				found.sort(Comparator.<Chain>comparingDouble(chain -> chain.next().rate())
						.thenComparingDouble(chain -> chain.next().price() == null ? Double.MAX_VALUE : chain.next().price())
						.thenComparing(chain -> chain.next().name()));
				sections.add(new Section(id, title, true, null, found));
				return;
			} catch (RuntimeException e) {
				Debug.error("profile upgrades " + id, e);
				net.parz.ParzClient.LOGGER.warn("Profile upgrades: {} could not be worked out", id, e);
				unavailable = "These upgrades could not be worked out.";
			}
		}
		sections.add(new Section(id, title, true, unavailable, List.of()));
	}

	// ---- prices --------------------------------------------------------------------------------

	/** The coins of something with their parts; total is null if one part has no price. */
	private record Cost(Double total, List<Part> parts, boolean rusty) {
	}

	private Double priceOf(String id) {
		PvMarket.Offer offer = prices.find(id);
		return offer == null ? null : offer.price();
	}

	private static Part part(String label, double count, Double unit) {
		return new Part(label, count, unit, unit == null ? null : unit * count);
	}

	private static Cost sum(List<Part> parts) {
		Double total = parts.isEmpty() ? null : 0.0;
		for (Part part : parts) {
			total = total == null || part.total() == null ? null : total + part.total();
		}
		return new Cost(total, parts, false);
	}

	/** A cost list of the resource: coins ("fixedCoins") and items. */
	private Cost components(JsonArray list) {
		List<Part> parts = new ArrayList<>();
		for (JsonElement element : list) {
			JsonObject one = element.getAsJsonObject();
			if (has(one, "fixedCoins")) {
				parts.add(part("Coins", 1, num(one, "fixedCoins")));
			} else {
				String id = str(one, "itemId");
				parts.add(part(name(id), Math.max(1, num(one, "quantity")), priceOf(id)));
			}
		}
		return sum(parts);
	}

	/** One thing bought on the market. */
	private Step buy(String label, double xp, String id) {
		return item(label, xp, id, 1, "No price is known for it.");
	}

	private Step item(String label, double xp, String id, double count, String missing) {
		Double unit = id == null || id.isEmpty() ? null : priceOf(id);
		Part part = part(id == null || id.isEmpty() ? label : name(id), count, unit);
		return new Step(label, xp, part.total(), part.total() == null ? missing : "", List.of(part));
	}

	private static Step priced(String label, double xp, Cost cost, String missing) {
		return new Step(label, xp, cost.total(), cost.total() == null ? missing : "", cost.parts());
	}

	private static Chain single(Step step) {
		return new Chain(List.of(step));
	}

	// ---- pets ----------------------------------------------------------------------------------

	private static int rank(String rarity) {
		for (int i = 0; i < RARITIES.length; i++) {
			if (RARITIES[i].equals(rarity)) {
				return i;
			}
		}
		return -1;
	}

	private List<Chain> pets() {
		JsonObject highest = obj(market.neuPets(), "maxRarityByType");
		Map<String, Double> auctions = new HashMap<>();
		for (Map.Entry<String, JsonElement> category : market.petAuctions().entrySet()) {
			if (category.getValue().isJsonArray()) {
				for (JsonElement element : category.getValue().getAsJsonArray()) {
					JsonObject auction = element.getAsJsonObject();
					if (num(auction, "price") > 0) {
						auctions.merge(letters(str(auction, "petName")), num(auction, "price"), Math::min);
					}
				}
			}
		}
		Set<String> owned = PvAnalysis.collectedPets(data.details.pets());
		List<Chain> chains = new ArrayList<>();
		double worst = 0;
		for (String type : PvAnalysis.petTypes(data.summary.gameMode().equalsIgnoreCase("bingo"))) {
			String rarity = str(highest, type).isEmpty() ? "LEGENDARY" : str(highest, type);
			// a pet gives 3 XP for every rarity step, from Common (1) to Mythic (6)
			double xp = 3 * (Math.min(rank(rarity), 5) + 1);
			if (owned.contains(type) || xp <= 0) {
				continue;
			}
			// the price of exactly this rarity, else the cheapest auction of the pet
			PvMarket.Offer offer = prices.exact(type + ";" + rank(rarity), type + "_MAX;" + rank(rarity));
			Double price = offer != null ? Double.valueOf(offer.price()) : auctions.get(letters(PvPets.name(type)));
			String label = PvPets.name(type) + " (" + name(rarity) + ")";
			Step step = new Step(label, xp, price, price == null ? "No price is known for it." : "",
					List.of(part(label, 1, price)));
			chains.add(single(step));
			if (price != null) {
				worst = Math.max(worst, step.rate());
			}
		}
		// a Tier Boost for pets whose highest rarity is below Legendary
		Map<String, PvDetails.Pet> best = new HashMap<>();
		for (PvDetails.Pet pet : data.details.pets()) {
			best.merge(pet.type(), pet, (one, two) -> rank(two.tier()) > rank(one.tier()) ? two : one);
		}
		for (PvDetails.Pet pet : best.values()) {
			int now = rank(pet.tier());
			int most = rank(str(highest, pet.type()).isEmpty() ? pet.tier() : str(highest, pet.type()));
			if (pet.heldItem().contains("TIER_BOOST") || now < 0 || now != most || most >= rank("LEGENDARY")) {
				continue;
			}
			Step step = buy("Tier Boost for " + PvPets.name(pet.type()), 3, "PET_ITEM_TIER_BOOST");
			// only worth listing if it is not dearer per XP than every missing pet
			if (step.price() == null || worst == 0 || step.rate() <= worst) {
				chains.add(single(step));
			}
		}
		return chains;
	}

	// ---- accessories and powers ----------------------------------------------------------------

	private List<Chain> accessories() {
		Map<String, String> owned = new HashMap<>();
		data.summary.accessories().forEach(one -> owned.put(one.id(), one.rarity()));
		Map<String, JsonObject> catalog = new HashMap<>();
		for (JsonElement element : arr(market.accessories(), "catalog")) {
			catalog.put(str(element.getAsJsonObject(), "id"), element.getAsJsonObject());
		}
		List<Chain> chains = new ArrayList<>();
		double worst = 0;
		for (PvPages.Wanted one : PvPages.wanted(data.summary.accessories(), market.accessories())) {
			double xp = ACCESSORY_XP.getOrDefault(one.rarity(), 0);
			String label = one.name();
			if (one.from() != null) {
				// an upgrade only adds the difference to the one that is in the bag
				String before = owned.containsKey(one.from()) ? owned.get(one.from())
						: str(catalog.getOrDefault(one.from(), new JsonObject()), "rarity");
				xp -= ACCESSORY_XP.getOrDefault(before, 0);
				label += " (upgrade)";
			}
			if (xp <= 0) {
				continue;
			}
			Step step = item(label, xp, one.id(), 1, "Not sold: soulbound, or it has to be earned.");
			chains.add(single(step));
			if (step.price() != null) {
				worst = Math.max(worst, step.rate());
			}
		}
		// recombobulating what is already in the bag
		Set<String> never = new HashSet<>(strings(arr(costs(), "noRecombobulator")));
		Set<String> seen = new HashSet<>();
		for (PvDetails.Storage storage : data.details.storages()) {
			if (!storage.name().equals("Accessories")) {
				continue;
			}
			for (PvDetails.Page page : storage.pages()) {
				for (PvDetails.Item item : page.slots()) {
					if (item == null) {
						continue;
					}
					CompoundTag extra = item.data().getCompoundOrEmpty("tag").getCompoundOrEmpty("ExtraAttributes");
					String id = extra.getStringOr("id", "");
					String rarity = owned.get(id);
					if (rarity == null || extra.getIntOr("rarity_upgrades", 0) > 0 || never.contains(id) || !seen.add(id)) {
						continue;
					}
					JsonObject listed = catalog.get(id);
					if (listed == null || has(listed, "canRecombobulate") && !PvJson.bool(listed, "canRecombobulate")) {
						continue;
					}
					int now = rank(rarity);
					if (now < 0 || now >= rank("DIVINE") || now > rank(str(listed, "rarity"))) {
						continue;
					}
					double xp = ACCESSORY_XP.getOrDefault(RARITIES[now + 1], 0) - ACCESSORY_XP.getOrDefault(rarity, 0);
					Step step = item("Recombobulate " + item.name(), xp, "RECOMBOBULATOR_3000", 1, "No price is known for it.");
					if (xp > 0 && (step.price() == null || worst == 0 || step.rate() <= worst)) {
						chains.add(single(step));
					}
				}
			}
		}
		return chains;
	}

	private List<Chain> powers() {
		Set<String> unlocked = PvAreas.unlockedPowers(data.member);
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(costs(), "powers")) {
			JsonObject power = element.getAsJsonObject();
			String stone = str(power, "itemId");
			if (!unlocked.contains(letters(str(power, "power"))) && !unlocked.contains(letters(stone))) {
				chains.add(single(item(str(power, "power"), 15, stone, Math.max(1, num(power, "quantity")),
						"No price is known for the stone.")));
			}
		}
		return chains;
	}

	// ---- attributes and fish -------------------------------------------------------------------

	private List<Chain> attributes() {
		JsonObject stacks = obj(obj(data.member, "attributes"), "stacks");
		JsonObject thresholds = obj(PvPages.views(), "attributeTiers");
		List<Chain> chains = new ArrayList<>();
		for (Map.Entry<String, JsonElement> entry : market.attributes().entrySet()) {
			if (!entry.getValue().isJsonObject() || entry.getKey().equalsIgnoreCase("reptiloid")) {
				continue;
			}
			JsonObject attribute = entry.getValue().getAsJsonObject();
			JsonArray steps = arr(thresholds, str(attribute, "rarity").toLowerCase(Locale.ROOT));
			String label = str(attribute, "name").isEmpty() ? PvPets.title(entry.getKey()) : str(attribute, "name");
			PvMarket.Offer offer = prices.find(str(attribute, "itemId"));
			String shard = str(attribute, "shard").replaceAll("(?i)\\bshard\\b", "").trim();
			if (offer == null && !shard.isEmpty()) {
				offer = prices.find("SHARD_" + shard.toUpperCase(Locale.ROOT).replace(' ', '_'));
			}
			Double unit = offer == null ? null : offer.price();
			double have = Math.floor(Math.max(0, num(stacks, entry.getKey())));
			double needed = 0;
			List<Step> chain = new ArrayList<>();
			for (int tier = 0; tier < steps.size(); tier++) {
				double before = needed;
				needed += steps.get(tier).getAsDouble();
				if (have >= needed) {
					continue;
				}
				double shards = needed - Math.max(have, before);
				Part part = part(shard.isEmpty() ? label + " shard" : shard + " Shard", shards, unit);
				chain.add(new Step(label + " tier " + (tier + 1), 1, part.total(), unit == null ? "No price is known for the shard." : "",
						List.of(part)));
			}
			chains.add(new Chain(chain));
		}
		return chains;
	}

	private List<Chain> fishFamily() {
		Set<String> have = PvAreas.fishFamily(data.member);
		int open = 15 - PvAreas.fishCount(data.member);
		List<Step> fish = new ArrayList<>();
		for (String id : strings(arr(costs(), "fishFamily"))) {
			if (!have.contains(id)) {
				fish.add(buy(name(id), 3, id));
			}
		}
		fish.sort(Comparator.comparingDouble(Step::rate).thenComparing(Step::name));
		// only as many as are still needed, the cheapest ones
		return fish.stream().limit(Math.max(0, open)).map(PvUpgrades::single).toList();
	}

	// ---- minions -------------------------------------------------------------------------------

	private List<Chain> minions() {
		Map<String, Set<Integer>> crafted = PvWorldAreas.craftedMinions(data);
		Map<String, JsonObject> catalog = new HashMap<>();
		for (JsonElement element : market.minions()) {
			catalog.put(str(element.getAsJsonObject(), "id"), element.getAsJsonObject());
		}
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(lists(), "minions")) {
			for (Map.Entry<String, JsonElement> minion : element.getAsJsonArray().get(1).getAsJsonObject().entrySet()) {
				int highest = minion.getValue().getAsInt();
				int best = crafted.getOrDefault(minion.getKey(), Set.of()).stream().mapToInt(Integer::intValue).max().orElse(0);
				List<Step> chain = new ArrayList<>();
				for (int tier = best + 1; tier <= highest && tier < MINION_XP.length; tier++) {
					String recipe = str(obj(obj(costs(), "minionRecipes"), minion.getKey()), String.valueOf(tier));
					Cost cost = recipe.isEmpty() ? listed(catalog.get(minion.getKey()), tier) : recipe(recipe);
					chain.add(priced(name(minion.getKey()) + " Minion tier " + tier, MINION_XP[tier], cost,
							"A price of the recipe is missing."));
				}
				chains.add(new Chain(chain));
			}
		}
		return chains;
	}

	/** A minion recipe such as "80xINK_SACK:3&1xWOODEN_HOE"; "100C" are coins. */
	private Cost recipe(String recipe) {
		List<Part> parts = new ArrayList<>();
		for (String text : recipe.split("&")) {
			String one = text.trim();
			if (one.toUpperCase(Locale.ROOT).endsWith("C") && one.substring(0, one.length() - 1).matches("[0-9.]+")) {
				parts.add(part("Coins", 1, Double.parseDouble(one.substring(0, one.length() - 1))));
				continue;
			}
			Matcher matcher = RECIPE_PART.matcher(one);
			if (!matcher.matches()) {
				return new Cost(null, parts, false);
			}
			String id = matcher.group(2).trim();
			double count = Double.parseDouble(matcher.group(1));
			if (id.equalsIgnoreCase("PELTS")) {
				continue; // not bought with coins
			}
			Double unit = priceOf(id);
			if (unit == null) {
				unit = woodenTool(id);
			}
			parts.add(part(name(id), count, unit));
		}
		return sum(parts);
	}

	/** A wooden tool costs the logs it is made of. */
	private Double woodenTool(String id) {
		double logs = switch (id.toUpperCase(Locale.ROOT)) {
			case "WOODEN_SWORD" -> 0.625;
			case "WOODEN_HOE" -> 0.75;
			case "WOODEN_AXE", "WOODEN_PICKAXE" -> 1;
			case "WOODEN_SHOVEL" -> 0.5;
			default -> 0;
		};
		double cheapest = Double.POSITIVE_INFINITY;
		for (String log : new String[]{"LOG", "LOG:1", "LOG:2", "LOG:3", "LOG_2", "LOG_2:1"}) {
			Double price = priceOf(log);
			cheapest = price == null ? cheapest : Math.min(cheapest, price);
		}
		return logs > 0 && cheapest < Double.POSITIVE_INFINITY ? logs * cheapest : null;
	}

	/** The craft cost the website lists for a minion tier, used where there is no recipe. */
	private static Cost listed(JsonObject minion, int tier) {
		if (minion != null) {
			for (JsonElement element : arr(minion, "tiers")) {
				JsonObject one = element.getAsJsonObject();
				String status = str(one, "craftCostStatus");
				if ((int) num(one, "tier") == tier && (status.isEmpty() || status.equalsIgnoreCase("complete"))) {
					double coins = num(one, "craftCostCoins") > 0 ? num(one, "craftCostCoins") : num(one, "craftCost");
					return coins > 0 ? sum(List.of(part("Craft cost", 1, coins))) : new Cost(null, List.of(), false);
				}
			}
		}
		return new Cost(null, List.of(), false);
	}

	// ---- museum --------------------------------------------------------------------------------

	private List<Chain> museum() {
		JsonObject items = data.extras.museumItems();
		Set<String> donated = PvWorldAreas.donated(items, data.extras.museum());
		Set<String> wanted = new LinkedHashSet<>();
		for (String category : strings(arr(items, "category_order"))) {
			strings(arr(obj(items, "categories"), category)).stream().filter(key -> !key.isBlank())
					.forEach(key -> wanted.add(PvWorldAreas.museumId(items, key)));
		}
		List<Chain> chains = new ArrayList<>();
		for (String id : wanted) {
			double xp = num(obj(items, "itemToXp"), id);
			if (donated.contains(id) || xp <= 0 || MUSEUM_SKIPPED.matcher(id).matches()) {
				continue;
			}
			Cost cost = donation(id);
			boolean set = obj(items, "sets_to_items").has(id) || obj(items, "armor_to_id").has(id);
			String label = name(id) + (set ? " (set)" : "");
			if (cost.rusty()) {
				notForSale.add(single(new Step(label, xp, null, "Museum: earn the original first, Rusty only sells it again.", List.of())));
			} else {
				chains.add(single(priced(label, xp, cost, "Not all of it is sold.")));
			}
		}
		return chains;
	}

	/** What donating an entry of the museum costs; an armor set costs all its pieces. */
	private Cost donation(String id) {
		JsonObject items = data.extras.museumItems();
		String first = str(obj(items, "armor_to_id"), id);
		JsonArray set = arr(obj(items, "sets_to_items"), id);
		if (set.size() > 0 || !first.isEmpty()) {
			Set<String> pieces = new LinkedHashSet<>(strings(set));
			for (String piece : new String[]{"_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS"}) {
				if (obtain(id + piece, new HashSet<>()) != null) {
					pieces.add(id + piece);
				}
			}
			if (!first.isEmpty()) {
				pieces.add(first);
			}
			List<Part> parts = new ArrayList<>();
			boolean rusty = false;
			boolean any = false;
			for (String piece : pieces) {
				Cost one = obtain(piece, new HashSet<>());
				any |= one != null;
				rusty |= one != null && one.rusty();
				parts.add(part(name(piece), 1, one == null ? null : one.total()));
			}
			if (any) {
				return new Cost(sum(parts).total(), parts, rusty);
			}
		}
		List<String> ids = new ArrayList<>(List.of(id));
		if (!first.isEmpty()) {
			ids.add(first);
		}
		if (id.matches("THEORETICAL_HOE_[A-Z0-9]+_[123]")) {
			ids.add("THEORETICAL_HOE");
		}
		for (String one : ids) {
			Cost cost = obtain(one, new HashSet<>());
			if (cost != null) {
				return cost;
			}
		}
		return new Cost(null, List.of(), false);
	}

	/**
	 * The cheapest way to get one item: from a shop, on the market or by crafting it. null if there is none; rusty
	 * marks a price that only counts for somebody who had the item before.
	 */
	private Cost obtain(String id, Set<String> above) {
		if (above.size() > 12 || !above.add(id)) {
			return null;
		}
		try {
			Cost known = museumPrices.get(id);
			if (known != null) {
				return known;
			}
			Cost found = find(id, above);
			if (found != null) {
				museumPrices.put(id, found);
			}
			return found;
		} finally {
			above.remove(id);
		}
	}

	private Cost find(String id, Set<String> above) {
		JsonObject items = data.extras.museumItems();
		String plain = id.split(";")[0];
		Cost rusty = null;
		JsonObject fixed = has(obj(items, "npc_purchase_overrides"), id) ? obj(obj(items, "npc_purchase_overrides"), id)
				: obj(obj(items, "npc_purchase_overrides"), plain);
		if (num(fixed, "price") > 0) {
			boolean again = str(fixed, "priceOrigin").equalsIgnoreCase("rusty") || isRusty(str(fixed, "npcId"));
			Cost cost = new Cost(num(fixed, "price"), List.of(part(name(id), 1, num(fixed, "price"))), again);
			if (!again) {
				return cost;
			}
			rusty = cost;
		}
		Cost shop = null;
		for (JsonElement element : recipes(items, "npc_shop_recipes", id, plain)) {
			JsonObject recipe = element.getAsJsonObject();
			Double each = each(recipe, "costs", above);
			if (each == null) {
				continue;
			}
			boolean again = isRusty(str(recipe, "npcId"));
			Cost cost = new Cost(each, List.of(part(name(id), 1, each)), again);
			if (again) {
				rusty = rusty == null || each < rusty.total() ? cost : rusty;
			} else {
				shop = shop == null || each < shop.total() ? cost : shop;
			}
		}
		if (shop != null) {
			return shop;
		}
		PvMarket.Offer offer = prices.exact(id);
		if (offer != null) {
			return new Cost(offer.price(), List.of(part(name(id), 1, offer.price())), false);
		}
		Cost craft = null;
		for (JsonElement element : recipes(items, "crafting_recipes", id, plain)) {
			Double each = each(element.getAsJsonObject(), "ingredients", above);
			if (each != null && (craft == null || each < craft.total())) {
				craft = new Cost(each, List.of(part(name(id) + " (crafted)", 1, each)), false);
			}
		}
		return craft != null ? craft : rusty;
	}

	private static List<JsonElement> recipes(JsonObject items, String kind, String id, String plain) {
		List<JsonElement> list = new ArrayList<>(arr(obj(items, kind), id).asList());
		if (!plain.equals(id)) {
			list.addAll(arr(obj(items, kind), plain).asList());
		}
		return list;
	}

	/** The coins of one item of a recipe, or null if a part of it cannot be bought. */
	private Double each(JsonObject recipe, String field, Set<String> above) {
		double total = 0;
		JsonArray parts = arr(recipe, field);
		for (JsonElement element : parts) {
			JsonObject one = element.getAsJsonObject();
			String id = str(one, "itemId").trim().toUpperCase(Locale.ROOT);
			double count = num(one, "count");
			if (id.isEmpty() || count <= 0) {
				return null;
			}
			if (id.equals("SKYBLOCK_COIN")) {
				total += count;
				continue;
			}
			Cost cost = obtain(id, above);
			Double price = cost != null ? cost.rusty() ? null : cost.total() : priceOf(id);
			if (price == null || price <= 0) {
				return null;
			}
			total += price * count;
		}
		double made = Math.max(1, num(recipe, "outputCount"));
		return parts.size() > 0 && total > 0 ? total / made : null;
	}

	private static boolean isRusty(String npc) {
		String id = npc.toUpperCase(Locale.ROOT);
		return id.contains("RUSTY") && (id.equals("RUSTY_NPC") || id.contains("JANITOR"));
	}

	// ---- the smaller pages ---------------------------------------------------------------------

	private List<Chain> bank() {
		List<Step> bank = new ArrayList<>();
		for (String id : strings(arr(lists(), "bank"))) {
			JsonObject upgrade = obj(obj(costs(), "bank"), id);
			if (!data.tasks.contains(id) && upgrade.size() > 0) {
				bank.add(priced(str(upgrade, "label") + " bank account", num(obj(costs(), "bankXp"), id),
						components(arr(upgrade, "components")), "A price is missing."));
			}
		}
		List<Step> personal = new ArrayList<>();
		for (String id : strings(arr(lists(), "personalBank"))) {
			JsonObject upgrade = obj(obj(costs(), "personalBank"), id);
			if (!data.tasks.contains(id) && upgrade.size() > 0) {
				personal.add(priced("Personal bank " + str(upgrade, "label"), num(upgrade, "xpGain"),
						sum(List.of(part("Coins", 1, num(upgrade, "fixedCoins")))), "A price is missing."));
			}
		}
		return List.of(new Chain(bank), new Chain(personal));
	}

	private List<Chain> abiphone() {
		Set<String> have = PvAreas.contacts(data);
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(lists(), "contacts")) {
			JsonArray contact = element.getAsJsonArray(); // id, name
			String id = contact.get(0).getAsString().toLowerCase(Locale.ROOT);
			JsonObject need = obj(obj(costs(), "abiphone"), id);
			if (!have.contains(id) && need.size() > 0) {
				chains.add(single(priced(contact.get(1).getAsString(), 10, contact(need), "A price is missing.")));
			}
		}
		return chains;
	}

	/** What a contact asks for: all of its items, the cheapest of them, or the cheapest few of a kind. */
	private Cost contact(JsonObject need) {
		String mode = str(need, "mode");
		if (mode.equals("any")) {
			return arr(need, "components").asList().stream().map(one -> {
				JsonArray list = new JsonArray();
				list.add(one);
				return components(list);
			}).filter(cost -> cost.total() != null).min(Comparator.comparingDouble(Cost::total))
					.orElse(new Cost(null, List.of(), false));
		}
		if (!mode.equals("cheapest_n")) {
			return components(arr(need, "components"));
		}
		Map<String, PvMarket.Offer> candidates = new HashMap<>();
		for (String id : strings(arr(need, "candidateItemIds"))) {
			PvMarket.Offer offer = prices.find(id);
			if (offer != null) {
				candidates.put(offer.id(), offer);
			}
		}
		if (!str(need, "candidatePattern").isEmpty()) {
			Pattern pattern = Pattern.compile(str(need, "candidatePattern"), Pattern.CASE_INSENSITIVE);
			prices.all().stream().filter(offer -> pattern.matcher(offer.id()).find()).forEach(offer -> candidates.put(offer.id(), offer));
		}
		int count = Math.max(1, (int) num(need, "pickCount"));
		List<Part> parts = candidates.values().stream().sorted(Comparator.comparingDouble(PvMarket.Offer::price))
				.limit(count).map(offer -> part(name(offer.id()), 1, offer.price())).toList();
		return parts.size() < count ? new Cost(null, parts, false) : sum(parts);
	}

	private List<Chain> exports() {
		List<Chain> chains = new ArrayList<>();
		for (String id : strings(arr(lists(), "exports"))) {
			if (!data.tasks.contains(id)) {
				String item = id.replace("CARROLYN_EXPORT_CROP_", "");
				chains.add(single(item(name(item), 5, item, 3000, "No price is known for it.")));
			}
		}
		return chains;
	}

	private List<Chain> plots() {
		int unlocked = arr(data.extras.garden(), "unlocked_plots_ids").size();
		List<Step> chain = new ArrayList<>();
		for (JsonElement element : arr(costs(), "plots")) {
			JsonObject plot = element.getAsJsonObject();
			if (num(plot, "tier") > unlocked) {
				chain.add(priced(str(plot, "subtitle"), 5, components(arr(plot, "components")), "A price is missing."));
			}
		}
		return List.of(new Chain(chain));
	}

	/** The composter costs items and copper; copper is priced by the cheapest analysed greenhouse crop. */
	private List<Chain> composter() {
		JsonObject garden = data.extras.garden();
		if (!garden.has("composter_data")) {
			return List.of();
		}
		JsonObject own = PvAnalysis.first(obj(data.member, "garden_player_data"), obj(data.member, "garden"));
		JsonArray analysed = own.has("analyzed_greenhouse_crops") ? arr(own, "analyzed_greenhouse_crops")
				: arr(garden, "analyzed_greenhouse_crops");
		Set<String> unlocked = new HashSet<>();
		strings(analysed).forEach(crop -> unlocked.add(letters(crop)));
		Double copper = null;
		String from = "";
		for (JsonElement element : arr(costs(), "mutations")) {
			JsonObject crop = element.getAsJsonObject();
			if (!unlocked.contains(letters(str(crop, "key")))) {
				continue;
			}
			PvMarket.Offer offer = prices.find(strings(arr(crop, "priceItemIds")).toArray(String[]::new));
			if (offer != null && num(crop, "copperGain") > 0) {
				double each = (offer.price() + num(crop, "analysisCost")) / num(crop, "copperGain");
				if (copper == null || each < copper) {
					copper = each;
					from = str(crop, "label");
				}
			}
		}
		JsonObject levels = obj(obj(garden, "composter_data"), "upgrades");
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(costs(), "composter")) {
			JsonObject upgrade = element.getAsJsonObject();
			List<Step> chain = new ArrayList<>();
			for (JsonElement one : arr(upgrade, "tiers")) {
				JsonObject tier = one.getAsJsonObject();
				int level = (int) num(tier, "tier");
				if (level <= num(levels, str(upgrade, "key"))) {
					continue;
				}
				List<Part> parts = new ArrayList<>(components(arr(tier, "components")).parts());
				parts.add(part(from.isEmpty() ? "Copper" : "Copper (from " + from + ")", num(tier, "copperCost"), copper));
				double xp = level <= 7 ? 1 : level <= 13 ? 2 : level <= 19 ? 3 : 4;
				chain.add(priced(str(upgrade, "label") + " " + level, xp, sum(parts),
						copper == null ? "Copper has no price: no greenhouse crop is analysed." : "A price is missing."));
			}
			chains.add(new Chain(chain));
		}
		return chains;
	}

	private List<Chain> taming() {
		Set<String> given = new HashSet<>();
		strings(arr(obj(obj(data.member, "pets_data"), "pet_care"), "pet_types_sacrificed"))
				.forEach(pet -> given.add(pet.toUpperCase(Locale.ROOT)));
		List<Chain> chains = new ArrayList<>();
		for (String type : strings(arr(lists(), "tamingPets"))) {
			if (given.contains(type)) {
				continue;
			}
			String id = str(obj(obj(costs(), "taming"), type), "itemId");
			PvMarket.Offer offer = id.isEmpty() ? null : prices.exact(id);
			String label = PvPets.name(type) + " Pet";
			Double price = offer == null ? null : offer.price();
			chains.add(single(new Step(label, 10, price, price != null ? "" : id.isEmpty() ? "It cannot be bought." : "No price is known for it.",
					List.of(part(label, 1, price)))));
		}
		return chains;
	}

	private List<Chain> travel() {
		List<Chain> chains = new ArrayList<>();
		for (String id : strings(arr(lists(), "fastTravel"))) {
			if (data.tasks.contains(id)) {
				continue;
			}
			String place = id.replace("FAST_TRAVEL_", "");
			PvMarket.Offer offer = prices.exact(strings(arr(obj(costs(), "travel"), id)).toArray(String[]::new));
			if (offer == null) {
				// the cheapest scroll whose id has all the words of the place
				List<String> words = java.util.Arrays.stream(place.split("_")).filter(word -> word.length() >= 3).toList();
				offer = words.isEmpty() ? null : prices.all().stream()
						.filter(one -> one.id().matches("(?i).*(TRAVEL|SCROLL|PORTAL).*"))
						.filter(one -> words.stream().allMatch(one.id().toUpperCase(Locale.ROOT)::contains))
						.min(Comparator.comparingDouble(PvMarket.Offer::price)).orElse(null);
			}
			chains.add(single(new Step(name(place), 15, offer == null ? null : offer.price(),
					offer == null ? "No scroll is sold for it." : "",
					List.of(part(offer == null ? name(place) : name(offer.id()), 1, offer == null ? null : offer.price())))));
		}
		return chains;
	}

	private List<Chain> consumables() {
		List<Chain> chains = new ArrayList<>();
		for (PvAreas.Eaten one : PvAreas.eaten(data.member)) {
			if (!one.known() || one.count() >= one.max()) {
				continue;
			}
			double xp = num(obj(lists(), "consumableWeights"), one.name());
			String id = str(obj(costs(), "consumables"), one.name());
			List<Step> chain = new ArrayList<>();
			for (int use = (int) one.count() + 1; use <= one.max(); use++) {
				chain.add(item(one.name() + (one.max() > 1 ? " " + use + "/" + (int) one.max() : ""), xp, id, 1,
						id.isEmpty() ? "It cannot be bought." : "No price is known for it."));
			}
			chains.add(new Chain(chain));
		}
		return chains;
	}

	private List<Chain> essence() {
		JsonArray worth = arr(lists(), "essenceWeights");
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(lists(), "essencePerks")) {
			JsonArray perk = element.getAsJsonArray(); // id, highest level
			String id = perk.get(0).getAsString();
			int cap = perk.get(1).getAsInt();
			int split = id.indexOf("_ESSENCE_");
			if (split <= 0) {
				continue;
			}
			String kind = id.substring(0, split);
			JsonObject known = obj(obj(costs(), "essence"), id);
			String label = str(known, "name").isEmpty() ? name(id.substring(split + 9)) : str(known, "name");
			Double unit = priceOf("ESSENCE_" + kind);
			List<Step> chain = new ArrayList<>();
			for (int level = data.taskLevels.getOrDefault(id, 0) + 1; level <= cap && level <= worth.size(); level++) {
				JsonArray amounts = arr(known, "costs");
				double amount = level <= amounts.size() ? amounts.get(level - 1).getAsDouble() : 0;
				Part part = part(name(kind) + " Essence", amount, unit);
				Double price = amount > 0 ? part.total() : null;
				chain.add(new Step(label + " " + level + " (" + name(kind) + ")", worth.get(level - 1).getAsDouble(), price,
						price != null ? "" : amount > 0 ? "No price is known for the essence." : "The cost of this level is unknown.",
						amount > 0 ? List.of(part) : List.of()));
			}
			chains.add(new Chain(chain));
		}
		return chains;
	}

	/** Things that give XP but that the profile does not show: they are listed, and left out of the plan. */
	private List<Chain> untracked() {
		List<Chain> chains = new ArrayList<>();
		for (JsonElement element : arr(costs(), "untracked")) {
			JsonObject one = element.getAsJsonObject();
			double uses = num(one, "max");
			chains.add(single(item(str(one, "label") + " x" + (int) uses, uses * num(one, "xpPerUse"), str(one, "itemId"), uses,
					"No price is known for it.")));
		}
		for (int i = 1; i <= 10; i++) {
			chains.add(single(buy("Beacon signal strength " + i, 2, "SIGNAL_ENHANCER")));
		}
		for (int i = 1; i <= 5; i++) {
			chains.add(single(buy("Hootie: Great Carrot Candy " + i, 5, "GREAT_CARROT_CANDY")));
		}
		chains.add(single(buy("Hootie: Ultimate Carrot Candy", 15, "ULTIMATE_CARROT_CANDY")));
		for (JsonElement element : arr(costs(), "hootie")) {
			JsonObject one = element.getAsJsonObject();
			chains.add(single(priced("Hootie: " + str(one, "label"), num(one, "xpGain"),
					sum(List.of(part("Coins", 1, num(one, "price")))), "")));
		}
		chains.sort(Comparator.comparingDouble(chain -> chain.next().rate()));
		return chains;
	}

	// ---- the cheapest way to a level -----------------------------------------------------------

	/**
	 * The steps with the fewest coins that together give at least this much XP. Steps of a chain are only taken in
	 * their order, and a step without a price ends its chain.
	 */
	static Plan plan(List<Section> sections, double needed) {
		List<String> titles = new ArrayList<>();
		List<List<Step>> chains = new ArrayList<>();
		for (Section section : sections) {
			if (!section.counted()) {
				continue;
			}
			for (Chain chain : section.chains()) {
				List<Step> usable = new ArrayList<>();
				for (Step step : chain.steps()) {
					if (step.price() == null) {
						break;
					}
					usable.add(step);
				}
				// a step is stored as a byte below
				if (!usable.isEmpty()) {
					titles.add(section.title());
					chains.add(usable.subList(0, Math.min(usable.size(), 120)));
				}
			}
		}
		double most = chains.stream().flatMap(List::stream).mapToDouble(Step::xp).sum();
		int goal = (int) Math.ceil(Math.max(0, needed));
		int[] taken = new int[chains.size()];
		boolean enough = most >= goal;
		if (!enough || goal > 100_000) {
			enough = enough && goal <= 100_000;
			for (int i = 0; i < taken.length; i++) {
				taken[i] = chains.get(i).size();
			}
		} else if (goal > 0) {
			// the fewest coins for every amount of XP, one chain after the other
			int widest = chains.stream().mapToInt(chain -> (int) Math.round(chain.stream().mapToDouble(Step::xp).sum())).max().orElse(0);
			int states = goal + widest + 1;
			double[] coins = new double[states];
			java.util.Arrays.fill(coins, Double.POSITIVE_INFINITY);
			coins[0] = 0;
			byte[][] choice = new byte[chains.size()][states];
			for (int i = 0; i < chains.size(); i++) {
				double[] next = coins.clone();
				int xp = 0;
				double price = 0;
				List<Step> chain = chains.get(i);
				for (int k = 1; k <= chain.size(); k++) {
					xp += (int) Math.round(chain.get(k - 1).xp());
					price += chain.get(k - 1).price();
					// an amount that already reaches the goal needs nothing more
					for (int have = 0; have < goal && have + xp < states; have++) {
						if (coins[have] + price < next[have + xp]) {
							next[have + xp] = coins[have] + price;
							choice[i][have + xp] = (byte) k;
						}
					}
				}
				coins = next;
			}
			int end = -1;
			for (int have = goal; have < states; have++) {
				if (coins[have] < Double.POSITIVE_INFINITY && (end < 0 || coins[have] < coins[end])) {
					end = have;
				}
			}
			if (end < 0) {
				enough = false;
			} else {
				for (int i = chains.size() - 1; i >= 0; i--) {
					int k = choice[i][end];
					taken[i] = k;
					for (int step = 0; step < k; step++) {
						end -= (int) Math.round(chains.get(i).get(step).xp());
					}
				}
			}
		}
		List<Pick> picks = new ArrayList<>();
		double xp = 0;
		double coins = 0;
		for (int i = 0; i < taken.length; i++) {
			for (int k = 0; k < taken[i]; k++) {
				Step step = chains.get(i).get(k);
				picks.add(new Pick(titles.get(i), step));
				xp += step.xp();
				coins += step.price();
			}
		}
		picks.sort(Comparator.comparingDouble(pick -> pick.step().rate()));
		return new Plan(needed, xp, coins, enough, picks);
	}
}
