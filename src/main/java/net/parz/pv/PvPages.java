package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.parz.Debug;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static net.parz.pv.PvAnalysis.done;
import static net.parz.pv.PvAnalysis.first;
import static net.parz.pv.PvAnalysis.progress;
import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.bool;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/** The tabs Combat, Mining, Foraging (with their skill trees), Accessories and Attributes of the profile viewer. */
final class PvPages {
	private static final int CELL = 20;

	private final PvScreen screen;
	/** The loadout of each skill tree that is shown (1 to 5), 0 = the one in use. */
	private final Map<String, Integer> loadouts = new HashMap<>();
	private JsonObject accessoryList;
	private JsonObject attributeList;
	private boolean askedAccessories = false;
	private boolean askedAttributes = false;
	private static JsonObject views;

	PvPages(PvScreen screen) {
		this.screen = screen;
	}

	static synchronized JsonObject views() {
		if (views == null) {
			views = new JsonObject();
			try (InputStream in = PvPages.class.getResourceAsStream("/parz/pv_views.json")) {
				if (in != null) {
					views = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}
			} catch (Exception e) {
				Debug.error("profile viewer trees", e);
			}
		}
		return views;
	}

	/** A card of the analysis (its lists), or null while it loads. */
	private PvAnalysis.Card card(PvAnalysis.Result result, String id) {
		for (PvAnalysis.Card card : result.cards()) {
			if (card.id().equals(id)) {
				return card;
			}
		}
		return null;
	}

	// ---- combat --------------------------------------------------------------------------------

	int combat(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		int start = y;
		JsonObject member = screen.details.member();
		for (PvSummary.Progress skill : screen.summary.skills()) {
			if (skill.key().equals("combat")) {
				PvLevels.Step step = PvLevels.skill("combat", skill.level(), screen.summary.skillCaps().getOrDefault("combat", 60), skill.xp());
				screen.progressBox(g, screen.cx, y, screen.cw, Items.STONE_SWORD, "Combat Skill",
						"Lvl " + step.level() + (step.maxed() ? " (MAX)" : ""), step.maxed()
								? "+" + PvScreen.compact(step.into()) + " XP over the cap"
								: PvScreen.compact(step.into()) + " / " + PvScreen.compact(step.needed()) + " XP",
						step.maxed() ? 1 : step.fraction(), step.maxed());
				y += 33;
			}
		}
		PvAnalysis.Result result = screen.analysisResult();
		PvAnalysis.Card bestiary = result == null ? null : card(result, "bestiary");
		JsonObject stats = obj(member, "player_stats");
		double slayerXp = screen.summary.slayers().stream().mapToDouble(PvSummary.Progress::xp).sum();
		JsonObject nether = obj(member, "nether_island_player_data");
		String families = "...";
		if (bestiary != null) {
			families = bestiary.available() ? bestiary.groups().stream().mapToLong(PvAnalysis.Group::finished).sum() + " / "
					+ bestiary.groups().stream().mapToLong(group -> group.entries().size()).sum() : "API off";
		}
		String mythological = "...";
		if (result != null) {
			mythological = "-";
			PvAnalysis.Card tasks = card(result, "slaying-tasks");
			if (tasks != null && !tasks.groups().isEmpty() && !tasks.groups().getFirst().entries().isEmpty()) {
				mythological = tasks.available() ? tasks.groups().getFirst().entries().getFirst().text() : "API off";
			}
		}
		y = screen.statBoxes(g, y, List.of(
				new String[]{"Slayer XP", PvScreen.whole(slayerXp)},
				new String[]{"Bestiary families maxed", families},
				new String[]{"Mythological kills", mythological},
				new String[]{"Crimson reputation", PvScreen.whole(num(nether, "barbarians_reputation") + num(nether, "mages_reputation"))},
				new String[]{"Total kills", PvScreen.whole(num(obj(stats, "kills"), "total"))},
				new String[]{"Total deaths", PvScreen.whole(num(obj(stats, "deaths"), "total"))},
				new String[]{"Highest damage", PvScreen.compact(num(stats, "highest_damage"))},
				new String[]{"Highest critical hit", PvScreen.compact(num(stats, "highest_critical_damage"))}));

		List<PvAnalysis.Group> groups = new ArrayList<>();
		groups.add(mostKilled(obj(stats, "kills"), "Most killed", "kills"));
		groups.add(mostKilled(obj(stats, "deaths"), "Died to most often", "deaths"));
		if (bestiary != null && bestiary.available()) {
			List<PvAnalysis.Entry> zones = new ArrayList<>();
			for (PvAnalysis.Group zone : bestiary.groups()) {
				zones.add(progress(zone.title(), zone.finished(), zone.entries().size()));
			}
			groups.add(new PvAnalysis.Group("Bestiary families maxed per area", zones));
		}
		groups.removeIf(group -> group.entries().isEmpty());
		return screen.groups(g, y, top, groups) - start;
	}

	/** The ten largest entries of a kill or death list. */
	private static PvAnalysis.Group mostKilled(JsonObject counts, String title, String word) {
		List<Map.Entry<String, JsonElement>> list = new ArrayList<>(counts.entrySet().stream()
				.filter(entry -> !entry.getKey().equals("total") && entry.getValue().isJsonPrimitive()
						&& entry.getValue().getAsJsonPrimitive().isNumber()).toList());
		list.sort(Comparator.comparingDouble((Map.Entry<String, JsonElement> entry) -> entry.getValue().getAsDouble()).reversed());
		List<PvAnalysis.Entry> entries = new ArrayList<>();
		for (Map.Entry<String, JsonElement> entry : list.subList(0, Math.min(10, list.size()))) {
			entries.add(new PvAnalysis.Entry(PvPets.title(entry.getKey()), 0,
					PvAnalysis.number(entry.getValue().getAsDouble()) + " " + word));
		}
		return new PvAnalysis.Group(title, entries);
	}

	// ---- mining and foraging -------------------------------------------------------------------

	int mining(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		int start = y;
		JsonObject member = screen.details.member();
		JsonObject core = obj(member, "mining_core");
		List<String[]> stats = new ArrayList<>();
		for (String kind : new String[]{"mithril", "gemstone", "glacite"}) {
			double unspent = num(core, "powder_" + kind);
			double spent = num(core, "powder_spent_" + kind);
			stats.add(new String[]{PvPets.title(kind) + " powder", PvAnalysis.number(unspent) + " (" + PvAnalysis.number(spent) + " spent)"});
		}
		stats.add(new String[]{"Nucleus runs", PvScreen.whole(num(obj(obj(member, "leveling"), "completions"), "NUCLEUS_RUNS"))});
		stats.add(new String[]{"Fossils donated", arr(obj(member, "glacite_player_data"), "fossils_donated").size() + " / 8"});
		stats.add(new String[]{"Mineshafts entered", PvScreen.whole(num(obj(member, "glacite_player_data"), "mineshafts_entered"))});
		y = screen.statBoxes(g, y, stats);
		y = tree(g, y, top, "mining", "Heart of the Mountain", "HOTM");
		PvAnalysis.Result result = screen.analysisResult();
		PvAnalysis.Card card = result == null ? null : card(result, "mining");
		if (card != null && card.available()) {
			y = screen.groups(g, y, top, card.groups());
		}
		return y - start;
	}

	int foraging(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		int start = y;
		JsonObject member = screen.details.member();
		JsonObject player = obj(member, "player_data");
		JsonObject perks = obj(player, "perks");
		JsonObject foraging = obj(member, "foraging");
		JsonObject core = first(obj(member, "foraging_core"), obj(player, "foraging_core"), obj(foraging, "foraging_core"));
		JsonObject gifts = first(obj(member, "tree_gifts"), obj(player, "tree_gifts"), obj(foraging, "tree_gifts"));
		List<String[]> stats = new ArrayList<>();
		stats.add(new String[]{"Foraging level cap", screen.summary.skillCaps().getOrDefault("foraging", 0) + " / 57"});
		stats.add(new String[]{"Agatha power", PvScreen.whole(num(perks, "agatha_power")) + " / 5"});
		stats.add(new String[]{"Agatha mangrove fortune", PvScreen.whole(num(perks, "agatha_mangrove_fortune")) + " / 50"});
		stats.add(new String[]{"Agatha fig fortune", PvScreen.whole(num(perks, "agatha_fig_fortune")) + " / 50"});
		// the game keeps all whispers ever earned, and what each setup of the tree has spent of them
		int shown = shownLoadout(obj(member, "skill_tree"), "foraging");
		for (String kind : new String[]{"forest", "desert"}) {
			JsonObject whispers = obj(obj(core, "whispers"), kind);
			double spent = num(obj(whispers, String.valueOf(shown)), "spent");
			double unspent = Math.max(0, num(whispers, "total") - spent);
			if (kind.equals("forest") && !has(whispers, "total")) {
				// older data keeps the unspent and the spent ones apart
				unspent = num(core, "forests_whispers");
				spent = num(core, "forests_whispers_spent");
			}
			stats.add(new String[]{PvPets.title(kind) + " whispers", PvAnalysis.number(unspent) + " (" + PvAnalysis.number(spent) + " spent)"});
		}
		stats.add(new String[]{"Fig gifts", PvScreen.whole(num(gifts, "FIG"))});
		stats.add(new String[]{"Mangrove gifts", PvScreen.whole(num(gifts, "MANGROVE"))});
		stats.add(new String[]{"Helix gifts", PvScreen.whole(num(gifts, "HELIX"))});
		y = screen.statBoxes(g, y, stats);
		y = tree(g, y, top, "foraging", "Heart of the Forest", "HOTF");
		PvAnalysis.Result result = screen.analysisResult();
		PvAnalysis.Card card = result == null ? null : card(result, "foraging");
		if (card != null && card.available()) {
			y = screen.groups(g, y, top, card.groups());
		}
		return y - start;
	}

	/** The setup of a skill tree that is shown: the one clicked, otherwise the one in use. */
	private int shownLoadout(JsonObject tree, String skill) {
		int clicked = loadouts.getOrDefault(skill, 0);
		return clicked != 0 ? clicked : Math.max(1, (int) num(obj(tree, "selected_skill_tree_slot"), skill));
	}

	/** A skill tree like in the game: the highest tier at the top, one item per perk. Returns the height below it. */
	private int tree(GuiGraphicsExtractor g, int y, int top, String skill, String title, String abbreviation) {
		JsonObject member = screen.details.member();
		JsonObject tree = obj(member, "skill_tree");
		JsonObject data = obj(obj(views(), "trees"), skill);
		if (tree.size() == 0 || data.size() == 0) {
			screen.text(g, title + ": hidden by the player's API settings.", screen.cx, y + 4, PvScreen.DIM);
			return y + 18;
		}
		double xp = num(obj(tree, "experience"), skill);
		JsonArray tiers = arr(data, "tiers");
		int tier = 0;
		for (int i = 0; i < tiers.size(); i++) {
			if (xp >= tiers.get(i).getAsJsonArray().get(0).getAsDouble()) {
				tier = i + 1;
			}
		}
		int shown = shownLoadout(tree, skill);
		JsonObject levels = obj(obj(tree, "nodes"), shown == 1 ? skill : skill + "_" + shown);
		String selected = str(obj(tree, "selected_ability"), skill);

		y += 4;
		screen.text(g, title + "   " + abbreviation + " " + tier + " / " + tiers.size(), screen.cx, y + 3, PvScreen.GOLD);
		// the saved perk setups
		int x = screen.cx + screen.cw - 5 * 17;
		screen.right(g, "Loadout", x - 4, y + 3, PvScreen.DIM);
		for (int slot = 1; slot <= 5; slot++) {
			String key = slot == 1 ? skill : skill + "_" + slot;
			boolean used = obj(obj(tree, "nodes"), key).size() > 0;
			int bx = x + (slot - 1) * 17;
			PvStyle.box(g, bx, y, bx + 15, y + 14, slot == shown ? PvStyle.PICKED : used && screen.hovered(bx, y, 15, 14) ? PvScreen.HOVER : PvScreen.BOX);
			g.centeredText(screen.font(), String.valueOf(slot), bx + 8, y + 3, used ? PvScreen.TEXT : 0xFF6E6E6E);
			if (used) {
				int chosen = slot;
				screen.area(bx, y, 15, 14, top, () -> loadouts.put(skill, chosen));
			}
		}
		y += 18;

		int rows = tiers.size();
		int gridX = screen.cx + 34;
		for (int row = rows; row >= 1; row--) {
			int by = y + (rows - row) * CELL;
			screen.text(g, "T" + row, screen.cx + 4, by + 5, row <= tier ? PvScreen.TEXT : 0xFF6E6E6E);
		}
		for (JsonElement element : arr(data, "nodes")) {
			JsonObject node = element.getAsJsonObject();
			int bx = gridX + ((int) num(node, "column") - 1) * CELL;
			int by = y + (rows - (int) num(node, "tier")) * CELL;
			if (by <= top - CELL || by >= screen.cy + screen.ch) {
				continue;
			}
			String id = str(node, "id");
			List<String> names = new ArrayList<>(List.of(id));
			names.addAll(PvAnalysis.strings(arr(node, "aliases")));
			int level = 0;
			boolean off = false;
			boolean chosen = false;
			for (String name : names) {
				if (levels.has(name)) {
					level = (int) num(levels, name);
					off = levels.has("toggle_" + name) && !bool(levels, "toggle_" + name);
				}
				chosen |= name.equals(selected);
			}
			int max = (int) num(node, "max");
			ItemStack icon = new ItemStack(nodeIcon(skill, str(node, "kind"), level, max, chosen));
			if (chosen && level > 0) {
				icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			}
			PvStyle.box(g, bx, by, bx + 19, by + 19, level <= 0 ? PvScreen.SLOT : level >= max ? PvStyle.DONE : PvStyle.CARD);
			g.item(icon, bx + 1, by + 1);
			if (level > 1) {
				g.itemDecorations(screen.font(), icon, bx + 1, by + 1, String.valueOf(level));
			}
			if (off) {
				PvStyle.box(g, bx, by, bx + 19, by + 19, 0x80000000);
			}
			if (screen.hovered(bx, by, 19, 19)) {
				screen.tooltip = List.of(Component.literal(str(node, "name")),
						Component.literal("§7Level " + level + " / " + max),
						Component.literal(level <= 0 ? "§cLocked" : (off ? "§eDisabled" : chosen ? "§aSelected ability"
								: level >= max ? "§aMaxed" : "§eUnlocked")));
			}
		}
		// what has been earned and spent, right of the tree
		int info = gridX + 7 * CELL + 10;
		int line = y + 4;
		screen.text(g, "Tree XP", info, line, PvScreen.DIM);
		screen.text(g, PvScreen.whole(xp), info, line + 11, PvStyle.AQUA);
		JsonObject tokens = obj(tree, "tokens_spent");
		String tokenKey = (skill.equals("mining") ? "mountain" : "forest") + (shown == 1 ? "" : "_" + shown);
		screen.text(g, "Tokens spent", info, line + 28, PvScreen.DIM);
		screen.text(g, PvScreen.whole(num(tokens, tokenKey)), info, line + 39, PvStyle.AQUA);
		String ability = "";
		for (JsonElement element : arr(data, "nodes")) {
			JsonObject node = element.getAsJsonObject();
			if (str(node, "id").equals(selected) || PvAnalysis.strings(arr(node, "aliases")).contains(selected)) {
				ability = str(node, "name");
			}
		}
		screen.text(g, "Ability", info, line + 56, PvScreen.DIM);
		screen.text(g, screen.fit(ability.isEmpty() ? "-" : ability, screen.cx + screen.cw - info), info, line + 67, PvStyle.GREEN);
		return y + rows * CELL + 4;
	}

	/** The items the website draws the perks with. */
	private static Item nodeIcon(String skill, String kind, int level, int max, boolean chosen) {
		boolean locked = level <= 0;
		boolean maxed = level >= max;
		if (skill.equals("foraging")) {
			if (kind.equals("permanent")) {
				return maxed ? Items.MANGROVE_WOOD : Items.MANGROVE_ROOTS;
			}
			if (kind.equals("ability")) {
				return locked ? Items.PALE_OAK_SAPLING : Items.OAK_SAPLING;
			}
			return locked ? Items.PALE_OAK_BUTTON : maxed ? Items.OAK_LOG : Items.STRIPPED_OAK_LOG;
		}
		if (kind.equals("permanent")) {
			return locked ? Items.BEDROCK : Items.REDSTONE_BLOCK;
		}
		if (kind.equals("ability")) {
			return locked ? Items.COAL_BLOCK : chosen ? Items.EMERALD_BLOCK : Items.REDSTONE_BLOCK;
		}
		return maxed ? Items.DIAMOND : locked ? Items.COAL : Items.EMERALD;
	}

	// ---- accessories ---------------------------------------------------------------------------

	private static final String[] RARITIES = {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL",
			"VERY_SPECIAL"};

	int accessories(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		askAccessories();
		int start = y;
		JsonObject bag = obj(screen.details.member(), "accessory_bag_storage");
		List<PvSummary.Accessory> owned = screen.summary.accessories();
		y = screen.statBoxes(g, y, List.of(
				new String[]{"Magical power", PvScreen.whole(screen.summary.magicalPower())},
				new String[]{"Highest magical power", PvScreen.whole(num(bag, "highest_magical_power"))},
				new String[]{"Accessories", PvScreen.whole(owned.size())},
				new String[]{"Bag upgrades", PvScreen.whole(num(bag, "bag_upgrades_purchased")) + " / 99"},
				new String[]{"Selected power", str(bag, "selected_power").isEmpty() ? "-" : PvPets.title(str(bag, "selected_power"))},
				new String[]{"Powers unlocked", PvScreen.whole(arr(bag, "unlocked_powers").size())}));

		List<PvAnalysis.Group> groups = new ArrayList<>();
		for (int rank = RARITIES.length - 1; rank >= 0; rank--) {
			List<PvAnalysis.Entry> entries = new ArrayList<>();
			for (PvSummary.Accessory one : owned) {
				if (one.rarity().equals(RARITIES[rank])) {
					entries.add(new PvAnalysis.Entry(one.name(), 1, ""));
				}
			}
			if (!entries.isEmpty()) {
				groups.add(new PvAnalysis.Group(PvPets.title(RARITIES[rank]) + " accessories", entries));
			}
		}
		if (accessoryList == null) {
			screen.text(g, "Loading the missing accessories ...", screen.cx, y + 4, PvScreen.DIM);
			y += 16;
		} else {
			groups.addAll(0, missingAccessories());
		}
		return screen.groups(g, y, top, groups) - start;
	}

	private void askAccessories() {
		if (!askedAccessories) {
			askedAccessories = true;
			screen.later(PvApi.accessoryList(), answer -> accessoryList = answer);
		}
	}

	/** What is not in the accessory bag yet; empty while the list of all accessories is loading. */
	List<PvAnalysis.Group> missingAccessories() {
		askAccessories();
		PvMarket market = screen.market();
		return accessoryList == null ? List.of()
				: missing(screen.summary.accessories(), accessoryList, market == null ? null : market.prices());
	}

	/** An accessory that can still be got; from is the id of the one in the bag that it upgrades, or null. */
	record Wanted(String id, String name, String rarity, String from) {
	}

	/**
	 * What can still be got: the next step of every upgrade line that is started, and the accessories of which no
	 * version is in the bag.
	 */
	static List<Wanted> wanted(List<PvSummary.Accessory> owned, JsonObject list) {
		JsonObject rules = obj(list, "rules");
		Set<String> have = new HashSet<>();
		owned.forEach(one -> have.add(one.id()));
		// different ids of one and the same accessory
		for (Map.Entry<String, JsonElement> alias : obj(rules, "aliases").entrySet()) {
			if (alias.getValue().isJsonArray()) {
				List<String> same = new ArrayList<>(PvAnalysis.strings(alias.getValue().getAsJsonArray()));
				same.add(alias.getKey());
				if (same.stream().anyMatch(have::contains)) {
					have.addAll(same);
				}
			}
		}
		Set<String> covered = new HashSet<>(have);
		Set<String> later = new HashSet<>();
		Map<String, String> next = new LinkedHashMap<>();
		for (JsonElement element : arr(rules, "upgradeChains")) {
			if (!element.isJsonArray()) {
				continue;
			}
			List<String> chain = PvAnalysis.strings(element.getAsJsonArray());
			int best = -1;
			for (int i = 0; i < chain.size(); i++) {
				if (have.contains(chain.get(i))) {
					best = i;
				}
			}
			for (int i = 0; i <= best; i++) {
				covered.add(chain.get(i));
			}
			if (best >= 0 && best + 1 < chain.size()) {
				next.put(chain.get(best + 1), chain.get(best));
			}
			// of a line only its first open step is listed
			for (int i = Math.max(best + 2, 1); i < chain.size(); i++) {
				later.add(chain.get(i));
			}
		}
		Set<String> ignored = new HashSet<>(PvAnalysis.strings(arr(rules, "ignoredAccessories")));
		List<Wanted> wanted = new ArrayList<>();
		for (JsonElement element : arr(list, "catalog")) {
			JsonObject item = element.getAsJsonObject();
			String id = str(item, "id");
			if (!covered.contains(id) && !ignored.contains(id) && (next.containsKey(id) || !later.contains(id))) {
				wanted.add(new Wanted(id, str(item, "name"), str(item, "rarity"), next.get(id)));
			}
		}
		return wanted;
	}

	private static List<PvAnalysis.Group> missing(List<PvSummary.Accessory> owned, JsonObject list, PvMarket.Prices prices) {
		Map<String, String> names = new HashMap<>();
		for (JsonElement element : arr(list, "catalog")) {
			JsonObject item = element.getAsJsonObject();
			names.put(str(item, "id"), str(item, "name"));
		}
		List<PvAnalysis.Entry> upgrades = new ArrayList<>();
		List<PvAnalysis.Entry> none = new ArrayList<>();
		List<Wanted> wanted = new ArrayList<>(wanted(owned, list));
		// the cheapest first, those that are not sold at the end; by name while the prices are not there
		wanted.sort(Comparator.comparingDouble((Wanted one) -> {
			PvMarket.Offer offer = prices == null ? null : prices.find(one.id());
			return offer == null ? Double.MAX_VALUE : offer.price();
		}).thenComparing(Wanted::name));
		for (Wanted one : wanted) {
			if (one.from() != null) {
				upgrades.add(new PvAnalysis.Entry(one.name(), 0,
						"from " + names.getOrDefault(one.from(), PvPets.title(one.from()))));
			} else if (prices == null) {
				none.add(new PvAnalysis.Entry(one.name(), 0, PvPets.title(one.rarity())));
			} else {
				// the price takes the place of the rarity, which the color of the name still tells
				PvMarket.Offer offer = prices.find(one.id());
				none.add(new PvAnalysis.Entry(rarityCode(one.rarity()) + one.name(), 0,
						offer == null ? "Not sold" : PvScreen.compact(offer.price())));
			}
		}
		upgrades.sort(Comparator.comparing(PvAnalysis.Entry::name));
		List<PvAnalysis.Group> groups = new ArrayList<>();
		if (!upgrades.isEmpty()) {
			groups.add(new PvAnalysis.Group("Possible upgrades", upgrades));
		}
		if (!none.isEmpty()) {
			groups.add(new PvAnalysis.Group("Missing accessories", none));
		}
		return groups;
	}

	/** The color code of an item name of this rarity, as in the game. */
	static String rarityCode(String rarity) {
		return switch (rarity) {
			case "UNCOMMON" -> "§a";
			case "RARE" -> "§9";
			case "EPIC" -> "§5";
			case "LEGENDARY" -> "§6";
			case "MYTHIC" -> "§d";
			case "DIVINE" -> "§b";
			case "SPECIAL", "VERY_SPECIAL" -> "§c";
			default -> "§f";
		};
	}

	// ---- attributes ----------------------------------------------------------------------------

	int attributes(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		if (!askedAttributes) {
			askedAttributes = true;
			screen.later(PvApi.attributeList(), answer -> attributeList = answer);
		}
		if (attributeList == null) {
			screen.text(g, "Loading the attributes ...", screen.cx, y + 2, PvScreen.DIM);
			return 14;
		}
		JsonObject stacks = obj(obj(screen.details.member(), "attributes"), "stacks");
		if (attributeList.size() == 0 || stacks.size() == 0) {
			screen.text(g, attributeList.size() == 0 ? "The attribute list could not be loaded."
					: "No attributes: none yet, or hidden by the API settings.", screen.cx, y + 2, PvScreen.DIM);
			return 14;
		}
		int start = y;
		JsonObject thresholds = obj(views(), "attributeTiers");
		List<PvAnalysis.Group> groups = new ArrayList<>();
		List<String[]> boxes = new ArrayList<>();
		int maxedAll = 0;
		int all = 0;
		for (String rarity : new String[]{"common", "uncommon", "rare", "epic", "legendary"}) {
			JsonArray steps = arr(thresholds, rarity);
			List<PvAnalysis.Entry> entries = new ArrayList<>();
			int tiers = 0;
			int maxed = 0;
			for (Map.Entry<String, JsonElement> entry : attributeList.entrySet()) {
				if (!entry.getValue().isJsonObject() || entry.getKey().equalsIgnoreCase("reptiloid")
						|| !str(entry.getValue().getAsJsonObject(), "rarity").equalsIgnoreCase(rarity)) {
					continue;
				}
				JsonObject attribute = entry.getValue().getAsJsonObject();
				double have = Math.floor(Math.max(0, num(stacks, entry.getKey())));
				double needed = 0;
				int tier = 0;
				double most = 0;
				for (JsonElement step : steps) {
					most += step.getAsDouble();
				}
				for (JsonElement step : steps) {
					needed += step.getAsDouble();
					if (have < needed) {
						break;
					}
					tier++;
				}
				tiers += tier;
				maxed += tier >= steps.size() ? 1 : 0;
				String name = str(attribute, "name").isEmpty() ? PvPets.title(entry.getKey()) : str(attribute, "name");
				String shard = str(attribute, "shard"); // what the attribute is made of, sold in the Bazaar
				entries.add(new PvAnalysis.Entry(name, steps.isEmpty() ? 0 : (double) tier / steps.size(),
						"T" + tier + "  " + PvScreen.whole(Math.min(have, most)) + "/" + PvScreen.whole(most),
						shard.isEmpty() ? null : shard));
			}
			if (entries.isEmpty()) {
				continue;
			}
			entries.sort(Comparator.comparing(PvAnalysis.Entry::name));
			groups.add(new PvAnalysis.Group(PvPets.title(rarity) + " attributes", entries));
			boxes.add(new String[]{PvPets.title(rarity), Math.round(100.0 * tiers / (steps.size() * entries.size())) + "%  ("
					+ maxed + "/" + entries.size() + " maxed)"});
			maxedAll += maxed;
			all += entries.size();
		}
		boxes.add(new String[]{"All attributes", maxedAll + " / " + all + " maxed"});
		y = screen.statBoxes(g, y, boxes);
		return screen.groups(g, y, top, groups) - start;
	}
}
