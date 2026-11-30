package net.parz.pv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.parz.Debug;
import net.parz.armor.HeadCatalog;
import net.parz.armor.SkinList;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/**
 * What the game knows about pets: names, head textures and XP per level. From the public SkyBlock item repository of
 * NotEnoughUpdates (MIT license), kept in the resource parz/pet_data.json.
 */
public final class PvPets {
	private static final List<String> RARITIES = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");

	public record Level(int level, int max, double into, double needed) {
		public boolean maxed() {
			return level >= max;
		}
	}

	private static JsonObject data;

	private PvPets() {
	}

	private static synchronized JsonObject data() {
		if (data == null) {
			data = new JsonObject();
			try (InputStream in = PvPets.class.getResourceAsStream("/parz/pet_data.json")) {
				if (in != null) {
					data = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}
			} catch (Exception e) {
				Debug.error("pet data", e);
			}
		}
		return data;
	}

	/** The rarity a pet has with its held item: a Tier Boost raises it by one. */
	public static String rarity(PvDetails.Pet pet) {
		int index = Math.max(0, RARITIES.indexOf(pet.tier()));
		if (pet.heldItem().contains("TIER_BOOST")) {
			index = Math.min(index + 1, RARITIES.size() - 1);
		}
		return RARITIES.get(index);
	}

	/** 0 for common up to 5 for mythic. */
	public static int rank(String rarity) {
		return Math.max(0, RARITIES.indexOf(rarity));
	}

	public static String name(String type) {
		String name = str(obj(obj(data(), "types"), type), "name");
		return name.isEmpty() ? title(type) : name;
	}

	public static String itemName(String id) {
		String name = str(obj(data(), "items"), id);
		return name.isEmpty() ? title(id.replaceFirst("^PET_ITEM_", "")) : name;
	}

	/** Every kind of pet there is. */
	public static List<String> types() {
		return new ArrayList<>(obj(data(), "types").keySet());
	}

	static String title(String id) {
		StringBuilder out = new StringBuilder();
		for (String word : id.toLowerCase(Locale.ROOT).split("_")) {
			if (!word.isEmpty()) {
				out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		return out.toString();
	}

	/** The texture of a pet: its skin if it wears one, otherwise the head of its kind and rarity; null if unknown. */
	public static String head(String type, String rarity, String skin) {
		if (skin != null && !skin.isEmpty()) {
			for (HeadCatalog.Head head : SkinList.skins()) {
				if (head.id().equals("PET_SKIN_" + skin)) {
					return head.hash();
				}
			}
		}
		JsonObject heads = obj(obj(obj(data(), "types"), type), "heads");
		for (int rank = rank(rarity); rank >= 0; rank--) {
			if (heads.has(String.valueOf(rank))) {
				return str(heads, String.valueOf(rank));
			}
		}
		for (Map.Entry<String, JsonElement> any : heads.entrySet()) {
			return any.getValue().getAsString();
		}
		return null;
	}

	/** The level a pet of this kind and rarity has with this much XP. */
	public static Level level(String type, String rarity, double xp) {
		JsonObject custom = obj(obj(data(), "custom"), type);
		JsonObject offsets = obj(data(), "offsets");
		JsonObject own = obj(custom, "rarity_offset");
		int offset = 0;
		for (int rank = rank(rarity); rank >= 0; rank--) {
			String key = RARITIES.get(rank);
			if (own.has(key) || offsets.has(key)) {
				offset = (int) num(own.has(key) ? own : offsets, key);
				break;
			}
		}
		int max = custom.has("max_level") ? (int) num(custom, "max_level") : 100;
		List<Double> steps = new ArrayList<>();
		var base = arr(data(), "levels");
		for (int i = offset; i < base.size() && steps.size() < 99; i++) {
			steps.add(base.get(i).getAsDouble());
		}
		if (custom.has("pet_levels")) {
			if ((int) num(custom, "type") == 2) {
				steps.clear();
			}
			arr(custom, "pet_levels").forEach(step -> steps.add(step.getAsDouble()));
		}
		int level = 1;
		double left = xp;
		while (level < max && level - 1 < steps.size() && left >= steps.get(level - 1)) {
			left -= steps.get(level - 1);
			level++;
		}
		double needed = level < max && level - 1 < steps.size() ? steps.get(level - 1) : 0;
		return new Level(level, max, left, needed);
	}
}
