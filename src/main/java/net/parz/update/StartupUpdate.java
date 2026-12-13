package net.parz.update;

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
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Update before the game starts: this jar is the mod and its own loader.
 *
 * Fabric runs this before Minecraft is loaded. It asks GitHub for the newest Parz release; when this jar is not the
 * newest, the newer jar is downloaded, this game process ends right away and a small helper (RelaunchHelper) swaps
 * the jar and starts the instance again, so the game only really starts once Parz is up to date. (A running jar is
 * locked on Windows and Fabric reads its mods before any mod code runs, so the swap has to happen between two game
 * processes.) Without internet, or when anything goes wrong, the game simply starts with the jar it has.
 *
 * Only the Java standard library and the Fabric Loader API are used here: no Minecraft class exists yet.
 */
public final class StartupUpdate implements PreLaunchEntrypoint {
	private static final String REPO = "Kayaniu-xD/parz";
	private static final String LATEST_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
	private static final String TAG = "[Parz] ";
	/** Never try the same update twice within this time (stops a restart loop if the swap does not work). */
	private static final long RETRY_BLOCK_MS = 15 * 60 * 1000L;

	@Override
	public void onPreLaunch() {
		net.parz.ParzPaths.migrateAll();
		try {
			run();
		} catch (Throwable t) {
			System.out.println(TAG + "startup update check failed, starting normally: " + t);
		}
	}

	private static void run() throws Exception {
		FabricLoader loader = FabricLoader.getInstance();
		if (loader.isDevelopmentEnvironment() || Boolean.getBoolean("parz.noStartupUpdate")) {
			return;
		}
		ModContainer me = loader.getModContainer("parz").orElse(null);
		String minecraft = loader.getModContainer("minecraft").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
		if (me == null || minecraft == null) {
			return;
		}
		List<Path> paths = me.getOrigin().getPaths();
		if (paths.size() != 1 || !Files.isRegularFile(paths.getFirst()) || !paths.getFirst().toString().endsWith(".jar")) {
			return;
		}
		Path runningJar = paths.getFirst();
		String current = me.getMetadata().getVersion().getFriendlyString();
		Path modsDir = runningJar.getParent();
		Path marker = net.parz.ParzPaths.file("parz-update-attempt.txt");

		// a download of an earlier session that was never swapped in is used first (no new download needed)
		Path ready = null;
		String version = null;
		Pattern name = Pattern.compile("^parz-(\\d+(?:\\.\\d+)*)-mc" + Pattern.quote(minecraft) + "\\.jar\\.new$");
		try (var files = Files.list(modsDir)) {
			for (Path file : files.toList()) {
				Matcher m = name.matcher(file.getFileName().toString());
				if (m.matches() && compare(m.group(1), current) > 0 && isParzJar(file)
						&& (version == null || compare(m.group(1), version) > 0)) {
					ready = file;
					version = m.group(1);
				}
			}
		}

		if (ready == null) {
			String json = get(LATEST_URL);
			String tag = firstGroup(json, "\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"");
			if (tag == null || compare(tag, current) <= 0) {
				return; // up to date
			}
			String assetName = "parz-" + tag + "-mc" + minecraft + ".jar";
			String url = firstGroup(json, "\"browser_download_url\"\\s*:\\s*\"([^\"]*/" + Pattern.quote(assetName) + ")\"");
			if (url == null) {
				System.out.println(TAG + "Parz " + tag + " has no jar for Minecraft " + minecraft + ", staying on " + current);
				return;
			}
			if (recentlyTried(marker, tag)) {
				System.out.println(TAG + "Parz " + tag + " was already tried a moment ago, starting with " + current);
				return;
			}
			System.out.println(TAG + "Parz " + current + " -> " + tag + ": downloading before the game starts");
			Path part = modsDir.resolve(assetName + ".part");
			ready = modsDir.resolve(assetName + ".new");
			download(url, part);
			if (!isParzJar(part)) {
				Files.deleteIfExists(part);
				System.out.println(TAG + "the download is not a valid Parz jar, starting with " + current);
				return;
			}
			Files.move(part, ready, StandardCopyOption.REPLACE_EXISTING);
			version = tag;
		} else if (recentlyTried(marker, version)) {
			return;
		}

		String readyName = ready.getFileName().toString();
		Path finalJar = modsDir.resolve(readyName.substring(0, readyName.length() - ".new".length()));
		Files.writeString(marker, version + ";" + System.currentTimeMillis(), StandardCharsets.UTF_8);

		String[] launcher = findLauncher();
		startHelper(runningJar, ready, finalJar, version, current, launcher);
		System.out.println(TAG + "restarting the game with Parz " + version);
		System.exit(0);
	}

	/** The launcher executable and the instance id to start the instance again, or null when unknown (not Prism/MultiMC). */
	private static String[] findLauncher() {
		String instance = System.getenv("INST_ID");
		if (instance == null || instance.isBlank()) {
			return null;
		}
		Optional<ProcessHandle> parent = ProcessHandle.current().parent();
		for (int i = 0; i < 4 && parent.isPresent(); i++) {
			String command = parent.get().info().command().orElse("");
			String file = command.isEmpty() ? "" : Path.of(command).getFileName().toString().toLowerCase();
			if (file.contains("prism") || file.contains("multimc") || file.contains("polymc")) {
				return new String[] {command, instance};
			}
			parent = parent.get().parent();
		}
		return null;
	}

	private static void startHelper(Path oldJar, Path newFile, Path finalJar, String version, String current, String[] launcher)
			throws Exception {
		Path dir = Files.createTempDirectory("parz-relaunch");
		Path cls = dir.resolve("net").resolve("parz").resolve("update").resolve("RelaunchHelper.class");
		Files.createDirectories(cls.getParent());
		try (InputStream in = StartupUpdate.class.getResourceAsStream("RelaunchHelper.class")) {
			if (in == null) {
				throw new IllegalStateException("RelaunchHelper is missing in the jar");
			}
			Files.copy(in, cls, StandardCopyOption.REPLACE_EXISTING);
		}
		Path javaHome = Path.of(System.getProperty("java.home"));
		boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		Path javaw = javaHome.resolve("bin").resolve(windows ? "javaw.exe" : "java");
		new ProcessBuilder(javaw.toString(), "-cp", dir.toString(), "net.parz.update.RelaunchHelper", oldJar.toString(),
				newFile.toString(), finalJar.toString(), dir.toString(), version, current,
				launcher != null ? launcher[0] : "-", launcher != null ? launcher[1] : "-")
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.start();
	}

	private static boolean recentlyTried(Path marker, String version) {
		try {
			if (!Files.isRegularFile(marker)) {
				return false;
			}
			String[] parts = Files.readString(marker, StandardCharsets.UTF_8).trim().split(";");
			return parts.length == 2 && parts[0].equals(version)
					&& System.currentTimeMillis() - Long.parseLong(parts[1]) < RETRY_BLOCK_MS;
		} catch (Exception e) {
			return false;
		}
	}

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

	private static String get(String url) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(8))
				.header("Accept", "application/vnd.github+json")
				.header("User-Agent", "Parz-Mod")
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
				.header("User-Agent", "Parz-Mod")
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
}
