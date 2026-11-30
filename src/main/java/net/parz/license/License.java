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
 * The mod and the registry hold only a fingerprint of the key, never the key itself, so it can't be read out of the jar
 * or the code. (A lock in a mod that runs on the player's computer keeps others from using it, but it can't stop
 * somebody who changes the code or keeps the mod from reaching the registry.)
 */
public final class License {
	// the next two lines are rewritten by "gradlew newKey": keep their form
	private static final long NUMBER = 1L;
	/** SHA-256 of "parz-key-v1:" and the key without its dashes, in capital letters. */
	private static final String FINGERPRINT = "d9b78c419eb506a4b1c7d1a51288755f8b56895a8efadc0e28a52475cf8c629d";

	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("parz-key.txt");
	private static final Path KNOWN = FabricLoader.getInstance().getConfigDir().resolve("parz-key-check.txt");
	private static final long CHECK_EVERY_SECONDS = 5 * 60;
	/**
	 * Where the current key is announced. Unlike the rest of the registry it can't be moved with
	 * config/parz-registry.txt: anybody could bring an old key back that way.
	 */
	private static String announcement = "https://parz-registry.parzmod.workers.dev/key";

	private static long number = NUMBER;
	private static String fingerprint = FINGERPRINT;
	/** The key in config/parz-key.txt, empty if there is none. */
	private static String entered = "";
	private static volatile boolean unlocked = false;
	/** The mod was unlocked and a new key has locked it; the player has not been told yet. */
	private static boolean replaced = false;
	private static HttpClient http;

	private License() {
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
		unlocked = right(entered);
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
			});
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
		boolean now = right(entered);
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

	/** Asks for the current key first, then unlocks with this one if it is right. */
	public static CompletableFuture<Boolean> enter(String key) {
		return check().thenApply(nothing -> unlock(key));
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
		return right(read(FILE));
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
