package net.parz.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.parz.config.ParzConfigDefinition;
import net.parz.skyblock.SkyBlockDetector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The storage in the design of the Parz website: ONE overview of everything. Every Ender Chest page and every Backpack is a
 * small inventory with its items, in a scrollable, searchable window (dark purple tooltip panel, purple pixel borders).
 * <p>
 * The window is there both in the /storage menu and while a page is open: opening an Ender Chest page or a backpack keeps
 * the overview, the real slots of that page are moved into its tile and your inventory is below, so moving items,
 * shift-click and the hotbar keys are the real ones of the menu. The other pages are tiles; a click on one opens it
 * (/enderchest N, /backpack N). Like the pets book nothing is a new screen: the real menu stays open and is drawn
 * differently, a click on a page of the overview is a normal click on its slot.
 * <p>
 * The items of the pages that are not open are those seen the last time (see StorageCache): the server sends the items
 * of a page only while it is open.
 */
public final class StorageView {
	private static final Pattern TITLE = Pattern.compile("^Storage$");
	private static final Pattern PAGE_TITLE = Pattern.compile("^(Ender Chest \\(\\d+/\\d+\\)|.*\\(Slot #\\d+\\))$");
	private static final Pattern FORMATTING = Pattern.compile("§.");
	private static final Pattern TRAILING_NUMBER = Pattern.compile("(\\d+)\\s*$");

	private static final int CELL = 18;
	private static final int TILE_W = 9 * CELL + 8;
	private static final int HEADING_H = 18;
	private static final int TILE_GAP = 8;
	private static final int MAX_QUERY = 30;
	private static final int INVENTORY_H = 3 * CELL + 4 + CELL;
	private static final int HIDDEN = -20000;
	/** The empty places of the first row of a page. */
	private static final int FIRST_ROW_EMPTY = 0xFF3B1D78;

	private enum Kind { ENDER, BACKPACK, CONTROL }

	private record Entry(Slot slot, ItemStack stack, Kind kind, boolean locked) {
	}

	/**
	 * One page or backpack. entry is the slot of the /storage menu (null while a page is open), page the remembered items
	 * (null: never seen), active the page that is open right now (its items are the real slots of the menu).
	 */
	private record Tile(Entry entry, String key, boolean ender, int number, ItemStack icon, boolean locked, boolean empty,
						StorageCache.Page page, int rows, int h, boolean active) {
	}

	/** action(button) is called with the mouse button (0 left, 1 right). */
	private record Hit(int x1, int y1, int x2, int y2, java.util.function.IntConsumer action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	/** A slot of the menu and where it is on the screen (the screen is not the normal container screen). */
	private record Placed(Slot slot, int x, int y) {
	}

	private static final List<Placed> PLACED = new ArrayList<>();
	private static Slot hoveredSlot = null;
	private static final List<Hit> HITS = new ArrayList<>();
	private static double scrollY = 0;
	private static int maxScroll = 0;
	private static int viewX1, viewY1, viewX2, viewY2;
	/** The search box. It is not a widget of the screen (the menu draws itself); it keeps the text, the focus of the screen sends the typed letters to it. */
	private static EditBox searchBox;
	private static Screen currentScreen;
	private static long lastRender = 0;
	private static long lastCommand = 0;

	private StorageView() {
	}

	// ======================================================================================
	// Which screens
	// ======================================================================================

	private static boolean featureOn() {
		return ParzConfigDefinition.STORAGE_MENU.isEnabled() && SkyBlockDetector.featuresActive();
	}

	/**
	 * 1 = the /storage menu, 2 = an open Ender Chest page or backpack, 0 = any other menu. Decided by the title when the
	 * screen is opened (the items arrive a moment later), see StorageWindowMixin.
	 */
	public static int kindOf(AbstractContainerScreen<?> container) {
		if (!featureOn()) {
			return 0;
		}
		String title = clean(container.getTitle().getString()).trim();
		if (TITLE.matcher(title).matches()) {
			return 1;
		}
		return container.getMenu() instanceof ChestMenu && PAGE_TITLE.matcher(title).matches() ? 2 : 0;
	}

	// ======================================================================================
	// Reading the menus
	// ======================================================================================

	private static AbstractContainerScreen<?> entriesOf;
	private static long entriesAt = 0;
	private static long overviewFor = -1;
	private static List<Entry> entriesList = List.of();

	/** The entries of the menu, read at most 10 times a second (it is asked several times per frame, and by every click). */
	private static List<Entry> entries(AbstractContainerScreen<?> container) {
		long now = System.nanoTime();
		if (container != entriesOf || now - entriesAt > 100_000_000L) {
			entriesList = readEntries(container);
			entriesOf = container;
			entriesAt = now;
		}
		return entriesList;
	}

	private static List<Entry> readEntries(AbstractContainerScreen<?> container) {
		List<Entry> list = new ArrayList<>();
		for (Slot slot : container.getMenu().slots) {
			if (slot.container instanceof Inventory) {
				continue;
			}
			ItemStack stack = slot.getItem();
			if (stack.isEmpty()) {
				continue;
			}
			String name = clean(stack.getHoverName().getString()).trim();
			if (name.isEmpty()) {
				continue; // the filler panes of the menu have no name
			}
			String lower = name.toLowerCase(Locale.ROOT);
			if (lower.equals("backpacks")) {
				continue; // the heading of the backpack row
			}
			boolean pane = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().endsWith("glass_pane");
			boolean locked = lower.contains("locked");
			Kind kind;
			if (lower.contains("ender chest")) {
				kind = Kind.ENDER;
			} else if (lower.contains("backpack")) {
				kind = Kind.BACKPACK;
			} else if (locked && pane) {
				kind = slot.index < 27 ? Kind.ENDER : Kind.BACKPACK;
			} else {
				kind = Kind.CONTROL;
			}
			list.add(new Entry(slot, stack, kind, locked));
		}
		list.sort(Comparator.comparingInt(entry -> entry.slot().index));
		return list;
	}

	/**
	 * The number of every page / backpack: from the name ("Locked Backpack Slot 9"), from the stack size (Hypixel puts the
	 * page number there: "Ender Chest Page" x3), else the smallest number that is still free, in the order of the menu.
	 */
	private static int[] numbers(List<Entry> list, boolean ender) {
		int[] result = new int[list.size()];
		if (ender) {
			// the pages are in the menu in the order of their numbers; the slot of the page you have open shows a plain
			// "Ender Chest" icon, so its position is the only thing that tells which page it is
			for (int i = 0; i < result.length; i++) {
				result[i] = i + 1;
			}
			return result;
		}
		Set<Integer> used = new HashSet<>();
		for (int i = 0; i < list.size(); i++) {
			Entry entry = list.get(i);
			Matcher m = TRAILING_NUMBER.matcher(clean(entry.stack().getHoverName().getString()).trim());
			int n = -1;
			if (m.find()) {
				n = Integer.parseInt(m.group(1));
			} else if (ender && entry.stack().getCount() > 1) {
				n = entry.stack().getCount();
			}
			if (n > 0 && used.add(n)) {
				result[i] = n;
			}
		}
		int next = 1;
		for (int i = 0; i < result.length; i++) {
			if (result[i] == 0) {
				while (used.contains(next)) {
					next++;
				}
				result[i] = next;
				used.add(next);
			}
		}
		return result;
	}

	private static final int MAX_ENDER_PAGES = 9;

	/** Nothing there: an empty slot, or one of the nameless glass panes Hypixel uses to fill up the first row of a page. */
	private static boolean isFiller(ItemStack stack) {
		return stack.isEmpty() || (BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().endsWith("glass_pane")
				&& clean(stack.getHoverName().getString()).trim().isEmpty());
	}

	/** True for a slot of an open page that is only a filler (it is not drawn, the purple cell shows instead). */
	public static boolean hidesSlot(Slot slot) {
		return slot.index < 9 && !(slot.container instanceof Inventory) && !slot.getItem().isEmpty() && isFiller(slot.getItem());
	}

	private static boolean isEnderChestIcon(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals("ender_chest")
				&& clean(stack.getHoverName().getString()).trim().equalsIgnoreCase("ender chest");
	}

	/** A backpack slot that is unlocked but has no backpack in it ("Empty Backpack Slot 1"): nothing to show. */
	private static boolean isEmptySlot(ItemStack icon) {
		return clean(icon.getHoverName().getString()).trim().toLowerCase(Locale.ROOT).startsWith("empty");
	}

	private static Tile makeTile(Entry entry, String key, boolean ender, int number, ItemStack icon, boolean locked, String activeKey, int liveRows) {
		boolean active = key.equals(activeKey);
		boolean empty = !locked && isEmptySlot(icon);
		StorageCache.Page page = locked || empty || active ? null : StorageCache.get(key);
		int rows = active ? liveRows : page != null ? page.rows() : ender ? 5 : 3;
		int h = locked || empty ? HEADING_H + 2 : HEADING_H + rows * CELL + 6;
		return new Tile(entry, key, ender, number, icon, locked, empty, page, rows, h, active);
	}

	/** The tiles of the /storage menu: its slots. */
	private static List<Tile> tilesOf(List<Entry> list, boolean ender) {
		int[] numbers = numbers(list, ender);
		List<Tile> tiles = new ArrayList<>();
		for (int i = 0; i < list.size(); i++) {
			Entry entry = list.get(i);
			tiles.add(makeTile(entry, (ender ? "E" : "B") + numbers[i], ender, numbers[i], entry.stack(), entry.locked(), null, 0));
		}
		tiles.sort(Comparator.comparingInt(Tile::number));
		return tiles;
	}

	// ======================================================================================
	// Rendering
	// ======================================================================================

	/** The /storage menu. */
	public static void render(Screen screen, AbstractContainerScreen<?> container, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		draw(screen, container, graphics, mouseX, mouseY);
	}

	/** An open page: the window with the page, the buttons and your inventory (the slots are drawn here too). */
	public static void renderPage(Screen screen, AbstractContainerScreen<?> container, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		StorageCache.snapshot(container, clean(container.getTitle().getString()).trim());
		drawPage(screen, container, graphics, mouseX, mouseY);
	}

	/**
	 * An open page, in the middle of the screen on a darkened game: the title, small buttons to jump to the other pages and
	 * backpacks, the page as one tile (its slots are the real ones of the menu), the buttons of the menu and your inventory.
	 */
	private static void drawPage(Screen screen, AbstractContainerScreen<?> container, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		ChestMenu menu = (ChestMenu) container.getMenu();
		Font font = Minecraft.getInstance().font;
		HITS.clear();
		currentScreen = screen;
		int liveRows = StorageCache.pageRows(menu);
		String title = clean(container.getTitle().getString()).trim();
		String activeKey = StorageCache.keyOf(title);

		// the other pages: from the overview as it was last seen
		List<StorageCache.Info> enderInfos = new ArrayList<>();
		List<StorageCache.Info> packInfos = new ArrayList<>();
		ItemStack activeIcon = null;
		for (StorageCache.Info info : StorageCache.overview()) {
			if (info.key().equals(activeKey) && !info.locked()) {
				activeIcon = info.icon(); // (an old overview can still call the open page "Locked Page")
			}
			if ((!info.locked() && !isEmptySlot(info.icon())) || info.key().equals(activeKey)) {
				(info.key().startsWith("E") ? enderInfos : packInfos).add(info);
			}
		}
		if (activeIcon == null) {
			activeIcon = new ItemStack(net.minecraft.world.item.Items.ENDER_CHEST);
			activeIcon.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(activeKey != null && activeKey.startsWith("E") ? "Ender Chest" : title));
		}
		boolean ender = activeKey == null || activeKey.startsWith("E");
		Tile tile = makeTile(null, activeKey == null ? "E0" : activeKey, ender,
				activeKey == null ? 0 : Integer.parseInt(activeKey.substring(1)), activeIcon, false, activeKey, liveRows);

		// ---- sizes ---------------------------------------------------------------------------------
		int pad = 10;
		int titleH = 24;
		int chipW = 17;
		int chipH = 14;
		int perRow = Math.max(1, TILE_W / (chipW + 2));
		int chipsH = 0;
		for (List<StorageCache.Info> group : List.of(enderInfos, packInfos)) {
			if (group.size() > 1) {
				chipsH += 12 + ((group.size() + perRow - 1) / perRow) * (chipH + 2) + 2;
			}
		}
		List<Entry> controls = new ArrayList<>();
		for (Entry entry : entries(container)) {
			if (entry.slot().index >= liveRows * 9 && entry.slot().index < menu.getRowCount() * 9) {
				controls.add(entry); // the row of buttons below the storage rows: Go Back, Close, next page ...
			}
		}
		int buttonsH = controls.isEmpty() ? 0 : 22;
		int panelW = TILE_W + 2 * pad;
		int panelH = 2 * pad + titleH + chipsH + tile.h() + 6 + buttonsH + 8 + INVENTORY_H;
		if (panelH > screen.height - 8) {
			// too small a window for the page buttons as well: the page and your inventory come first
			chipsH = 0;
			enderInfos.clear();
			packInfos.clear();
			panelH = 2 * pad + titleH + tile.h() + 6 + buttonsH + 8 + INVENTORY_H;
		}
		int px = (screen.width - panelW) / 2;
		// a window too small for the whole panel: the page and your inventory stay on screen, the title is cut off instead
		int py = panelH > screen.height - 8 ? screen.height - 4 - panelH : (screen.height - panelH) / 2;

		graphics.fill(0, 0, screen.width, screen.height, 0xD8000000); // the game behind is darkened
		TooltipStyle.panel(graphics, px, py, px + panelW, py + panelH);
		graphics.text(font, font.plainSubstrByWidth(title, panelW - 2 * pad), px + pad, py + pad + 2, TooltipStyle.GOLD, true);
		TooltipStyle.rule(graphics, px + pad, px + panelW - pad, py + pad + titleH - 6);

		// ---- jump to another page -------------------------------------------------------------------
		int y = py + pad + titleH;
		boolean carrying = !menu.getCarried().isEmpty();
		for (int g = 0; g < 2; g++) {
			List<StorageCache.Info> group = g == 0 ? enderInfos : packInfos;
			if (group.size() <= 1) {
				continue;
			}
			graphics.text(font, g == 0 ? "Ender Chest" : "Backpacks", px + pad, y + 2, g == 0 ? TooltipStyle.LPURPLE : TooltipStyle.AQUA, true);
			y += 12;
			for (int i = 0; i < group.size(); i++) {
				StorageCache.Info info = group.get(i);
				int cx = px + pad + (i % perRow) * (chipW + 2);
				int cy = y + (i / perRow) * (chipH + 2);
				boolean active = info.key().equals(activeKey);
				boolean hovered = mouseX >= cx && mouseX < cx + chipW && mouseY >= cy && mouseY < cy + chipH;
				TooltipStyle.card(graphics, cx, cy, cx + chipW, cy + chipH, hovered || active, false);
				graphics.centeredText(font, info.key().substring(1), cx + chipW / 2, cy + 3, active ? TooltipStyle.YELLOW : TooltipStyle.WHITE);
				if (!active) {
					String command = (g == 0 ? "enderchest " : "backpack ") + info.key().substring(1);
					HITS.add(new Hit(cx, cy, cx + chipW, cy + chipH, button -> {
						if (!carrying) {
							sendCommand(command); // with an item on the cursor a click must not leave the page
						}
					}));
				}
			}
			y += ((group.size() + perRow - 1) / perRow) * (chipH + 2) + 2;
		}

		// ---- the slots of the real menu: hidden unless they are in the tile / the inventory below ------------------
		int leftPos = 0;
		int topPos = 0;
		PLACED.clear(); // the slots are drawn and clicked by this window: only those that are in the tile / the inventory below
		viewY1 = py;
		viewY2 = py + panelH;
		drawTile(graphics, font, container, tile, px + pad, y, mouseX, mouseY, false, "", leftPos, topPos);
		y += tile.h() + 6;

		// ---- buttons of the menu ----------------------------------------------------------------------------------
		ItemStack hoveredStack = ItemStack.EMPTY;
		if (!controls.isEmpty()) {
			int total = -6;
			for (Entry control : controls) {
				total += font.width(label(control)) + 16 + 6;
			}
			int bx = px + (panelW - total) / 2;
			for (Entry control : controls) {
				int w = font.width(label(control)) + 16;
				boolean hovered = mouseX >= bx && mouseX < bx + w && mouseY >= y && mouseY < y + 16;
				TooltipStyle.card(graphics, bx, y, bx + w, y + 16, hovered, false);
				graphics.centeredText(font, label(control), bx + w / 2, y + 4, hovered ? TooltipStyle.YELLOW : TooltipStyle.WHITE);
				Slot slot = control.slot();
				HITS.add(new Hit(bx, y, bx + w, y + 16, button -> click(container, slot, button)));
				if (hovered) {
					hoveredStack = control.stack();
				}
				bx += w + 6;
			}
		}
		y += buttonsH + 8;

		// ---- your inventory ------------------------------------------------------------------------------------
		int invX = px + (panelW - 9 * CELL) / 2;
		int first = menu.getRowCount() * 9; // the slots of the player come after those of the chest
		List<Slot> slots = menu.slots;
		for (int i = 0; i < 36 && first + i < slots.size(); i++) {
			int row = i < 27 ? i / 9 : 3;
			int sx = invX + (i % 9) * CELL;
			int sy = y + row * CELL + (i >= 27 ? 4 : 0);
			graphics.fill(sx, sy, sx + CELL - 1, sy + CELL - 1, 0xFF0B0014);
			place(slots.get(first + i), sx, sy, leftPos, topPos);
		}

		// ---- the slots themselves ------------------------------------------------------------------------------
		Slot hover = null;
		for (Placed placed : PLACED) {
			if (hidesSlot(placed.slot())) {
				continue; // a filler pane of the first row: the purple cell shows instead
			}
			boolean over = mouseX >= placed.x() && mouseX < placed.x() + CELL - 1 && mouseY >= placed.y() && mouseY < placed.y() + CELL - 1;
			if (over) {
				hover = placed.slot();
				graphics.fill(placed.x(), placed.y(), placed.x() + CELL - 1, placed.y() + CELL - 1, 0x40FFFFFF);
			}
			ItemStack stack = placed.slot().getItem();
			if (!stack.isEmpty()) {
				graphics.item(stack, placed.x(), placed.y());
				graphics.itemDecorations(font, stack, placed.x(), placed.y());
			}
		}
		hoveredSlot = hover;
		ItemStack carried = menu.getCarried();
		if (hover != null && hover.hasItem() && carried.isEmpty()) {
			graphics.setTooltipForNextFrame(font, hover.getItem(), mouseX, mouseY);
		} else if (!hoveredStack.isEmpty() && carried.isEmpty()) {
			graphics.setTooltipForNextFrame(font, hoveredStack, mouseX, mouseY);
		}
		if (!carried.isEmpty()) {
			graphics.item(carried, mouseX - 8, mouseY - 8); // the item on the cursor
			graphics.itemDecorations(font, carried, mouseX - 8, mouseY - 8);
		}
	}

	private static void draw(Screen screen, AbstractContainerScreen<?> container, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		Font font = Minecraft.getInstance().font;
		long now = System.currentTimeMillis();
		HITS.clear();
		if (searchBox == null) {
			searchBox = new EditBox(font, 0, 0, 100, 14, Component.literal("Search"));
			searchBox.setMaxLength(MAX_QUERY);
			searchBox.setResponder(text -> scrollY = 0);
		}
		boolean newScreen = screen != currentScreen;
		if (newScreen) {
			currentScreen = screen;
			searchBox.setFocused(false);
			if (now - lastRender > 1500) { // the window was closed in between: start fresh
				scrollY = 0;
				searchBox.setValue("");
			}
		}
		lastRender = now;
		String query = searchBox.getValue();
		boolean searchFocused = searchBox.isFocused();
		String lowerQuery = query.toLowerCase(Locale.ROOT).trim();

		// ---- what is in the window -------------------------------------------------------------
		List<Tile> ender;
		List<Tile> packs;
		List<Entry> controls = new ArrayList<>();

		List<Entry> enderEntries = new ArrayList<>();
		List<Entry> packEntries = new ArrayList<>();
		for (Entry entry : entries(container)) {
			(entry.kind() == Kind.ENDER ? enderEntries : entry.kind() == Kind.BACKPACK ? packEntries : controls).add(entry);
		}
		if (enderEntries.size() > MAX_ENDER_PAGES) {
			// an extra icon named "Ender Chest" is the heading of the row, not a page
			enderEntries.removeIf(entry -> isEnderChestIcon(entry.stack()));
		}
		ender = tilesOf(enderEntries, true);
		packs = tilesOf(packEntries, false);
		if (entriesAt != overviewFor) { // only when the entries were read again, not on every frame
			overviewFor = entriesAt;
			List<StorageCache.Info> infos = new ArrayList<>();
			for (Tile tile : ender) {
				infos.add(new StorageCache.Info(tile.key(), tile.icon().copy(), tile.locked()));
			}
			for (Tile tile : packs) {
				infos.add(new StorageCache.Info(tile.key(), tile.icon().copy(), tile.locked()));
			}
			StorageCache.setOverview(infos);
		}

		// ---- window ----------------------------------------------------------------------------
		int pad = 10;
		int barW = 8;
		int titleH = 24;
		int buttonsH = controls.isEmpty() ? 0 : 22;
		// your inventory below the window (like the normal menu): backpacks are put into an empty backpack slot by picking
		// them up here and clicking the slot, or with shift-click
		List<Slot> playerSlots = new ArrayList<>();
		for (Slot slot : container.getMenu().slots) {
			if (slot.container instanceof Inventory) {
				playerSlots.add(slot);
			}
		}
		boolean showInventory = !playerSlots.isEmpty() && screen.height >= 220;
		int inventoryH = showInventory ? INVENTORY_H + 8 : 0;
		int footerH = buttonsH + inventoryH;
		int columns = Math.max(1, Math.min(4, (screen.width - 24 - 2 * pad - barW + TILE_GAP) / (TILE_W + TILE_GAP)));
		int innerW = columns * TILE_W + (columns - 1) * TILE_GAP;
		int panelW = innerW + 2 * pad + barW;
		int panelH = Math.min(screen.height - 16, 460);
		int px = (screen.width - panelW) / 2;
		int py = (screen.height - panelH) / 2;
		viewX1 = px + pad;
		viewX2 = viewX1 + innerW + barW;
		viewY1 = py + pad + titleH;
		viewY2 = py + panelH - pad - footerH;
		int viewH = Math.max(20, viewY2 - viewY1);

		graphics.fill(0, 0, screen.width, screen.height, 0xA0000000);
		TooltipStyle.panel(graphics, px, py, px + panelW, py + panelH);

		// ---- title and search ---------------------------------------------------------------------
		graphics.text(font, "Storage", px + pad, py + pad + 2, TooltipStyle.GOLD, true);
		int searchW = Math.min(130, panelW / 3);
		int sx2 = px + panelW - pad;
		int sx1 = sx2 - searchW;
		int sy1 = py + pad - 1;
		boolean searchHover = mouseX >= sx1 && mouseX < sx2 && mouseY >= sy1 && mouseY < sy1 + 15;
		TooltipStyle.card(graphics, sx1, sy1, sx2, sy1 + 15, searchFocused || searchHover, false);
		String shown = query.isEmpty() && !searchFocused ? "Search..." : query + (searchFocused && now / 500 % 2 == 0 ? "_" : "");
		graphics.text(font, font.plainSubstrByWidth(shown, searchW - 8), sx1 + 4, sy1 + 4, query.isEmpty() ? TooltipStyle.GRAY : TooltipStyle.WHITE, true);
		TooltipStyle.rule(graphics, px + pad, px + panelW - pad, py + pad + titleH - 6);

		// ---- where everything goes (relative to the top of the scrolled content) -----------------------
		List<int[]> place = new ArrayList<>(); // x, y of each tile in the order ender..., packs...
		int[] heights = new int[columns];
		int y = 0;
		int enderHeaderY = y;
		y += 18;
		y = masonry(ender, columns, y, heights, place);
		y += 6;
		int packHeaderY = y;
		y += 18;
		y = masonry(packs, columns, y, heights, place);
		int contentH = y;
		maxScroll = Math.max(0, contentH - viewH);
		List<Tile> all = new ArrayList<>(ender);
		all.addAll(packs);
		scrollY = Math.max(0, Math.min(maxScroll, scrollY));
		int offsetY = viewY1 - (int) scrollY;

		ItemStack hoveredStack = ItemStack.EMPTY;
		boolean mouseInView = mouseX >= viewX1 && mouseX < viewX1 + innerW && mouseY >= viewY1 && mouseY < viewY2;

		graphics.enableScissor(viewX1 - 1, viewY1, viewX2, viewY2);
		drawSection(graphics, font, "Ender Chest", TooltipStyle.LPURPLE, ender, viewX1, viewX1 + innerW, offsetY + enderHeaderY);
		drawSection(graphics, font, "Backpacks", TooltipStyle.AQUA, packs, viewX1, viewX1 + innerW, offsetY + packHeaderY);
		for (int i = 0; i < all.size(); i++) {
			Tile tile = all.get(i);
			int tx = viewX1 + place.get(i)[0];
			int ty = offsetY + place.get(i)[1];
			if (ty + tile.h() < viewY1 || ty > viewY2) {
				continue; // not on screen
			}
			ItemStack hover = drawTile(graphics, font, container, tile, tx, ty, mouseX, mouseY, mouseInView, lowerQuery, 0, 0);
			if (!hover.isEmpty()) {
				hoveredStack = hover;
			}
		}
		graphics.disableScissor();
		BookStyle.drawScrollbar(graphics, viewX2 - 3, viewY1, viewY2, viewH, scrollY, maxScroll);

		// ---- buttons of the menu (Go Back, Close, ...) --------------------------------------------------
		int controlsY = viewY2 + 4;
		if (!controls.isEmpty()) {
			int total = -6;
			for (Entry control : controls) {
				total += font.width(label(control)) + 16 + 6;
			}
			int bx = px + (panelW - total) / 2;
			for (Entry control : controls) {
				int w = font.width(label(control)) + 16;
				boolean hovered = mouseX >= bx && mouseX < bx + w && mouseY >= controlsY && mouseY < controlsY + 16;
				TooltipStyle.card(graphics, bx, controlsY, bx + w, controlsY + 16, hovered, false);
				graphics.centeredText(font, label(control), bx + w / 2, controlsY + 4, hovered ? TooltipStyle.YELLOW : TooltipStyle.WHITE);
				Slot slot = control.slot();
				HITS.add(new Hit(bx, controlsY, bx + w, controlsY + 16, button -> click(container, slot, button)));
				if (hovered) {
					hoveredStack = control.stack();
				}
				bx += w + 6;
			}
		}

		HITS.add(new Hit(sx1, sy1, sx2, sy1 + 15, button -> screen.setFocused(searchBox)));

		// ---- your inventory ------------------------------------------------------------------------------------
		if (showInventory) {
			int invX = px + (panelW - 9 * CELL) / 2;
			int invY = viewY2 + buttonsH + 4;
			TooltipStyle.rule(graphics, px + pad, px + panelW - pad, invY - 3);
			for (int i = 0; i < playerSlots.size() && i < 36; i++) {
				Slot slot = playerSlots.get(i);
				int row = i < 27 ? i / 9 : 3;
				int sx = invX + (i % 9) * CELL;
				int sy = invY + row * CELL + (i >= 27 ? 4 : 0);
				boolean over = mouseX >= sx && mouseX < sx + CELL - 1 && mouseY >= sy && mouseY < sy + CELL - 1;
				graphics.fill(sx, sy, sx + CELL - 1, sy + CELL - 1, over ? TooltipStyle.CARD_HOVER : 0xFF0B0014);
				ItemStack stack = slot.getItem();
				if (!stack.isEmpty()) {
					graphics.item(stack, sx, sy);
					graphics.itemDecorations(font, stack, sx, sy);
					if (over) {
						hoveredStack = stack;
					}
				}
				HITS.add(new Hit(sx, sy, sx + CELL - 1, sy + CELL - 1, button -> clickSlot(container, slot, button)));
			}
		}

		if (!hoveredStack.isEmpty() && container.getMenu().getCarried().isEmpty()) {
			graphics.setTooltipForNextFrame(font, hoveredStack, mouseX, mouseY);
		}
		ItemStack carried = container.getMenu().getCarried();
		if (!carried.isEmpty()) {
			graphics.item(carried, mouseX - 8, mouseY - 8); // the item on the cursor (the normal screen is not drawn)
			graphics.itemDecorations(font, carried, mouseX - 8, mouseY - 8);
		}
	}

	/** Moves a slot of the real menu to this place of the screen (leftPos / topPos are where the menu thinks it is). */
	private static void place(Slot slot, int x, int y, int leftPos, int topPos) {
		PLACED.add(new Placed(slot, x, y));
	}

	/** Puts the tiles into the shortest column, one after the other. Returns the y below the longest column. */
	private static int masonry(List<Tile> tiles, int columns, int startY, int[] heights, List<int[]> place) {
		java.util.Arrays.fill(heights, startY);
		for (Tile tile : tiles) {
			int column = 0;
			for (int c = 1; c < columns; c++) {
				if (heights[c] < heights[column]) {
					column = c;
				}
			}
			place.add(new int[]{column * (TILE_W + TILE_GAP), heights[column]});
			heights[column] += tile.h() + TILE_GAP;
		}
		int end = startY;
		for (int h : heights) {
			end = Math.max(end, h);
		}
		return end;
	}

	private static void drawSection(GuiGraphicsExtractor graphics, Font font, String text, int color, List<Tile> tiles, int x1, int x2, int y) {
		int open = 0;
		for (Tile tile : tiles) {
			if (!tile.locked() && !tile.empty()) {
				open++;
			}
		}
		graphics.text(font, text, x1, y + 2, color, true);
		String counter = open + "/" + tiles.size() + " in use";
		graphics.text(font, counter, x2 - font.width(counter), y + 2, TooltipStyle.GRAY, true);
		TooltipStyle.rule(graphics, x1, x2, y + 13);
	}

	/** Draws one page or backpack with its items. Returns the item the mouse is on (or the icon of the tile on its heading). */
	private static ItemStack drawTile(GuiGraphicsExtractor graphics, Font font, AbstractContainerScreen<?> container, Tile tile,
									  int x, int y, int mouseX, int mouseY, boolean mouseInView, String lowerQuery, int leftPos, int topPos) {
		boolean hovered = mouseInView && mouseX >= x && mouseX < x + TILE_W && mouseY >= y && mouseY < y + tile.h();
		TooltipStyle.card(graphics, x, y, x + TILE_W, y + tile.h(), hovered || tile.active(), tile.locked());

		// heading: the icon of the page and its name
		Component name = tile.ender() && tile.number() > 0 && isEnderChestIcon(tile.icon())
				? Component.literal("Ender Chest Page " + tile.number()).withColor(0x55FF55) // the page you have open is a plain chest icon
				: display(tile.icon());
		graphics.item(tile.icon(), x + 2, y + 1);
		int textX = x + 22;
		if (tile.locked()) {
			graphics.text(font, font.plainSubstrByWidth(clean(name.getString()).trim(), TILE_W - 26), textX, y + 5, TooltipStyle.DGRAY, true);
		} else {
			List<FormattedCharSequence> lines = font.split(name, TILE_W - 26);
			if (!lines.isEmpty()) {
				graphics.text(font, lines.getFirst(), textX, y + 5, tile.active() ? TooltipStyle.YELLOW : TooltipStyle.WHITE, true);
			}
		}
		boolean titleMatches = !lowerQuery.isEmpty() && clean(name.getString()).toLowerCase(Locale.ROOT).contains(lowerQuery);

		ItemStack hoveredStack = ItemStack.EMPTY;
		if (hovered && mouseY < y + HEADING_H) {
			hoveredStack = tile.icon();
		}

		if (!tile.locked() && !tile.empty()) {
			int gx = x + 4;
			int gy = y + HEADING_H;
			boolean anyMatch = false;
			for (int r = 0; r < tile.rows(); r++) {
				for (int c = 0; c < 9; c++) {
					int cx = gx + c * CELL;
					int cy = gy + r * CELL;
					// the empty places of the first row have their own colour
					ItemStack here = tile.active() ? container.getMenu().slots.get(r * 9 + c).getItem()
							: tile.page() == null ? ItemStack.EMPTY : tile.page().items().get(r * 9 + c);
					graphics.fill(cx, cy, cx + CELL - 1, cy + CELL - 1, r == 0 && isFiller(here) ? FIRST_ROW_EMPTY : 0xFF0B0014);
					if (tile.active()) {
						// the real slot of the open page goes here (only while the whole cell is in the window)
						if (cy >= viewY1 && cy + CELL - 1 <= viewY2) {
							place(container.getMenu().slots.get(r * 9 + c), cx, cy, leftPos, topPos);
						}
						continue;
					}
					ItemStack stack = tile.page() == null ? ItemStack.EMPTY : tile.page().items().get(r * 9 + c);
					boolean match = !stack.isEmpty() && !lowerQuery.isEmpty()
							&& clean(stack.getHoverName().getString()).toLowerCase(Locale.ROOT).contains(lowerQuery);
					anyMatch |= match;
					if (stack.isEmpty()) {
						continue;
					}
					graphics.item(stack, cx, cy);
					graphics.itemDecorations(font, stack, cx, cy);
					if (!lowerQuery.isEmpty()) {
						if (match) {
							graphics.outline(cx, cy, CELL - 1, CELL - 1, TooltipStyle.GOLD);
						} else if (!titleMatches) {
							graphics.fill(cx, cy, cx + CELL - 1, cy + CELL - 1, 0xB00B0014); // not what is searched: dimmed
						}
					}
					if (hovered && mouseX >= cx && mouseX < cx + CELL - 1 && mouseY >= cy && mouseY < cy + CELL - 1) {
						hoveredStack = stack;
					}
				}
			}
			if (tile.page() == null && !tile.active()) {
				graphics.centeredText(font, "Open this page once to see its items", x + TILE_W / 2, gy + tile.rows() * CELL / 2 - 4, TooltipStyle.GRAY);
			}
			if (!lowerQuery.isEmpty() && !anyMatch && !titleMatches && !tile.active()) {
				graphics.fill(x + 1, y + 1, x + TILE_W - 1, y + HEADING_H - 1, 0x80000000);
			}
		}

		// a click on the tile (the part that is on screen) opens the page; the open page's own slots are the real ones
		int hy1 = Math.max(y, viewY1);
		int hy2 = Math.min(y + tile.h(), viewY2);
		if (hy1 < hy2 && !tile.active()) {
			if (tile.entry() != null) {
				Slot slot = tile.entry().slot();
				HITS.add(new Hit(x, hy1, x + TILE_W, hy2, button -> click(container, slot, button)));
			} else if (!tile.locked()) {
				String command = (tile.ender() ? "enderchest " : "backpack ") + tile.number();
				HITS.add(new Hit(x, hy1, x + TILE_W, hy2, button -> {
					if (container.getMenu().getCarried().isEmpty()) {
						sendCommand(command); // with an item on the cursor a click must not leave the page
					}
				}));
			}
		}
		return hoveredStack;
	}

	/** The name as shown: Hypixel puts the number of the page in the stack size ("Ender Chest Page" x3 -> "... Page 3"). */
	private static Component display(ItemStack stack) {
		Component name = stack.getHoverName();
		int count = stack.getCount();
		String text = clean(name.getString()).trim();
		if (count > 1 && !text.isEmpty() && !Character.isDigit(text.charAt(text.length() - 1))) {
			return name.copy().append(Component.literal(" " + count));
		}
		return name;
	}

	private static String label(Entry entry) {
		return clean(entry.stack().getHoverName().getString()).trim();
	}

	// ======================================================================================
	// Input
	// ======================================================================================

	private static Hit hitAt(double mouseX, double mouseY) {
		for (int i = HITS.size() - 1; i >= 0; i--) {
			if (HITS.get(i).contains(mouseX, mouseY)) {
				return HITS.get(i);
			}
		}
		return null;
	}

	/** Left or right click in the /storage menu. Always consumed so the normal menu logic never runs. */
	public static boolean click(double mouseX, double mouseY, int button, boolean shift) {
		clickShift = shift;
		if (currentScreen != null) {
			currentScreen.setFocused(null); // the search box takes the focus again if it was the thing that was hit
		}
		Hit hit = button == 0 || button == 1 ? hitAt(mouseX, mouseY) : null;
		if (hit != null) {
			hit.action().accept(button);
		}
		return true;
	}

	/**
	 * A click while a page is open. Tiles, buttons and the search box act here; a click on a slot is a click on that slot
	 * of the menu (picks up / puts down, shift-click moves the stack, a double click gathers the same items). A click
	 * anywhere else does nothing, so it can never drop the item on the cursor.
	 */
	public static boolean pageClick(Screen screen, AbstractContainerScreen<?> container, double mouseX, double mouseY, int button,
									boolean shift, boolean doubleClick) {
		if (currentScreen != null) {
			currentScreen.setFocused(null);
		}
		Hit hit = button == 0 || button == 1 ? hitAt(mouseX, mouseY) : null;
		if (hit != null) {
			hit.action().accept(button);
			return true;
		}
		if (button != 0 && button != 1) {
			return true;
		}
		for (Placed placed : PLACED) {
			if (mouseX >= placed.x() && mouseX < placed.x() + CELL - 1 && mouseY >= placed.y() && mouseY < placed.y() + CELL - 1) {
				slotClick(container, placed.slot(), button, shift, doubleClick);
				return true;
			}
		}
		return true;
	}

	private static void slotClick(AbstractContainerScreen<?> container, Slot slot, int button, boolean shift, boolean doubleClick) {
		Minecraft client = Minecraft.getInstance();
		if (client.gameMode == null || client.player == null) {
			return;
		}
		ContainerInput type = ContainerInput.PICKUP;
		if (shift) {
			type = ContainerInput.QUICK_MOVE;
		} else if (doubleClick && button == 0 && !container.getMenu().getCarried().isEmpty()) {
			type = ContainerInput.PICKUP_ALL; // a double click gathers all the items of that kind onto the cursor
		}
		client.gameMode.handleContainerInput(container.getMenu().containerId, slot.index, button, type, client.player);
	}

	/** The keys of the normal menu on the slot under the mouse: 1-9 swap with the hotbar, F swaps with the off hand, Q drops. */
	public static boolean pageKey(AbstractContainerScreen<?> container, KeyEvent event) {
		Minecraft client = Minecraft.getInstance();
		if (hoveredSlot == null || client.gameMode == null || client.player == null || !container.getMenu().getCarried().isEmpty()) {
			return false;
		}
		int id = container.getMenu().containerId;
		if (client.options.keySwapOffhand.matches(event)) {
			client.gameMode.handleContainerInput(id, hoveredSlot.index, 40, ContainerInput.SWAP, client.player);
			return true;
		}
		for (int i = 0; i < 9; i++) {
			if (client.options.keyHotbarSlots[i].matches(event)) {
				client.gameMode.handleContainerInput(id, hoveredSlot.index, i, ContainerInput.SWAP, client.player);
				return true;
			}
		}
		if (client.options.keyDrop.matches(event) && hoveredSlot.hasItem()) {
			client.gameMode.handleContainerInput(id, hoveredSlot.index, event.hasControlDown() ? 1 : 0, ContainerInput.THROW, client.player);
			return true;
		}
		return false;
	}

	public static boolean scroll(double mouseX, double mouseY, double amount) {
		scrollY = Math.max(0, Math.min(maxScroll, scrollY - amount * 24));
		return true;
	}

	/** A key while the window is open: goes to the search box once it is clicked. Returns true if the key was used. */
	public static boolean key(KeyEvent event) {
		if (searchBox == null || !searchBox.isFocused() || event.isEscape()) {
			return false; // Esc closes the menu as usual
		}
		if (event.isConfirmation()) {
			currentScreen.setFocused(null);
			return true;
		}
		// the letters themselves arrive as typed characters; this is for backspace, arrows, copy and paste
		searchBox.keyPressed(event);
		return true;
	}

	/** Opens a page by command (at most one every 100 ms). */
	private static void sendCommand(String command) {
		long now = System.currentTimeMillis();
		Minecraft client = Minecraft.getInstance();
		if (now - lastCommand < 100 || client.player == null) {
			return;
		}
		lastCommand = now;
		client.player.connection.sendCommand(command);
	}

	private static boolean clickShift = false;

	/** A click on a slot of your inventory: a normal click, or a shift-click that moves the stack (into an empty backpack slot, say). */
	private static void clickSlot(AbstractContainerScreen<?> container, Slot slot, int mouseButton) {
		Minecraft client = Minecraft.getInstance();
		if (client.gameMode != null && client.player != null) {
			client.gameMode.handleContainerInput(container.getMenu().containerId, slot.index, mouseButton,
					clickShift ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP, client.player);
		}
	}

	/** Sends a click on a slot of the real menu to the server. */
	private static void click(AbstractContainerScreen<?> container, Slot slot, int mouseButton) {
		Minecraft client = Minecraft.getInstance();
		if (client.gameMode != null && client.player != null) {
			client.gameMode.handleContainerInput(container.getMenu().containerId, slot.index, mouseButton,
					ContainerInput.PICKUP, client.player);
		}
	}

	private static String clean(String text) {
		return text.indexOf('§') < 0 ? text : FORMATTING.matcher(text).replaceAll("");
	}
}
