package net.parz.pv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.parz.Debug;
import net.parz.ParzClient;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;

/**
 * Asks <a href="https://skyprizm.com">SkyPrizm</a> for the SkyBlock data of a player (/pz pv), used with the permission
 * of its owner. A request is only made when the player asks for somebody; answers are kept for a few minutes, as long
 * as the website itself keeps them. config/parz-pv.txt can name another server (for tests).
 */
public final class PvApi {
	private static final String BASE = "https://skyprizm.com/api";
	private static final Path OVERRIDE = FabricLoader.getInstance().getConfigDir().resolve("parz-pv.txt");
	private static final long KEEP_MS = 5 * 60_000L;
	/** The website's lists (collections, museum items, mobs) change only with game updates. */
	private static final long KEEP_LISTS_MS = 60 * 60_000L;
	/** More than any answer needs. */
	private static final int MAX_BYTES = 24 * 1024 * 1024;

	/** A problem with a text for the player. */
	public static final class Problem extends RuntimeException {
		public Problem(String message) {
			super(message);
		}
	}

	private record Cached(long until, CompletableFuture<?> value) {
	}

	private static final Map<String, Cached> cache = new ConcurrentHashMap<>();
	private static final ExecutorService reader = Executors.newFixedThreadPool(2, runnable -> {
		Thread thread = new Thread(runnable, "parz-pv");
		thread.setDaemon(true);
		return thread;
	});
	private static HttpClient http;

	private PvApi() {
	}

	/** The overview of a player; profileId null = the profile SkyPrizm shows first. */
	public static CompletableFuture<PvSummary> summary(String name, String profileId) {
		return cached("summary|" + name.toLowerCase(Locale.ROOT) + "|" + profileId, () -> {
			JsonObject body = new JsonObject();
			body.addProperty("ign", name);
			if (profileId != null) {
				body.addProperty("profileId", profileId);
			}
			body.addProperty("includeInventory", false);
			HttpRequest.Builder request = request("/profile-summary")
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(body.toString()));
			return send(request, name, PvSummary::parse);
		});
	}

	/** Everything of one profile: items, pets, dungeon floors. */
	public static CompletableFuture<PvDetails> details(String name, String profileId) {
		return cached("details|" + name.toLowerCase(Locale.ROOT) + "|" + profileId, () -> {
			String query = "/skyblock-profile?ign=" + encode(name) + (profileId == null ? "" : "&profileId=" + encode(profileId));
			return send(request(query).GET(), name, json -> PvDetails.parse(json, profileId));
		});
	}

	/** Every accessory there is, with the rules of its upgrade lines. An empty object if it cannot be loaded. */
	public static CompletableFuture<JsonObject> accessoryList() {
		return cached("accessories", KEEP_LISTS_MS, () -> send(request("/constants/accessories").GET(), "", json -> json))
				.exceptionally(error -> new JsonObject());
	}

	/** Every attribute with its rarity and shard. An empty object if it cannot be loaded. */
	public static CompletableFuture<JsonObject> attributeList() {
		return part("attributes", KEEP_LISTS_MS, "/constants/fusion-attributes", "constants")
				.exceptionally(error -> new JsonObject());
	}

	/** The prices and lists of the upgrades. Fails only if no prices can be loaded at all. */
	static CompletableFuture<PvMarket> market() {
		CompletableFuture<Priced> prices = cached("prices", () -> send(request("/pricing").GET(), "", json -> new Priced(
				new PvMarket.Prices(json), false)).thenApply(PvApi::checked)
				// the website keeps a saved list for the times its prices cannot be loaded
				.exceptionallyCompose(error -> send(request(URI.create(base().replaceAll("/api$", "") + "/data/price.json")).GET(),
						"", json -> new Priced(new PvMarket.Prices(json), true)).thenApply(PvApi::checked)));
		CompletableFuture<JsonObject> auctions = cached("pet auctions", () -> send(request("/pets/auctions").GET(), "", json -> json));
		CompletableFuture<JsonObject> minions = cached("minions", KEEP_LISTS_MS, () -> send(request("/minions").GET(), "", json -> json));
		CompletableFuture<JsonObject> pets = part("neu pets", KEEP_LISTS_MS, "/constants/neu-pets", "constants");
		CompletableFuture<JsonObject> accessories = accessoryList();
		CompletableFuture<JsonObject> attributes = attributeList();
		return CompletableFuture.allOf(prices, auctions, minions, pets, accessories, attributes)
				.handle((nothing, error) -> {
					Priced priced = prices.join(); // without prices there is nothing to show
					return new PvMarket(priced.prices(), value(auctions), PvJson.arr(value(minions), "list"), value(pets),
							value(accessories), value(attributes), priced.saved());
				});
	}

	private record Priced(PvMarket.Prices prices, boolean saved) {
	}

	private static Priced checked(Priced priced) {
		if (priced.prices().size() == 0) {
			throw new Problem("SkyPrizm sent no prices. Try again later.");
		}
		return priced;
	}

	/** The rest the Profile Analysis needs. A part that cannot be loaded stays empty; its areas then say so. */
	public static CompletableFuture<PvExtras> extras(String profileId, String uuid) {
		CompletableFuture<JsonObject> garden = part("garden|" + profileId, KEEP_MS, "/garden?profile=" + encode(profileId), "garden");
		CompletableFuture<JsonObject> museum = part("museum|" + profileId + "|" + uuid, KEEP_MS,
				"/museum?profile=" + encode(profileId) + "&uuid=" + encode(uuid), "members");
		CompletableFuture<JsonObject> collections = part("collections", KEEP_LISTS_MS, "/constants/collections", "constants");
		CompletableFuture<JsonObject> museumItems = part("museum items", KEEP_LISTS_MS, "/constants/museum", "constants");
		CompletableFuture<JsonObject> bestiary = part("bestiary", KEEP_LISTS_MS, "/constants/neu-bestiary", "constants");
		return CompletableFuture.allOf(garden, museum, collections, museumItems, bestiary).handle((nothing, error) -> {
			JsonObject lists = value(collections);
			return new PvExtras(value(garden), value(museum), PvJson.obj(lists, "collections"), value(museumItems), value(bestiary));
		});
	}

	/** One object of an answer; the future fails if it cannot be loaded, so it is asked for again next time. */
	private static CompletableFuture<JsonObject> part(String key, long keep, String path, String field) {
		return cached(key, keep, () -> send(request(path).GET(), "", json -> PvJson.obj(json, field)));
	}

	private static JsonObject value(CompletableFuture<JsonObject> future) {
		return future.isCompletedExceptionally() ? new JsonObject() : future.join();
	}

	/** What the Profile Analysis compares a player with; the website's own assumption if it cannot be asked. */
	public static CompletableFuture<PvAnalysis.Reference> reference() {
		return cached("reference", () -> send(request("/profile-analysis-reference").GET(), "", json -> {
			JsonObject reference = PvJson.obj(json, "reference");
			PvAnalysis.Reference fallback = PvAnalysis.Reference.FALLBACK;
			double level = PvJson.num(reference, "skyblockLevel");
			double power = PvJson.num(reference, "magicalPower");
			int souls = (int) PvJson.num(reference, "fairySouls");
			return new PvAnalysis.Reference(level > 0 ? level : fallback.skyblockLevel(),
					power > 0 ? power : fallback.magicalPower(), souls > 0 ? souls : fallback.fairySouls());
		}));
	}

	private static <T> CompletableFuture<T> cached(String key, java.util.function.Supplier<CompletableFuture<T>> load) {
		return cached(key, KEEP_MS, load);
	}

	@SuppressWarnings("unchecked")
	private static synchronized <T> CompletableFuture<T> cached(String key, long keep,
			java.util.function.Supplier<CompletableFuture<T>> load) {
		long now = System.currentTimeMillis();
		cache.values().removeIf(entry -> now > entry.until());
		Cached known = cache.get(key);
		if (known != null && !known.value().isCompletedExceptionally()) {
			return (CompletableFuture<T>) known.value();
		}
		CompletableFuture<T> value = load.get();
		cache.put(key, new Cached(now + keep, value));
		return value;
	}

	private static String encode(String text) {
		return URLEncoder.encode(text, StandardCharsets.UTF_8);
	}

	private static String base() {
		try {
			if (Files.exists(OVERRIDE)) {
				String text = Files.readString(OVERRIDE, StandardCharsets.UTF_8).trim();
				if (!text.isEmpty()) {
					return text.replaceAll("/+$", "");
				}
			}
		} catch (Exception ignored) {
			// the built-in address is used
		}
		return BASE;
	}

	private static HttpRequest.Builder request(String path) {
		return request(URI.create(base() + path));
	}

	private static HttpRequest.Builder request(URI address) {
		String version = FabricLoader.getInstance().getModContainer("parz")
				.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?");
		return HttpRequest.newBuilder(address)
				.timeout(Duration.ofSeconds(40))
				.header("User-Agent", "ParzMod/" + version)
				.header("Accept", "application/json")
				.header("Accept-Encoding", "gzip")
				// SkyPrizm asks for this on lookups a person started, which every /pz pv is
				.header("X-SkyPrizm-Profile-Lookup", "user-initiated");
	}

	private static synchronized HttpClient client() {
		if (http == null) {
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		}
		return http;
	}

	private static <T> CompletableFuture<T> send(HttpRequest.Builder request, String name, Function<JsonObject, T> parse) {
		return client().sendAsync(request.build(), HttpResponse.BodyHandlers.ofInputStream()).handleAsync((response, error) -> {
			if (error != null) {
				Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
				throw new Problem(cause instanceof HttpTimeoutException ? "SkyPrizm did not answer in time. Try again."
						: "SkyPrizm can't be reached. Check your connection and try again.");
			}
			int status = response.statusCode();
			try (InputStream body = response.body()) {
				if (status == 404) {
					throw new Problem("No SkyBlock profile found for \"" + name + "\".");
				}
				if (status == 429) {
					throw new Problem("Too many lookups. Wait a minute and try again.");
				}
				if (status != 200) {
					throw new Problem("SkyPrizm answered with an error (" + status + "). Try again later.");
				}
				byte[] bytes = body.readNBytes(MAX_BYTES);
				InputStream text = new ByteArrayInputStream(bytes);
				if (response.headers().firstValue("Content-Encoding").orElse("").equalsIgnoreCase("gzip")) {
					text = new ByteArrayInputStream(new GZIPInputStream(text).readNBytes(MAX_BYTES));
				}
				JsonElement answer = JsonParser.parseString(new String(text.readAllBytes(), StandardCharsets.UTF_8));
				if (answer.isJsonArray()) {
					// a list is handed on as {"list": [...]}
					JsonObject wrapped = new JsonObject();
					wrapped.add("list", answer);
					return parse.apply(wrapped);
				}
				return parse.apply(answer.getAsJsonObject());
			} catch (Problem e) {
				throw e;
			} catch (Exception e) {
				ParzClient.LOGGER.warn("Could not read the answer of SkyPrizm", e);
				Debug.error("profile viewer", e);
				throw new Problem("The answer of SkyPrizm could not be read. A newer Parz may be needed.");
			}
		}, reader);
	}
}
