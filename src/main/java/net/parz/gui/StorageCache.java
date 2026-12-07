package net.parz.gui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What is inside the Ender Chest pages and the backpacks. The server only sends the items of a page while it is open,
 * so every page you open is remembered (and saved in the config folder) and the storage overview can show all of them
 * at once. Keys: "E1".."E9" for Ender Chest pages, "B1".."B18" for backpacks.
 */
final class StorageCache {
	record Page(int rows, List<ItemStack> items) {
	}

	/** One tile of the storage overview as last seen: key ("E3"), its icon (with the name) and if it is locked. */
	record Info(String key, ItemStack icon, boolean locked) {
	}

	private static List<Info> overview = new ArrayList<>();
	private static final String OVERVIEW_KEY = "_overview";

	private static final Pattern ENDER = Pattern.compile("^Ender Chest \\((\\d+)/\\d+\\)$");
	private static final Pattern PACK = Pattern.compile("\\(Slot #(\\d+)\\)$");
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("parz-storage-cache.json");

	private static final Map<String, Page> PAGES = new HashMap<>();
	private static final Map<String, JsonElement> ENCODED = new HashMap<>();
	private static boolean loaded = false;
	private static boolean dirty = false;
	private static long lastSave = 0;
	private static long lastSnapshot = 0;
	private static int openContainer = -1;
	private static long openedAt = 0;

	private StorageCache() {
	}

	static Page get(String key) {
		ensureLoaded();
		return PAGES.get(key);
	}

	/** The tiles of the overview as last seen (so a page can show all the others while it is open). */
	static List<Info> overview() {
		ensureLoaded();
		return overview;
	}

	static void setOverview(List<Info> infos) {
		ensureLoaded();
		if (overview.size() == infos.size()) {
			boolean same = true;
			for (int i = 0; i < infos.size() && same; i++) {
				Info a = overview.get(i);
				Info b = infos.get(i);
				same = a.key().equals(b.key()) && a.locked() == b.locked() && a.icon().getCount() == b.icon().getCount()
						&& ItemStack.isSameItemSameComponents(a.icon(), b.icon());
			}
			if (same) {
				return;
			}
		}
		overview = new ArrayList<>(infos);
		RegistryOps<JsonElement> ops = ops();
		if (ops == null) {
			return;
		}
		JsonArray tiles = new JsonArray();
		for (Info info : infos) {
			JsonObject tile = new JsonObject();
			tile.addProperty("key", info.key());
			tile.addProperty("locked", info.locked());
			tile.add("icon", ItemStack.OPTIONAL_CODEC.encodeStart(ops, info.icon()).result().orElse(new JsonObject()));
			tiles.add(tile);
		}
		JsonObject root = new JsonObject();
		root.add("tiles", tiles);
		ENCODED.put(OVERVIEW_KEY, root);
		dirty = true;
	}

	private static final Pattern CONTROL_NAME = Pattern.compile(
			"(?i)^(go back|back|close|next page|previous page|prev page|page \\d+.*|search.*|sort.*|filter.*|<|>|<-|->|left|right)$");

	/**
	 * How many rows of a page are storage. Pages have different sizes (a backpack can be 1 to 5 rows, an Ender Chest page
	 * grows with the upgrades). A menu normally ends with a row of buttons (nameless panes, Go Back, Close, arrows); if the
	 * last row holds real items it is storage too.
	 */
	static int pageRows(ChestMenu menu) {
		int rows = menu.getRowCount();
		boolean anything = false;
		for (int i = (rows - 1) * 9; i < rows * 9 && i < menu.slots.size(); i++) {
			ItemStack stack = menu.slots.get(i).getItem();
			if (stack.isEmpty()) {
				continue;
			}
			anything = true;
			String name = stack.getHoverName().getString().replaceAll("§.", "").trim();
			if (!name.isEmpty() && !CONTROL_NAME.matcher(name).matches()) {
				return rows; // a real item: the whole chest is storage
			}
		}
		return anything && rows > 1 ? rows - 1 : rows;
	}

	/** The key of an open page screen from its (cleaned) title, or null. */
	static String keyOf(String title) {
		Matcher ender = ENDER.matcher(title);
		if (ender.find()) {
			return "E" + ender.group(1);
		}
		Matcher pack = PACK.matcher(title);
		return pack.find() ? "B" + pack.group(1) : null;
	}

	/** Called every frame while a page is open: remembers its items (a few times a second, never right after opening). */
	static void snapshot(AbstractContainerScreen<?> container, String title) {
		ensureLoaded();
		long now = System.currentTimeMillis();
		int id = container.getMenu().containerId;
		if (id != openContainer) {
			openContainer = id;
			openedAt = now; // the items arrive a moment after the screen opens: wait for them
			return;
		}
		saveIfNeeded(now);
		if (now - openedAt < 600 || now - lastSnapshot < 400 || !(container.getMenu() instanceof ChestMenu chest)) {
			return;
		}
		lastSnapshot = now;
		String key = keyOf(title);
		int rows = pageRows(chest);
		if (key == null || rows < 1) {
			return;
		}
		List<ItemStack> items = new ArrayList<>(rows * 9);
		for (int i = 0; i < rows * 9; i++) {
			items.add(chest.slots.get(i).getItem().copy());
		}
		Page old = PAGES.get(key);
		if (old != null && old.rows() == rows && same(old.items(), items)) {
			return;
		}
		PAGES.put(key, new Page(rows, items));
		JsonElement encoded = encode(rows, items);
		if (encoded != null) {
			ENCODED.put(key, encoded);
			dirty = true;
		}
	}

	private static boolean same(List<ItemStack> a, List<ItemStack> b) {
		if (a.size() != b.size()) {
			return false;
		}
		for (int i = 0; i < a.size(); i++) {
			ItemStack x = a.get(i);
			ItemStack y = b.get(i);
			if (x.isEmpty() != y.isEmpty() || (!x.isEmpty() && (x.getCount() != y.getCount() || !ItemStack.isSameItemSameComponents(x, y)))) {
				return false;
			}
		}
		return true;
	}

	private static RegistryOps<JsonElement> ops() {
		Minecraft client = Minecraft.getInstance();
		return client.level == null ? null : RegistryOps.create(JsonOps.INSTANCE, client.level.registryAccess());
	}

	private static JsonElement encode(int rows, List<ItemStack> items) {
		RegistryOps<JsonElement> ops = ops();
		if (ops == null) {
			return null;
		}
		JsonArray array = new JsonArray();
		for (ItemStack stack : items) {
			array.add(ItemStack.OPTIONAL_CODEC.encodeStart(ops, stack).result().orElse(new JsonObject()));
		}
		JsonObject page = new JsonObject();
		page.addProperty("rows", rows);
		page.add("items", array);
		return page;
	}

	private static void ensureLoaded() {
		if (loaded) {
			return;
		}
		RegistryOps<JsonElement> ops = ops();
		if (ops == null) {
			return; // not in a world yet: the items cannot be decoded
		}
		loaded = true;
		try {
			if (!Files.exists(FILE)) {
				return;
			}
			JsonObject root = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
				if (entry.getKey().equals(OVERVIEW_KEY)) {
					List<Info> infos = new ArrayList<>();
					for (JsonElement tile : entry.getValue().getAsJsonObject().getAsJsonArray("tiles")) {
						JsonObject t = tile.getAsJsonObject();
						infos.add(new Info(t.get("key").getAsString(), ItemStack.OPTIONAL_CODEC.parse(ops, t.get("icon")).result().orElse(ItemStack.EMPTY),
								t.get("locked").getAsBoolean()));
					}
					overview = infos;
					ENCODED.putIfAbsent(OVERVIEW_KEY, entry.getValue());
					continue;
				}
				JsonObject page = entry.getValue().getAsJsonObject();
				int rows = page.get("rows").getAsInt();
				List<ItemStack> items = new ArrayList<>();
				for (JsonElement element : page.getAsJsonArray("items")) {
					items.add(ItemStack.OPTIONAL_CODEC.parse(ops, element).result().orElse(ItemStack.EMPTY));
				}
				if (rows > 0 && items.size() == rows * 9) {
					PAGES.putIfAbsent(entry.getKey(), new Page(rows, items));
					ENCODED.putIfAbsent(entry.getKey(), entry.getValue());
				}
			}
		} catch (Exception e) {
			net.parz.Debug.log("storage", () -> "could not read the storage cache: " + e.getClass().getSimpleName());
		}
	}

	private static void saveIfNeeded(long now) {
		if (!dirty || now - lastSave < 3000) {
			return;
		}
		dirty = false;
		lastSave = now;
		JsonObject root = new JsonObject();
		ENCODED.forEach(root::add);
		String text = new Gson().toJson(root);
		Thread thread = new Thread(() -> {
			try {
				Files.writeString(FILE, text, StandardCharsets.UTF_8);
			} catch (Exception ignored) {
				// the cache is only a convenience
			}
		}, "parz-storage-cache");
		thread.setDaemon(true);
		thread.start();
	}
}
