package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Reading values that may be missing: nothing here throws for a field that is not there. */
final class PvJson {
	private PvJson() {
	}

	static JsonObject obj(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
	}

	static JsonArray arr(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
	}

	static String str(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
	}

	static double num(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : 0;
	}

	static boolean has(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonPrimitive();
	}

	static boolean bool(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
	}
}
