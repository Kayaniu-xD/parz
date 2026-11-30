package net.parz.license;

import net.fabricmc.loader.api.FabricLoader;
import net.parz.ParzClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * The key that unlocks the mod. Without it every feature is off; only /pz key, /pz help and the updates work. The key
 * is entered once and kept in config/parz-key.txt, which is read again at every start.
 * <p>
 * The mod holds only a fingerprint of the key, never the key itself, so it can't be read out of the jar or the code.
 * (A lock in a mod that runs on the player's computer keeps others from using it, but it can't stop somebody who
 * changes the code.) A new key needs a new fingerprint here; saved keys then stop working.
 */
public final class License {
	/** SHA-256 of "parz-key-v1:" and the key without its dashes, in capital letters. */
	private static final String FINGERPRINT = "d9b78c419eb506a4b1c7d1a51288755f8b56895a8efadc0e28a52475cf8c629d";
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("parz-key.txt");

	private static volatile boolean unlocked = false;

	private License() {
	}

	/** True once the right key was entered. */
	public static boolean unlocked() {
		return unlocked;
	}

	/** Reads the saved key when the game starts. */
	public static void load() {
		boolean right = false;
		try {
			right = Files.exists(FILE) && right(Files.readString(FILE, StandardCharsets.UTF_8));
		} catch (Exception e) {
			ParzClient.LOGGER.warn("Could not read {}", FILE, e);
		}
		unlocked = right;
	}

	/** Unlocks the mod and saves the key, if it is the right one. */
	public static boolean unlock(String key) {
		if (key == null || !right(key)) {
			return false;
		}
		unlocked = true;
		try {
			Files.createDirectories(FILE.getParent());
			Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
			Files.writeString(temp, key.trim().toUpperCase(Locale.ROOT), StandardCharsets.UTF_8);
			Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			// unlocked for now; the key has to be entered again after a restart
			ParzClient.LOGGER.error("Could not save the key to {}", FILE, e);
		}
		return true;
	}

	/** True if the key was saved, so it is still there after a restart. */
	public static boolean saved() {
		try {
			return Files.exists(FILE) && right(Files.readString(FILE, StandardCharsets.UTF_8));
		} catch (Exception e) {
			return false;
		}
	}

	/** Capital and small letters, spaces and dashes don't matter. */
	private static boolean right(String key) {
		String plain = key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(("parz-key-v1:" + plain).getBytes(StandardCharsets.UTF_8));
			return MessageDigest.isEqual(hash, HexFormat.of().parseHex(FINGERPRINT));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every Java has SHA-256
		}
	}
}
