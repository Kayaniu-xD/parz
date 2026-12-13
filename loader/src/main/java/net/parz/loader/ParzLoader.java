package net.parz.loader;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Parz Loader: keeps the Parz mod (and only that) up to date.
 *
 * Fabric reads all mods before any mod code runs, and Windows keeps a running jar locked, so a new Parz can never
 * replace the running one. What this does instead: at every game start (and every 30 minutes while the game runs) it
 * looks for a newer Parz release on GitHub, downloads the jar for the running Minecraft version and swaps it in when the
 * game closes. The next start already runs the newest Parz. When Parz is not installed at all, the jar is put into the
 * mods folder at once.
 */
public final class ParzLoader implements PreLaunchEntrypoint {
	private static final String REPO = "Kayaniu-xD/parz";
	private static final String LATEST_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
	private static final String PARZ_ID = "parz";
	private static final String TAG = "[Parz Loader] ";

	private static final Object LOCK = new Object();
	private static boolean hookRegistered = false;
	private static Path pendingOld, pendingNew, pendingFinal;

	@Override
	public void onPreLaunch() {
		try {
			ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "parz-loader");
				t.setDaemon(true);
				return t;
			});
			timer.scheduleWithFixedDelay(ParzLoader::checkSafely, 0, 30, TimeUnit.MINUTES);
		} catch (Throwable t) {
			log("could not start: " + t);
		}
	}

	private static void checkSafely() {
		try {
			check();
		} catch (Throwable t) {
			log("update check failed: " + t.getClass().getSimpleName() + (t.getMessage() != null ? " " + t.getMessage() : ""));
		}
	}

	private static void check() throws Exception {
		Path modsDir = FabricLoader.getInstance().getGameDir().resolve("mods");
		String minecraft = FabricLoader.getInstance().getModContainer("minecraft")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
		ModContainer loaded = FabricLoader.getInstance().getModContainer(PARZ_ID).orElse(null);
		String loadedVersion = loaded != null ? loaded.getMetadata().getVersion().getFriendlyString() : null;
		Path loadedJar = null;
		if (loaded != null) {
			List<Path> paths = loaded.getOrigin().getPaths();
			if (paths.size() == 1 && Files.isRegularFile(paths.getFirst()) && paths.getFirst().toString().endsWith(".jar")) {
				loadedJar = paths.getFirst();
			}
		}
		check(modsDir, minecraft, loadedVersion, loadedJar);
	}

	/** The update check itself; loadedVersion / loadedJar are null when no Parz is running. */
	static void check(Path modsDir, String minecraft, String loadedVersion, Path loadedJar) throws Exception {
		if (minecraft == null || !Files.isDirectory(modsDir)) {
			return;
		}

		// what is in the mods folder already
		Pattern name = Pattern.compile("^parz-(\\d+(?:\\.\\d+)*)-mc" + Pattern.quote(minecraft) + "\\.jar(\\.new|\\.part)?$");
		String best = loadedVersion;
		Path waiting = null;
		String waitingVersion = null;
		List<Path> installedJars = new ArrayList<>();
		try (var files = Files.list(modsDir)) {
			for (Path file : files.toList()) {
				Matcher m = name.matcher(file.getFileName().toString());
				if (!m.matches()) {
					continue;
				}
				String version = m.group(1);
				String suffix = m.group(2);
				if (suffix == null) {
					installedJars.add(file);
					if (best == null || compare(version, best) > 0) {
						best = version;
					}
				} else if (".new".equals(suffix) && isParzJar(file, version)
						&& (waitingVersion == null || compare(version, waitingVersion) > 0)) {
					waiting = file;
					waitingVersion = version;
				}
			}
		}

		// a download of an earlier session that the swap did not install: use it
		if (waiting != null && (best == null || compare(waitingVersion, best) > 0)) {
			install(waiting, waitingVersion, minecraft, modsDir, loadedJar, installedJars);
			return;
		}

		String json = get(LATEST_URL);
		String tag = firstGroup(json, "\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"");
		if (tag == null) {
			return;
		}
		String assetName = "parz-" + tag + "-mc" + minecraft + ".jar";
		if (best != null && compare(tag, best) <= 0) {
			return; // up to date
		}
		String url = firstGroup(json, "\"browser_download_url\"\\s*:\\s*\"([^\"]*/" + Pattern.quote(assetName) + ")\"");
		if (url == null) {
			log("Parz " + tag + " has no jar for Minecraft " + minecraft + ", staying on " + (best != null ? best : "nothing"));
			return;
		}

		Path part = modsDir.resolve(assetName + ".part");
		Path pending = modsDir.resolve(assetName + ".new");
		download(url, part);
		if (!isParzJar(part, tag)) {
			Files.deleteIfExists(part);
			log("the download of Parz " + tag + " is not a valid Parz jar, skipped");
			return;
		}
		Files.move(part, pending, StandardCopyOption.REPLACE_EXISTING);
		install(pending, tag, minecraft, modsDir, loadedJar, installedJars);
	}

	/** Puts a downloaded jar in place: at once if no Parz is running, else when the game closes. */
	private static void install(Path newFile, String version, String minecraft, Path modsDir, Path loadedJar, List<Path> installedJars)
			throws Exception {
		String fileName = newFile.getFileName().toString();
		Path finalJar = modsDir.resolve(fileName.substring(0, fileName.length() - ".new".length()));
		deleteOtherDownloads(modsDir, newFile);
		if (loadedJar == null) {
			// Parz is not running (not installed, or the old jar was refused): nothing is locked
			for (Path old : installedJars) {
				if (!old.equals(finalJar)) {
					Files.deleteIfExists(old);
				}
			}
			Files.move(newFile, finalJar, StandardCopyOption.REPLACE_EXISTING);
			log("Parz " + version + " is installed (" + finalJar.getFileName() + "). Restart the game to use it.");
			return;
		}
		for (Path old : installedJars) {
			if (!old.equals(loadedJar) && !old.equals(finalJar)) {
				Files.deleteIfExists(old); // an older jar that is not the one running: not locked
			}
		}
		scheduleSwap(newFile, loadedJar, finalJar);
		log("Parz " + version + " is downloaded. It replaces " + loadedJar.getFileName() + " when the game closes, the next start uses it.");
	}

	// ---- swapping the jar when the game closes -----------------------------------------------------------------

	private static void scheduleSwap(Path newFile, Path oldJar, Path finalJar) {
		synchronized (LOCK) {
			pendingNew = newFile;
			pendingOld = oldJar;
			pendingFinal = finalJar;
			if (hookRegistered) {
				return;
			}
			hookRegistered = true;
			Runtime.getRuntime().addShutdownHook(new Thread(ParzLoader::swapNow, "parz-loader-swap"));
		}
	}

	private static void swapNow() {
		try {
			Path oldJar, newFile, finalJar;
			synchronized (LOCK) {
				oldJar = pendingOld;
				newFile = pendingNew;
				finalJar = pendingFinal;
			}
			if (newFile == null || !Files.exists(newFile)) {
				return;
			}
			if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
				swapWithHelper(oldJar, newFile, finalJar);
			} else {
				Files.deleteIfExists(oldJar);
				Files.move(newFile, finalJar, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Throwable t) {
			System.err.println(TAG + "could not install the update: " + t);
		}
	}

	/**
	 * Windows keeps the running jar locked, so a small helper program (SwapHelper, a class of this jar) waits until
	 * Minecraft is gone and then swaps the files. The class is copied to a temp folder first: it must not run from a
	 * jar in the mods folder.
	 */
	private static void swapWithHelper(Path oldJar, Path newFile, Path finalJar) throws Exception {
		Path dir = Files.createTempDirectory("parz-loader-swap");
		Path cls = dir.resolve("net").resolve("parz").resolve("loader").resolve("SwapHelper.class");
		Files.createDirectories(cls.getParent());
		try (InputStream in = ParzLoader.class.getResourceAsStream("SwapHelper.class")) {
			if (in == null) {
				throw new IllegalStateException("SwapHelper is missing in the jar");
			}
			Files.copy(in, cls, StandardCopyOption.REPLACE_EXISTING);
		}
		Path javaHome = Path.of(System.getProperty("java.home"));
		Path javaw = javaHome.resolve("bin").resolve("javaw.exe");
		String executable = Files.exists(javaw) ? javaw.toString() : javaHome.resolve("bin").resolve("java.exe").toString();
		new ProcessBuilder(executable, "-cp", dir.toString(), "net.parz.loader.SwapHelper", oldJar.toString(),
				newFile.toString(), finalJar.toString(), dir.toString())
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.start();
	}

	// ---- helpers ------------------------------------------------------------------------------------------------

	private static void deleteOtherDownloads(Path modsDir, Path keep) {
		Pattern download = Pattern.compile("^parz-\\d+(?:\\.\\d+)*(?:-mc[\\d.]+)?\\.jar\\.(?:new|part)$");
		try (var files = Files.list(modsDir)) {
			for (Path file : files.toList()) {
				if (!file.equals(keep) && download.matcher(file.getFileName().toString()).matches()) {
					try {
						Files.deleteIfExists(file);
					} catch (Exception ignored) {
						// still in use by something else: leave it
					}
				}
			}
		} catch (Exception ignored) {
			// not important
		}
	}

	/** A real Parz jar of the given version (not a web error page, not another mod). */
	private static boolean isParzJar(Path file, String version) {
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
				return text.matches("(?s).*\"id\"\\s*:\\s*\"" + PARZ_ID + "\".*");
			}
		} catch (Exception e) {
			return false;
		}
	}

	private static String get(String url) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(20))
				.header("Accept", "application/vnd.github+json")
				.header("User-Agent", "Parz-Loader")
				.GET().build(), HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200) {
			throw new IllegalStateException("GitHub answered " + response.statusCode());
		}
		return response.body();
	}

	private static void download(String url, Path target) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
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
