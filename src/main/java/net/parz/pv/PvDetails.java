package net.parz.pv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.bool;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/** The full data of one SkyBlock profile (the answer of the Hypixel API that SkyPrizm passes on). */
public record PvDetails(String profileId, List<Profile> profiles, String rank, int rankColor, List<String> socials,
		double skyblockXp, long firstJoin, double catacombsXp, List<Floor> floors, List<Floor> masterFloors, long secrets,
		Map<String, int[]> slayerKills, List<Pet> pets, List<Storage> storages, JsonObject member,
		Map<String, Integer> communityUpgrades, List<JsonObject> members) {

	public record Profile(String id, String name, boolean selected, String mode) {
	}

	/** One dungeon floor; bestMs is 0 without a time, bestScore -1 without a score. */
	public record Floor(int floor, int runs, int bestScore, long bestMs, String bestLabel) {
	}

	public record Pet(String type, String tier, double xp, boolean active, String heldItem, int candy, String skin) {
	}

	/** An item as the API has it (the old item format of SkyBlock), with its name and the text the search looks in. */
	public record Item(CompoundTag data, String name, String search) {
	}

	/** One page of a storage: its slots, null where nothing is. */
	public record Page(String title, List<Item> slots) {
	}

	public record Storage(String name, List<Page> pages) {
		public int items() {
			int count = 0;
			for (Page page : pages) {
				for (Item item : page.slots()) {
					if (item != null) {
						count++;
					}
				}
			}
			return count;
		}
	}

	private static final int PAGE = 45;

	static PvDetails parse(JsonObject json, String wantedProfile) {
		String uuid = plain(str(json, "uuid"));
		List<Profile> profiles = new ArrayList<>();
		JsonObject chosen = null;
		JsonObject selected = null;
		for (JsonElement element : arr(obj(json, "hypixel"), "profiles")) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject profile = element.getAsJsonObject();
			if (!obj(profile, "members").has(uuid)) {
				continue;
			}
			String id = str(profile, "profile_id");
			profiles.add(new Profile(id, str(profile, "cute_name"), bool(profile, "selected"), str(profile, "game_mode")));
			if (wantedProfile != null && plain(id).equals(plain(wantedProfile))) {
				chosen = profile;
			}
			if (selected == null || bool(profile, "selected")) {
				selected = profile;
			}
		}
		if (chosen == null) {
			chosen = selected;
		}
		if (chosen == null) {
			throw new PvApi.Problem("This player has no SkyBlock profile.");
		}
		JsonObject member = obj(obj(chosen, "members"), uuid);

		JsonObject player = obj(obj(json, "player"), "player");
		String rank = "";
		int color = 0xFFAAAAAA;
		String staff = str(player, "rank");
		if (!staff.isEmpty() && !staff.equals("NORMAL")) {
			rank = staff.replace('_', ' ');
			color = 0xFFFF5555;
		} else if (str(player, "monthlyPackageRank").equals("SUPERSTAR")) {
			rank = "MVP++";
			color = str(player, "monthlyRankColor").equals("AQUA") ? 0xFF55FFFF : 0xFFFFAA00;
		} else {
			String package_ = str(player, "newPackageRank");
			if (package_.startsWith("MVP") || package_.startsWith("VIP")) {
				rank = package_.replace("_PLUS", "+");
				color = package_.startsWith("MVP") ? 0xFF55FFFF : 0xFF55FF55;
			}
		}
		List<String> socials = new ArrayList<>();
		for (Map.Entry<String, JsonElement> link : obj(obj(player, "socialMedia"), "links").entrySet()) {
			if (link.getValue().isJsonPrimitive()) {
				String key = link.getKey().toLowerCase(Locale.ROOT);
				socials.add(Character.toUpperCase(key.charAt(0)) + key.substring(1) + ": " + link.getValue().getAsString());
			}
		}

		JsonObject dungeons = obj(member, "dungeons");
		JsonObject types = obj(dungeons, "dungeon_types");
		JsonObject normal = obj(types, "catacombs");
		Map<String, int[]> kills = new HashMap<>();
		for (Map.Entry<String, JsonElement> boss : obj(obj(member, "slayer"), "slayer_bosses").entrySet()) {
			if (boss.getValue().isJsonObject()) {
				int[] tiers = new int[5];
				for (int tier = 0; tier < tiers.length; tier++) {
					tiers[tier] = (int) num(boss.getValue().getAsJsonObject(), "boss_kills_tier_" + tier);
				}
				kills.put(boss.getKey(), tiers);
			}
		}
		List<Pet> pets = new ArrayList<>();
		for (JsonElement element : arr(obj(member, "pets_data"), "pets")) {
			if (element.isJsonObject()) {
				JsonObject pet = element.getAsJsonObject();
				pets.add(new Pet(str(pet, "type"), str(pet, "tier"), num(pet, "exp"), bool(pet, "active"), str(pet, "heldItem"),
						(int) num(pet, "candyUsed"), str(pet, "skin")));
			}
		}
		Map<String, Integer> community = new HashMap<>();
		for (JsonElement element : arr(obj(chosen, "community_upgrades"), "upgrade_states")) {
			if (element.isJsonObject()) {
				JsonObject upgrade = element.getAsJsonObject();
				community.merge(str(upgrade, "upgrade"), (int) num(upgrade, "tier"), Math::max);
			}
		}
		return new PvDetails(str(chosen, "profile_id"), profiles, rank, color, socials,
				num(obj(member, "leveling"), "experience"), (long) num(obj(member, "profile"), "first_join"),
				num(normal, "experience"), floors(normal, 0), floors(obj(types, "master_catacombs"), 1), (long) num(dungeons, "secrets"),
				kills, pets, storages(member), member, community, obj(chosen, "members").entrySet().stream()
				.filter(entry -> entry.getValue().isJsonObject()).map(entry -> entry.getValue().getAsJsonObject()).toList());
	}

	private static String plain(String id) {
		return id.replace("-", "").toLowerCase(Locale.ROOT);
	}

	private static List<Floor> floors(JsonObject type, int first) {
		List<Floor> floors = new ArrayList<>();
		for (int floor = first; floor <= 7; floor++) {
			String key = String.valueOf(floor);
			long best = 0;
			String label = "S+ PB";
			for (String[] time : new String[][]{{"fastest_time_s_plus", "S+ PB"}, {"fastest_time_s", "S PB"}, {"fastest_time", "PB"}}) {
				long value = (long) num(obj(type, time[0]), key);
				if (value > 0) {
					best = value;
					label = time[1];
					break;
				}
			}
			JsonObject scores = obj(type, "best_score");
			floors.add(new Floor(floor, (int) num(obj(type, "tier_completions"), key), has(scores, key) ? (int) num(scores, key) : -1, best, label));
		}
		return floors;
	}

	// ---- items ---------------------------------------------------------------------------------

	private static List<Storage> storages(JsonObject member) {
		JsonObject inventory = obj(member, "inventory");
		List<Storage> storages = new ArrayList<>();

		List<Item> main = items(obj(inventory, "inv_contents"));
		if (main.size() == 36) {
			// the hotbar is stored first, the game shows it below the rest
			List<Item> ordered = new ArrayList<>(main.subList(9, 36));
			ordered.addAll(main.subList(0, 9));
			main = ordered;
		}
		add(storages, "Inventory", paged(main, "Inventory"));

		List<Item> armor = new ArrayList<>(items(obj(inventory, "inv_armor")));
		java.util.Collections.reverse(armor); // helmet first
		add(storages, "Armor", paged(armor, "Armor"));
		add(storages, "Equipment", paged(items(obj(inventory, "equipment_contents")), "Equipment"));
		add(storages, "Wardrobe", wardrobe(obj(obj(member, "loadout"), "armor")));
		add(storages, "Ender Chest", paged(items(obj(inventory, "ender_chest_contents")), "Ender Chest"));

		List<Page> backpacks = new ArrayList<>();
		JsonObject packs = obj(inventory, "backpack_contents");
		for (String key : numbered(packs)) {
			String title = "Backpack " + (Integer.parseInt(key) + 1);
			backpacks.add(new Page(title, items(obj(packs, key))));
		}
		add(storages, "Backpacks", backpacks);

		JsonObject bags = obj(inventory, "bag_contents");
		add(storages, "Accessories", paged(items(obj(bags, "talisman_bag")), "Accessory Bag"));
		add(storages, "Vault", paged(items(obj(inventory, "personal_vault_contents")), "Personal Vault"));
		add(storages, "Potions", paged(items(obj(bags, "potion_bag")), "Potion Bag"));
		add(storages, "Quiver", paged(items(obj(bags, "quiver")), "Quiver"));
		add(storages, "Sacks", paged(items(obj(bags, "sacks_bag")), "Sack of Sacks"));
		return storages;
	}

	/** A storage without a single item is left out. */
	private static void add(List<Storage> storages, String name, List<Page> pages) {
		Storage storage = new Storage(name, pages);
		if (storage.items() > 0) {
			storages.add(storage);
		}
	}

	private static List<Page> paged(List<Item> items, String title) {
		List<Page> pages = new ArrayList<>();
		for (int from = 0; from < items.size(); from += PAGE) {
			pages.add(new Page(title, items.subList(from, Math.min(items.size(), from + PAGE))));
		}
		return pages;
	}

	/** The wardrobe sets side by side: one column per set, from the helmet down to the boots. */
	private static List<Page> wardrobe(JsonObject sets) {
		List<String> keys = numbered(sets);
		List<Page> pages = new ArrayList<>();
		String[] parts = {"HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS"};
		for (int from = 0; from < keys.size(); from += 9) {
			List<Item> slots = new ArrayList<>(java.util.Collections.nCopies(9 * parts.length, (Item) null));
			for (int column = 0; column < 9 && from + column < keys.size(); column++) {
				JsonObject set = obj(sets, keys.get(from + column));
				for (int row = 0; row < parts.length; row++) {
					List<Item> piece = items(obj(set, parts[row]));
					if (!piece.isEmpty()) {
						slots.set(row * 9 + column, piece.getFirst());
					}
				}
			}
			pages.add(new Page("Wardrobe sets " + keys.get(from) + " - " + keys.get(Math.min(keys.size(), from + 9) - 1), slots));
		}
		return pages;
	}

	private static List<String> numbered(JsonObject json) {
		return json.keySet().stream().filter(key -> key.matches("\\d{1,4}"))
				.sorted(Comparator.comparingInt(Integer::parseInt)).toList();
	}

	/** The slots of one item list ({"type": 0, "data": "base64 of gzipped NBT"}); empty if there is none. */
	private static List<Item> items(JsonObject blob) {
		List<Item> items = new ArrayList<>();
		String data = str(blob, "data");
		if (data.isEmpty()) {
			return items;
		}
		try {
			CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(Base64.getDecoder().decode(data)),
					NbtAccounter.create(64L * 1024 * 1024));
			ListTag list = root.getListOrEmpty("i");
			for (Tag entry : list) {
				if (!(entry instanceof CompoundTag item) || !item.contains("id")) {
					items.add(null);
					continue;
				}
				CompoundTag display = item.getCompoundOrEmpty("tag").getCompoundOrEmpty("display");
				String name = clean(display.getStringOr("Name", ""));
				StringBuilder search = new StringBuilder(name);
				for (Tag line : display.getListOrEmpty("Lore")) {
					line.asString().ifPresent(text -> search.append('\n').append(clean(text)));
				}
				items.add(new Item(item, name, search.toString().toLowerCase(Locale.ROOT)));
			}
		} catch (Exception e) {
			net.parz.Debug.error("profile viewer items", e);
		}
		return items;
	}

	private static String clean(String text) {
		return text.replaceAll("§.", "");
	}
}
