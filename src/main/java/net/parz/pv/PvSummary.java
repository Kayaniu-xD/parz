package net.parz.pv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.bool;
import static net.parz.pv.PvJson.has;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/** The overview of one SkyBlock profile, as SkyPrizm calculates it. */
public record PvSummary(String name, String uuid, String profileId, String profileName, Double networth, int level,
		int magicalPower, String stage, String gameMode, boolean ironman, List<Progress> skills,
		Map<String, Integer> skillCaps, List<Progress> slayers, int catacombs, List<Progress> classes,
		List<Accessory> accessories) {

	/** An accessory of the player's bag: its name (with the color codes of the game), id and rarity. */
	public record Accessory(String name, String id, String rarity) {
	}

	/** A skill, slayer or dungeon class: its level and all the XP ever gained. */
	public record Progress(String key, String name, int level, double xp) {
	}

	static PvSummary parse(JsonObject json) {
		JsonObject summary = obj(json, "summary");
		if (str(json, "ign").isEmpty() || summary.size() == 0) {
			throw new PvApi.Problem("SkyPrizm sent no data for this player.");
		}
		Map<String, Integer> caps = new HashMap<>();
		for (Map.Entry<String, JsonElement> cap : obj(summary, "skillCaps").entrySet()) {
			if (cap.getValue().isJsonPrimitive()) {
				caps.put(cap.getKey(), cap.getValue().getAsInt());
			}
		}
		Double networth = has(summary, "networth") ? Double.valueOf(num(summary, "networth"))
				: has(json, "networth") ? Double.valueOf(num(json, "networth")) : null;
		return new PvSummary(str(json, "ign"), str(json, "uuid"), str(json, "profileId"), str(json, "profileName"), networth,
				(int) num(summary, "skyblockLevel"), (int) num(summary, "magicalPower"), str(obj(summary, "stage"), "label"),
				str(summary, "gameMode"), bool(summary, "isIronman"), progress(summary, "skills"), caps, progress(summary, "slayers"),
				(int) num(summary, "catacombsLevel"), progress(summary, "dungeonClasses"), accessories(summary));
	}

	private static List<Accessory> accessories(JsonObject json) {
		List<Accessory> list = new ArrayList<>();
		for (JsonElement element : arr(json, "accessories")) {
			if (element.isJsonObject()) {
				JsonObject entry = element.getAsJsonObject();
				list.add(new Accessory(str(entry, "name"), str(entry, "internalName"), str(entry, "rarity")));
			}
		}
		return list;
	}

	private static List<Progress> progress(JsonObject json, String key) {
		List<Progress> list = new ArrayList<>();
		for (JsonElement element : arr(json, key)) {
			if (element.isJsonObject()) {
				JsonObject entry = element.getAsJsonObject();
				list.add(new Progress(str(entry, "key"), str(entry, "name"), (int) num(entry, "level"), num(entry, "xp")));
			}
		}
		return list;
	}
}
