package net.parz.loader;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Parz Loader: a small jar that stays the same and brings the real Parz mod at every game start.
 *
 * At start (before Minecraft is loaded) it asks GitHub for the newest Parz release, keeps that jar in
 * config/parz/payload/ and then loads it into THIS game start as a normal Fabric mod: the jar goes onto the class path,
 * it is added to Fabric's mod list (so its assets and its entrypoints work) and its Mixin configs are registered. So
 * Parz is always up to date and no game restart is needed. Without internet the newest jar that is already in the
 * cache is used.
 *
 * Fabric reads the mods folder before any mod code runs, so there is no official way to add a mod afterwards; this
 * uses Fabric Loader internals through reflection. If anything about that does not work (for example a very different
 * Fabric Loader), the loader logs why and the game starts without Parz instead of crashing.
 *
 * If a Parz jar lies in the mods folder, the loader does nothing (Parz is already loaded by Fabric).
 */
public final class ParzLoader implements PreLaunchEntrypoint {
	private static final String REPO = "Kayaniu-xD/parz";
	private static final String LATEST_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
	private static final String TAG = "[Parz Loader] ";

	@Override
	public void onPreLaunch() {
		try {
			run();
		} catch (Throwable t) {
			log("could not load Parz, the game starts without it: " + t);
			t.printStackTrace();
		}
	}

	private static void run() throws Exception {
		FabricLoader loader = FabricLoader.getInstance();
		if (loader.isModLoaded("parz")) {
			log("Parz is in the mods folder already, nothing to do");
			return;
		}
		String minecraft = loader.getModContainer("minecraft")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
		if (minecraft == null) {
			return;
		}
		Path dir = loader.getConfigDir().resolve("parz").resolve("payload");
		Files.createDirectories(dir);

		try {
			update(dir, minecraft);
		} catch (Throwable t) {
			log("update check failed (" + t.getClass().getSimpleName() + (t.getMessage() != null ? ": " + t.getMessage() : "")
					+ "), using the jar that is already here");
		}

		Path jar = newest(dir, minecraft);
		if (jar == null) {
			log("no Parz jar for Minecraft " + minecraft + " yet (first start without internet?), the game starts without Parz");
			return;
		}
		register(jar);
	}

	// ---- keeping the jar up to date -----------------------------------------------------------------------------

	private static void update(Path dir, String minecraft) throws Exception {
		Path have = newest(dir, minecraft);
		String haveVersion = have != null ? versionOf(have) : null;

		String json = get(LATEST_URL);
		String tag = firstGroup(json, "\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"");
		if (tag == null || (haveVersion != null && compare(tag, haveVersion) <= 0)) {
			return; // up to date
		}
		String assetName = "parz-" + tag + "-mc" + minecraft + ".jar";
		String url = firstGroup(json, "\"browser_download_url\"\\s*:\\s*\"([^\"]*/" + Pattern.quote(assetName) + ")\"");
		if (url == null) {
			log("Parz " + tag + " has no jar for Minecraft " + minecraft + ", staying on " + (haveVersion != null ? haveVersion : "nothing"));
			return;
		}
		// GitHub names the checksum of every asset in the release data: sha256:<hex>
		String digest = firstGroup(json.substring(Math.max(0, json.indexOf("\"name\":\"" + assetName))),
				"\"digest\"\\s*:\\s*\"sha256:([0-9a-fA-F]{64})\"");

		log("downloading Parz " + tag + (haveVersion != null ? " (have " + haveVersion + ")" : ""));
		Path part = dir.resolve(assetName + ".part");
		download(url, part);
		if (digest != null && !digest.equalsIgnoreCase(sha256(part))) {
			Files.deleteIfExists(part);
			log("the download of Parz " + tag + " does not match its checksum, skipped");
			return;
		}
		if (!isParzJar(part)) {
			Files.deleteIfExists(part);
			log("the download of Parz " + tag + " is not a valid Parz jar, skipped");
			return;
		}
		Path target = dir.resolve(assetName);
		Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
		// older jars are not loaded in this process, so they can go
		try (var files = Files.list(dir)) {
			for (Path file : files.toList()) {
				if (!file.equals(target)) {
					try {
						Files.deleteIfExists(file);
					} catch (Exception ignored) {
						// still in use: stays
					}
				}
			}
		}
	}

	/** The jar of the highest Parz version for this Minecraft version in the cache, or null. */
	private static Path newest(Path dir, String minecraft) throws Exception {
		Pattern name = Pattern.compile("^parz-(\\d+(?:\\.\\d+)*)-mc" + Pattern.quote(minecraft) + "\\.jar$");
		Path best = null;
		String bestVersion = null;
		try (var files = Files.list(dir)) {
			for (Path file : files.toList()) {
				Matcher m = name.matcher(file.getFileName().toString());
				if (m.matches() && isParzJar(file) && (bestVersion == null || compare(m.group(1), bestVersion) > 0)) {
					best = file;
					bestVersion = m.group(1);
				}
			}
		}
		return best;
	}

	private static String versionOf(Path jar) {
		return firstGroup(jar.getFileName().toString(), "^parz-(\\d+(?:\\.\\d+)*)-mc");
	}

	// ---- loading the jar as a mod -------------------------------------------------------------------------------

	/**
	 * What Fabric does for every mod in the mods folder, done for one jar later: read its fabric.mod.json, put it on
	 * the class path, add it to the mod list, register its entrypoints and its Mixin configs.
	 */
	private static void register(Path jar) throws Exception {
		Class<?> implClass = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
		Object impl = implClass.getField("INSTANCE").get(null);
		Class<?> metaClass = Class.forName("net.fabricmc.loader.impl.metadata.LoaderModMetadata");
		Class<?> parserClass = Class.forName("net.fabricmc.loader.impl.metadata.ModMetadataParser");
		Class<?> versionOverrides = Class.forName("net.fabricmc.loader.impl.metadata.VersionOverrides");
		Class<?> depOverrides = Class.forName("net.fabricmc.loader.impl.metadata.DependencyOverrides");
		Class<?> candidateClass = Class.forName("net.fabricmc.loader.impl.discovery.ModCandidateImpl");

		// 1. the metadata (fabric.mod.json of the jar)
		Object metadata;
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			var entry = zip.getEntry("fabric.mod.json");
			try (InputStream in = zip.getInputStream(entry)) {
				Method parse = parserClass.getMethod("parseMetadata", InputStream.class, String.class, List.class,
						versionOverrides, depOverrides, boolean.class);
				metadata = parse.invoke(null, in, jar.toString(), List.of(),
						versionOverrides.getConstructor().newInstance(),
						depOverrides.getConstructor(Path.class).newInstance(FabricLoader.getInstance().getConfigDir()), false);
			}
		}
		String id = (String) metaClass.getMethod("getId").invoke(metadata);

		// 2. class path
		Class<?> launcherBase = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
		Object launcher = launcherBase.getMethod("getLauncher").invoke(null);
		Class<?> launcherInterface = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncher");
		launcherInterface.getMethod("addToClassPath", Path.class, String[].class).invoke(launcher, jar, new String[0]);

		// 3. the mod list
		Method createPlain = candidateClass.getDeclaredMethod("createPlain", List.class, metaClass, boolean.class, Collection.class);
		createPlain.setAccessible(true);
		Object candidate = createPlain.invoke(null, List.of(jar), metadata, false, List.<Object>of());
		Method addMod = implClass.getDeclaredMethod("addMod", candidateClass);
		addMod.setAccessible(true);
		addMod.invoke(impl, candidate);
		Object container = implClass.getMethod("getModContainer", String.class).invoke(impl, id);
		container = ((java.util.Optional<?>) container).orElseThrow();

		// 4. entrypoints (not "preLaunch": that one is running right now and belongs to the standalone jar)
		var storageField = implClass.getDeclaredField("entrypointStorage");
		storageField.setAccessible(true);
		Object storage = storageField.get(impl);
		var adaptersField = implClass.getDeclaredField("adapterMap");
		adaptersField.setAccessible(true);
		Object adapters = adaptersField.get(impl);
		Class<?> containerClass = Class.forName("net.fabricmc.loader.impl.ModContainerImpl");
		Class<?> entrypointMeta = Class.forName("net.fabricmc.loader.impl.metadata.EntrypointMetadata");
		Method addEntrypoint = storage.getClass().getMethod("add", containerClass, String.class, entrypointMeta, Map.class);
		Method keys = metaClass.getMethod("getEntrypointKeys");
		Method entries = metaClass.getMethod("getEntrypoints", String.class);
		int entrypoints = 0;
		for (Object key : (Collection<?>) keys.invoke(metadata)) {
			if ("preLaunch".equals(key)) {
				continue;
			}
			for (Object meta : (Collection<?>) entries.invoke(metadata, key)) {
				addEntrypoint.invoke(storage, container, key, meta, adapters);
				entrypoints++;
			}
		}

		// 5. Mixin configs
		Object envType = FabricLoader.getInstance().getEnvironmentType();
		Collection<?> configs = (Collection<?>) metaClass.getMethod("getMixinConfigs", envType.getClass()).invoke(metadata, envType);
		Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins");
		Method addConfiguration = mixins.getMethod("addConfiguration", String.class);
		for (Object config : configs) {
			addConfiguration.invoke(null, config);
		}
		decorate(mixins, configs, id);

		log("Parz " + versionOf(jar) + " loaded (" + entrypoints + " entrypoint(s), " + configs.size() + " mixin config(s))");
	}

	/** Tells Mixin which mod a config belongs to (Fabric does this for the mods it finds itself). */
	private static void decorate(Class<?> mixins, Collection<?> configs, String modId) {
		try {
			Class<?> util = Class.forName("org.spongepowered.asm.mixin.FabricUtil");
			String keyModId = (String) util.getField("KEY_MOD_ID").get(null);
			String keyCompat = (String) util.getField("KEY_COMPATIBILITY").get(null);
			Object compat = util.getField("COMPATIBILITY_0_17_1").get(null);
			Class<?> mixinConfig = Class.forName("org.spongepowered.asm.mixin.extensibility.IMixinConfig");
			Method decorate = mixinConfig.getMethod("decorate", String.class, Object.class);
			for (Object config : (Set<?>) mixins.getMethod("getConfigs").invoke(null)) {
				String name = (String) config.getClass().getMethod("getName").invoke(config);
				if (configs.contains(name)) {
					Object inner = config.getClass().getMethod("getConfig").invoke(config);
					decorate.invoke(inner, keyModId, modId);
					decorate.invoke(inner, keyCompat, compat);
				}
			}
		} catch (Throwable t) {
			log("mixin configs registered without the extra mod info: " + t);
		}
	}

	// ---- helpers ------------------------------------------------------------------------------------------------

	/** A real Parz jar (not a web error page, not another mod). */
	private static boolean isParzJar(Path file) {
		try {
			if (Files.size(file) < 1024) {
				return false;
			}
			try (ZipFile zip = new ZipFile(file.toFile())) {
				var entry = zip.getEntry("fabric.mod.json");
				if (entry == null) {
					return false;
				}
				String text = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
				return text.matches("(?s).*\"id\"\\s*:\\s*\"parz\".*");
			}
		} catch (Exception e) {
			return false;
		}
	}

	private static String sha256(Path file) throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buffer = new byte[65536];
			int n;
			while ((n = in.read(buffer)) > 0) {
				digest.update(buffer, 0, n);
			}
		}
		StringBuilder hex = new StringBuilder();
		for (byte b : digest.digest()) {
			hex.append(String.format("%02x", b));
		}
		return hex.toString();
	}

	private static String get(String url) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(8))
				.header("Accept", "application/vnd.github+json")
				.header("User-Agent", "Parz-Loader")
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200) {
			throw new IllegalStateException("GitHub answered " + response.statusCode());
		}
		return response.body();
	}

	private static void download(String url, Path target) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
				.followRedirects(HttpClient.Redirect.NORMAL).build();
		HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofMinutes(2))
				.header("User-Agent", "Parz-Loader")
				.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
		if (response.statusCode() != 200) {
			throw new IllegalStateException("download answered " + response.statusCode());
		}
		try (InputStream in = response.body()) {
			Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static String firstGroup(String text, String regex) {
		Matcher m = Pattern.compile(regex).matcher(text);
		return m.find() ? m.group(1) : null;
	}

	/** Compares "1.0.10" with "1.0.9". */
	static int compare(String a, String b) {
		String[] pa = a.split("[.\\-+]");
		String[] pb = b.split("[.\\-+]");
		for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
			int x = i < pa.length ? number(pa[i]) : 0;
			int y = i < pb.length ? number(pb[i]) : 0;
			if (x != y) {
				return Integer.compare(x, y);
			}
		}
		return 0;
	}

	private static int number(String part) {
		try {
			return Integer.parseInt(part);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static void log(String text) {
		System.out.println(TAG + text);
	}
}
