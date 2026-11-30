package net.parz.pv;

import com.google.gson.JsonObject;

/**
 * What the Profile Analysis needs besides the profile itself: the garden, the museum, and the website's lists of
 * collections, museum items and bestiary mobs. A part that could not be loaded is an empty object.
 */
public record PvExtras(JsonObject garden, JsonObject museum, JsonObject collections, JsonObject museumItems,
		JsonObject bestiary) {
}
