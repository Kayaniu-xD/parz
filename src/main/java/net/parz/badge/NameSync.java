package net.parz.badge;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.parz.Debug;
import net.parz.license.License;
import net.parz.misc.MobNames;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Saves all custom names (your name look, the presets and the mob names) for the personal key (/newkey in Discord) that
 * you use, in the registry. On another PC, after a new install or after /newkey the same names are there again. With
 * the shared key nothing is saved (it belongs to many players).
 *
 * <p>Called every minute: if something changed here since the last sync it is uploaded (this PC wins); if nothing
 * changed here but the saved names are different (changed on another PC) they are taken over. The first time a key is
 * used on a PC, the saved names are taken if this PC still has the default ones; otherwise the names of this PC are
 * uploaded. A copy of what was replaced is kept in config/parz-names-backup.json.
 */
public final class NameSync {
	private static final String BASE = "https://parz-registry.parzmod.workers.dev/userkey/data/";
	private static final Path STATE = FabricLoader.getInstance().getConfigDir().resolve("parz-names-sync.json");
	private static final Path BACKUP = FabricLoader.getInstance().getConfigDir().resolve("parz-names-backup.json");
	private static final Gson GSON = new Gson();
	private static final int MAX_BYTES = 55_000;
	private static final long PULL_EVERY_MS = 10 * 60_000L;

	private static HttpClient http;
	private static long lastPull = 0;

	private NameSync() {
	}

	private static final class State {
		String fingerprint = "";
		String hash = "";
	}

	/** Everything that is synced, as the registry stores it. */
	private static JsonObject collect() {
		JsonObject all = new JsonObject();
		all.addProperty("v", 1);
		BadgeConfig.Data badge = BadgeConfig.data().copy();
		all.add("badge", GSON.toJsonTree(badge));
		all.add("presets", GSON.toJsonTree(new ArrayList<>(BadgePresets.list())));
		all.add("mobNames", GSON.toJsonTree(new ArrayList<>(MobNames.list())));
		return all;
	}

	private static String hash(JsonObject data) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(data.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** True if nothing was changed from the default on this PC. */
	private static boolean isDefault(JsonObject data) {
		JsonObject defaults = new JsonObject();
		defaults.addProperty("v", 1);
		defaults.add("badge", GSON.toJsonTree(new BadgeConfig.Data()));
		defaults.add("presets", GSON.toJsonTree(new ArrayList<BadgePresets.Preset>()));
		defaults.add("mobNames", GSON.toJsonTree(new ArrayList<MobNames.Rule>()));
		return defaults.toString().equals(data.toString());
	}

	private static State readState() {
		try {
			if (Files.exists(STATE)) {
				State state = GSON.fromJson(Files.readString(STATE, StandardCharsets.UTF_8), State.class);
				if (state != null && state.fingerprint != null && state.hash != null) {
					return state;
				}
			}
		} catch (Exception ignored) {
			// no state: the first-time rules apply
		}
		return new State();
	}

	private static void writeState(String fingerprint, String hash) {
		try {
			State state = new State();
			state.fingerprint = fingerprint;
			state.hash = hash;
			Files.writeString(STATE, GSON.toJson(state), StandardCharsets.UTF_8);
		} catch (Exception e) {
			Debug.error("name sync", e);
		}
	}

	/** Called every minute from the registry thread. */
	public static void tick() {
		try {
			String fingerprint = License.personalFingerprint();
			if (fingerprint == null || !License.unlocked()) {
				return;
			}
			JsonObject local = collect();
			String localHash = hash(local);
			State state = readState();
			boolean sameKey = fingerprint.equals(state.fingerprint);
			long now = System.currentTimeMillis();
			if (sameKey && localHash.equals(state.hash) && now - lastPull < PULL_EVERY_MS) {
				return; // nothing changed here, and the saved names were looked at not long ago
			}
			JsonObject remote = fetch(fingerprint);
			if (remote == null) {
				return; // no answer: later
			}
			lastPull = now;
			boolean hasRemote = remote.has("data") && remote.get("data").isJsonObject();
			JsonObject remoteData = hasRemote ? remote.getAsJsonObject("data") : null;
			String remoteHash = hasRemote ? hash(remoteData) : "";
			if (hasRemote && remoteHash.equals(localHash)) {
				writeState(fingerprint, localHash);
				return;
			}
			boolean takeRemote;
			if (!hasRemote) {
				takeRemote = false;
			} else if (!sameKey) {
				takeRemote = isDefault(local); // first time here: the saved names, unless this PC has its own
			} else {
				takeRemote = localHash.equals(state.hash); // nothing changed here: the other PC's change counts
			}
			if (takeRemote) {
				backup(local);
				applyRemote(remoteData);
				writeState(fingerprint, hash(collect()));
				Debug.log("badge", () -> "custom names taken from the registry");
			} else if (!hasRemote && isDefault(local)) {
				writeState(fingerprint, localHash); // nothing to save yet
			} else if (upload(fingerprint, local)) {
				writeState(fingerprint, localHash);
				Debug.log("badge", () -> "custom names saved for the key");
			}
		} catch (Exception e) {
			Debug.error("name sync", e);
		}
	}

	private static void backup(JsonObject local) {
		try {
			Files.writeString(BACKUP, local.toString(), StandardCharsets.UTF_8);
		} catch (Exception ignored) {
			// only a safety copy
		}
	}

	private static void applyRemote(JsonObject data) {
		JsonElement presets = data.get("presets");
		if (presets != null && presets.isJsonArray()) {
			List<BadgePresets.Preset> list = GSON.fromJson(presets, new TypeToken<List<BadgePresets.Preset>>() {
			}.getType());
			BadgePresets.replaceAll(list == null ? List.of() : list);
		}
		JsonElement mobNames = data.get("mobNames");
		if (mobNames != null && mobNames.isJsonArray()) {
			List<MobNames.Rule> list = GSON.fromJson(mobNames, new TypeToken<List<MobNames.Rule>>() {
			}.getType());
			MobNames.replaceAll(list == null ? List.of() : list);
		}
		JsonElement badge = data.get("badge");
		if (badge != null && badge.isJsonObject()) {
			try {
				BadgeConfig.apply(GSON.fromJson(badge, BadgeConfig.Data.class));
			} catch (IllegalArgumentException e) {
				Debug.error("name sync", e); // an invalid saved look is not taken
			}
		}
	}

	private static synchronized HttpClient client() {
		if (http == null) {
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
		}
		return http;
	}

	private static JsonObject post(String what, JsonObject body) throws Exception {
		HttpResponse<String> response = client().send(HttpRequest.newBuilder(URI.create(BASE + what))
						.header("Content-Type", "application/json")
						.header("User-Agent", "ParzMod")
						.timeout(Duration.ofSeconds(10))
						.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
				HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200) {
			return null;
		}
		return JsonParser.parseString(response.body()).getAsJsonObject();
	}

	private static JsonObject fetch(String fingerprint) throws Exception {
		JsonObject body = new JsonObject();
		body.addProperty("fingerprint", fingerprint);
		return post("get", body);
	}

	private static boolean upload(String fingerprint, JsonObject local) throws Exception {
		if (local.toString().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			Debug.log("badge", () -> "custom names are too big to be saved for the key");
			return false;
		}
		JsonObject body = new JsonObject();
		body.addProperty("fingerprint", fingerprint);
		body.add("data", local);
		JsonObject answer = post("put", body);
		return answer != null && answer.has("ok");
	}
}
