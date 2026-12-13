package net.parz;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Every file Parz saves (settings, key, caches, pictures, ...) lives in ONE folder: config/parz/.
 *
 * Older versions kept them loose in config/ as parz-*.json / parz-*.txt. The first time a file is asked for here, a
 * legacy file with the old name is moved into the folder, so nothing is lost. Only the Java standard library and the
 * Fabric Loader API are used (this is also called before Minecraft is loaded).
 */
public final class ParzPaths {
	private ParzPaths() {
	}

	/** The folder with all Parz files (created if missing). */
	public static Path dir() {
		Path dir = FabricLoader.getInstance().getConfigDir().resolve("parz");
		try {
			Files.createDirectories(dir);
		} catch (Exception ignored) {
			// the caller fails later with a clear error when it writes
		}
		return dir;
	}

	/**
	 * A file (or folder) in the Parz folder. legacyName is the name it had loose in config/ ("parz-key.txt",
	 * "parz.json"); the new name drops the "parz-" prefix ("key.txt", "config.json"). A legacy file is moved over
	 * once; if that fails, the legacy path is returned so nothing breaks.
	 */
	public static Path file(String legacyName) {
		String name = legacyName.equals("parz.json") ? "config.json" : legacyName.replaceFirst("^parz-", "");
		Path target = dir().resolve(name);
		Path legacy = FabricLoader.getInstance().getConfigDir().resolve(legacyName);
		if (!Files.exists(target) && Files.exists(legacy)) {
			try {
				Files.move(legacy, target);
			} catch (Exception e) {
				return legacy;
			}
		}
		return target;
	}

	/** Moves every Parz file that still lies loose in config/ (parz.json, parz-*) into the Parz folder. Called once at start. */
	public static void migrateAll() {
		try (var files = Files.list(FabricLoader.getInstance().getConfigDir())) {
			for (Path file : files.toList()) {
				String name = file.getFileName().toString();
				if (name.equals("parz.json") || name.startsWith("parz-") || name.startsWith("parz.json.")) {
					file(name);
				}
			}
		} catch (Exception ignored) {
			// whatever stays loose is moved when it is used
		}
	}
}
