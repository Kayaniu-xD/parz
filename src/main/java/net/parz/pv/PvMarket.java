package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the upgrades of the profile viewer are worked out with: the item prices and the lists of SkyPrizm.
 *
 * @param oldPrices true if the current prices could not be loaded and the website's saved ones are used
 */
record PvMarket(Prices prices, JsonObject petAuctions, JsonArray minions, JsonObject neuPets, JsonObject accessories,
		JsonObject attributes, boolean oldPrices) {

	private static final String[] PET_RARITIES = {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC"};

	/** The highest rarity of a pet: the one SkyPrizm lists, else the highest one that is sold. */
	String maxRarity(String type) {
		String listed = PvJson.str(PvJson.obj(neuPets, "maxRarityByType"), type);
		if (!listed.isEmpty()) {
			return listed;
		}
		for (int rank = PET_RARITIES.length - 1; rank >= 0; rank--) {
			if (petOffer(type, rank) != null) {
				return PET_RARITIES[rank];
			}
		}
		return "LEGENDARY";
	}

	/** What a pet costs in its highest rarity; null if it is not sold in that one. */
	Offer maxRarityOffer(String type) {
		int rank = List.of(PET_RARITIES).indexOf(maxRarity(type));
		return rank < 0 ? null : petOffer(type, rank);
	}

	/** The price of a pet of level 1, else of one of the highest level. */
	private Offer petOffer(String type, int rank) {
		return prices.exact(type + ";" + rank, type + "_MAX;" + rank);
	}

	/** One price: the id it is listed under and the coins. */
	record Offer(String id, double price) {
	}

	/** The coin prices of items, looked up the way the website does. */
	static final class Prices {
		/** The fields of an item that can hold its price; the first one that is set counts. */
		private static final String[] FIELDS = {"Price", "INSTA_BUY_PRICE", "BUY_PRICE", "INSTA_SELL_PRICE", "NPC_SELL_PRICE"};

		private final Map<String, Offer> exact = new HashMap<>();
		private final Map<String, Offer> alike = new HashMap<>();
		private final List<Offer> all = new ArrayList<>();

		Prices(JsonObject json) {
			for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
				if (!entry.getValue().isJsonObject()) {
					continue;
				}
				for (String field : FIELDS) {
					double price = PvJson.num(entry.getValue().getAsJsonObject(), field);
					if (price > 0) {
						Offer offer = new Offer(entry.getKey(), price);
						all.add(offer);
						exact.put(entry.getKey(), offer);
						exact.putIfAbsent(entry.getKey().toUpperCase(Locale.ROOT), offer);
						alike.merge(letters(entry.getKey()), offer, (one, two) -> one.price() <= two.price() ? one : two);
						break;
					}
				}
			}
		}

		int size() {
			return all.size();
		}

		List<Offer> all() {
			return all;
		}

		/** The price of the first of these ids that has one; null if none has. */
		Offer exact(String... ids) {
			for (String id : ids) {
				Offer offer = id == null ? null : exact.get(id);
				if (offer == null && id != null) {
					offer = exact.get(id.toUpperCase(Locale.ROOT));
				}
				if (offer != null) {
					return offer;
				}
			}
			return null;
		}

		/** Like {@link #exact}, but an id that is only written differently counts too. */
		Offer find(String... ids) {
			for (String id : ids) {
				Offer offer = exact(id);
				if (offer == null && id != null) {
					offer = alike.get(letters(id));
				}
				if (offer != null) {
					return offer;
				}
			}
			return null;
		}
	}

	static String letters(String text) {
		return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}
}
