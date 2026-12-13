package net.parz.license;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.parz.Debug;
import net.parz.ParzClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The key that unlocks the mod. Without it every feature is off; only /pz key, /pz help and the updates work. The key
 * is entered once and kept in config/parz-key.txt, which is read again at every start.
 * <p>
 * Only one key is right at a time. The owner makes a new one with /pz newkey (see {@link KeyMaker}) or with
 * {@code gradlew newKey}, which announce it on the registry; every running mod asks there which key is current (at the start, every few minutes and before a key is accepted), so the
 * old key stops working for everybody. A key's number is the time it was made: the highest one a mod has heard of
 * wins, whether it came with the mod or from the registry, and it is remembered in config/parz-key-check.txt for times without a
 * connection.
 * <p>
 * Besides that key every player can have a personal key: the Discord bot makes it with /newkey (one per player, a
 * new /newkey makes the old one stop working). The registry holds its fingerprint; the mod asks the registry if the
 * fingerprint of the entered key is one of them (at the start, every few minutes and when a key is entered). A personal
 * key that was valid stays valid for 30 days without a connection to the registry.
 * <p>
 * The mod and the registry hold only a fingerprint of the key, never the key itself, so it can't be read out of the jar
 * or the code. (A lock in a mod that runs on the player's computer keeps others from using it, but it can't stop
 * somebody who changes the code or keeps the mod from reaching the registry.)
 */
public final class License {
	// the next two lines are rewritten by "gradlew newKey": keep their form
	private static final long NUMBER = 1797025493L;
	/** SHA-256 of "parz-key-v1:" and the key without its dashes, in capital letters. */
	private static final String FINGERPRINT = "2c3209580d21d425550388de71846bfab6375b410e5b118ef5f69b14502584a2";

	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("parz-key.txt");
	private static final Path KNOWN = FabricLoader.getInstance().getConfigDir().resolve("parz-key-check.txt");
	private static final long CHECK_EVERY_SECONDS = 5 * 60;
	/**
	 * Where the current key is announced. Unlike the rest of the registry it can't be moved with
	 * config/parz-registry.txt: anybody could bring an old key back that way.
	 */
	private static String announcement = "https://parz-registry.parzmod.workers.dev/key";
	/** Where the registry says if a personal key (by its fingerprint) is valid. Not movable either. */
	private static final String USER_CHECK = "https://parz-registry.parzmod.workers.dev/userkey/check";
	/** "<fingerprint> <time in ms>": the personal key that was valid last and when the registry said so. */
	private static final Path USER_FILE = FabricLoader.getInstance().getConfigDir().resolve("parz-key-user.txt");
	private static final long USER_OFFLINE_MS = 30L * 24 * 60 * 60 * 1000;

	private static long number = NUMBER;
	private static String fingerprint = FINGERPRINT;
	/** The key in config/parz-key.txt, empty if there is none. */
	private static String entered = "";
	private static volatile boolean unlocked = false;
	/** The entered key is a personal key that the registry has confirmed. */
	private static boolean userValid = false;
	/** The mod was unlocked and a new key has locked it; the player has not been told yet. */
	private static boolean replaced = false;
	private static HttpClient http;

	private License() {
	}

	/** The fingerprint of the personal key that is in use (confirmed by the registry), null for the shared key or none. */
	public static synchronized String personalFingerprint() {
		if (!userValid || entered.isBlank() || right(entered)) {
			return null;
		}
		return fingerprintOf(entered);
	}

	/** True while the saved key is the current one. */
	public static boolean unlocked() {
		return unlocked;
	}

	/** True if there is a saved key that is not the current one (any more). */
	public static synchronized boolean outdated() {
		return !unlocked && !entered.isBlank();
	}

	/** True once, after a new key has locked a mod that was unlocked. */
	public static synchronized boolean takeReplaced() {
		boolean was = replaced;
		replaced = false;
		return was;
	}

	/** Reads the saved key, and what is known about the current one, when the game starts. */
	public static synchronized void load() {
		number = NUMBER;
		fingerprint = FINGERPRINT;
		String[] known = read(KNOWN).split("\\s+");
		if (known.length == 2 && known[0].matches("\\d{1,18}") && known[1].matches("[0-9a-f]{64}")
				&& Long.parseLong(known[0]) > number) {
			number = Long.parseLong(known[0]);
			fingerprint = known[1];
		}
		entered = read(FILE);
		replaced = false;
		userValid = rememberedUserKey(entered);
		unlocked = right(entered) || userValid;
	}

	/** Asks for the current key now and every few minutes from now on. */
	public static void watch() {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
			Thread thread = new Thread(runnable, "parz-key");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(() -> {
			try {
				check().join();
			} catch (RuntimeException e) {
				Debug.log("key", () -> "check: " + e);
			}
		}, 0, CHECK_EVERY_SECONDS, TimeUnit.SECONDS);
	}

	/** Asks the registry which key is current. Without an answer everything stays as it is. */
	public static CompletableFuture<Void> check() {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(announcement))
					.timeout(Duration.ofSeconds(6))
					.header("User-Agent", "ParzMod")
					.GET().build();
			return client().sendAsync(request, HttpResponse.BodyHandlers.ofString()).handle((response, error) -> {
				if (error == null && response.statusCode() == 200) {
					try {
						JsonObject answer = JsonParser.parseString(response.body()).getAsJsonObject();
						announced(answer.get("number").getAsLong(), answer.get("fingerprint").getAsString());
					} catch (RuntimeException e) {
						Debug.log("key", () -> "the registry's answer about the key could not be read: " + e);
					}
				}
				return null;
			}).thenCompose(nothing -> checkPersonalKey());
		} catch (RuntimeException e) {
			Debug.log("key", () -> "check: " + e);
			return CompletableFuture.completedFuture(null);
		}
	}

	/** The registry named a key. One that is older than a key already known changes nothing. */
	private static synchronized void announced(long theirs, String theirFingerprint) {
		if (theirs < number || !theirFingerprint.matches("[0-9a-f]{64}")
				|| theirs == number && theirFingerprint.equals(fingerprint)) {
			return;
		}
		number = theirs;
		fingerprint = theirFingerprint;
		write(KNOWN, theirs + " " + theirFingerprint);
		boolean now = right(entered) || userValid;
		if (unlocked && !now) {
			replaced = true;
			ParzClient.LOGGER.info("The key of Parz was changed: the new one has to be entered");
		}
		unlocked = now;
	}

	/** The registry has taken a new key that was made here: it counts at once, and this mod stays unlocked. */
	static synchronized void made(long theirs, String theirFingerprint, String key) {
		announced(theirs, theirFingerprint);
		unlock(key);
	}

	/** The address of the registry's key. */
	static synchronized String registry() {
		return announcement;
	}

	/** Asks for the current key first, then unlocks with this one if it is right (the key of everybody or a personal one). */
	public static CompletableFuture<Boolean> enter(String key) {
		return check().thenCompose(nothing -> {
			if (key != null && right(key)) {
				return CompletableFuture.completedFuture(unlock(key));
			}
			if (key == null || key.isBlank()) {
				return CompletableFuture.completedFuture(false);
			}
			return askPersonal(fingerprintOf(key)).thenApply(valid -> valid == Boolean.TRUE && acceptPersonal(key));
		});
	}

	/** Asks the registry if the key in config/parz-key.txt is a personal key that is valid (and keeps the answer). */
	private static CompletableFuture<Void> checkPersonalKey() {
		String key;
		synchronized (License.class) {
			if (entered.isBlank() || right(entered)) {
				return CompletableFuture.completedFuture(null); // nothing personal to ask
			}
			key = entered;
		}
		return askPersonal(fingerprintOf(key)).thenAccept(valid -> {
			if (valid == null) {
				return; // no answer: everything stays as it is
			}
			synchronized (License.class) {
				if (!key.equals(entered)) {
					return; // another key was entered meanwhile
				}
				if (valid) {
					userValid = true;
					write(USER_FILE, fingerprintOf(key) + " " + System.currentTimeMillis());
				} else {
					if (unlocked && !right(entered)) {
						replaced = true;
						ParzClient.LOGGER.info("The personal key of Parz is not valid any more: a new one has to be entered");
					}
					userValid = false;
					try {
						Files.deleteIfExists(USER_FILE);
					} catch (Exception ignored) {
						// the answer of the registry counts first
					}
				}
				unlocked = right(entered) || userValid;
			}
		});
	}

	/** True/false as the registry says about the fingerprint of a personal key, null without an answer. */
	private static CompletableFuture<Boolean> askPersonal(String fingerprint) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(USER_CHECK))
					.timeout(Duration.ofSeconds(6))
					.header("User-Agent", "ParzMod")
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString("{\"fingerprint\":\"" + fingerprint + "\"}")).build();
			return client().sendAsync(request, HttpResponse.BodyHandlers.ofString()).handle((response, error) -> {
				if (error != null || response.statusCode() != 200) {
					return null;
				}
				try {
					return JsonParser.parseString(response.body()).getAsJsonObject().get("valid").getAsBoolean();
				} catch (RuntimeException e) {
					Debug.log("key", () -> "the registry's answer about a personal key could not be read: " + e);
					return null;
				}
			});
		} catch (RuntimeException e) {
			Debug.log("key", () -> "check of a personal key: " + e);
			return CompletableFuture.completedFuture(null);
		}
	}

	/** Unlocks with a personal key that the registry has just confirmed, and saves it. */
	private static synchronized boolean acceptPersonal(String key) {
		entered = key.trim().toUpperCase(Locale.ROOT);
		userValid = true;
		unlocked = true;
		replaced = false;
		write(FILE, entered);
		write(USER_FILE, fingerprintOf(entered) + " " + System.currentTimeMillis());
		return true;
	}

	/** True if the personal key was confirmed by the registry not too long ago (for the start without a connection). */
	private static boolean rememberedUserKey(String key) {
		if (key.isBlank()) {
			return false;
		}
		String[] parts = read(USER_FILE).split("\\s+");
		if (parts.length != 2 || !parts[1].matches("\\d{1,18}")) {
			return false;
		}
		return parts[0].equals(fingerprintOf(key)) && System.currentTimeMillis() - Long.parseLong(parts[1]) < USER_OFFLINE_MS;
	}

	/** Unlocks the mod and saves the key, if it is the current one (as far as it is known). */
	public static synchronized boolean unlock(String key) {
		if (key == null || !right(key)) {
			return false;
		}
		entered = key.trim().toUpperCase(Locale.ROOT);
		unlocked = true;
		replaced = false;
		// if this fails the mod is unlocked for now, and the key has to be entered again after a restart
		write(FILE, entered);
		return true;
	}

	/** True if the key was saved, so it is still there after a restart. */
	public static synchronized boolean saved() {
		String saved = read(FILE);
		return right(saved) || userValid && !saved.isBlank() && fingerprintOf(saved).equals(fingerprintOf(entered));
	}

	private static boolean right(String key) {
		return MessageDigest.isEqual(HexFormat.of().parseHex(fingerprintOf(key)), HexFormat.of().parseHex(fingerprint));
	}

	/** The fingerprint of a key; capital and small letters, spaces and dashes don't matter. */
	static String fingerprintOf(String key) {
		String plain = key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(("parz-key-v1:" + plain).getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every Java has SHA-256
		}
	}

	private static String read(Path file) {
		try {
			return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8).trim() : "";
		} catch (Exception e) {
			ParzClient.LOGGER.warn("Could not read {}", file, e);
			return "";
		}
	}

	private static void write(Path file, String text) {
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, text, StandardCharsets.UTF_8);
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			ParzClient.LOGGER.error("Could not write {}", file, e);
		}
	}

	private static synchronized HttpClient client() {
		if (http == null) {
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
		}
		return http;
	}
}
