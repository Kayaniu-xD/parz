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
 * The /storage menu as one overview of everything: every Ender Chest page and every Backpack as a small inventory with
 * its items, in a scrollable, searchable window in the design of the Parz website (dark purple tooltip panel, purple
 * pixel borders). Like the pets book it does not open a new screen: the real SkyBlock menu stays open and is only drawn
 * differently, a click on a page is sent to the server as a normal click on the slot of the real menu. The items of a
 * page are those seen the last time the page was open (see StorageCache), the server sends them only then.
 * The inside of a page (Ender Chest (1/3), ... Backpack (Slot #2)) keeps the real menu, only its frame is redrawn.
 */
public final class StorageView {
	private static final Pattern TITLE = Pattern.compile("^Storage$");
	private static final Pattern FORMATTING = Pattern.compile("§.");
	private static final Pattern TRAILING_NUMBER = Pattern.compile("(\\d+)\\s*$");

	private static final int CELL = 18;
	private static final int TILE_W = 9 * CELL + 8;
	private static final int HEADING_H = 18;
	private static final int TILE_GAP = 8;
	private static final int MAX_QUERY = 30;

	private enum Kind { ENDER, BACKPACK, CONTROL }

	private record Entry(Slot slot, ItemStack stack, Kind kind, boolean locked) {
	}

	/** One page or backpack of the overview. number is 1-based, h the height of the tile, page the remembered items (or null). */
	private record Tile(Entry entry, String key, int number, StorageCache.Page page, int rows, int h) {
	}

	/** action(button) is called with the mouse button (0 left, 1 right). */
	private record Hit(int x1, int y1, int x2, int y2, java.util.function.IntConsumer action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	private static final List<Hit> HITS = new ArrayList<>();
	private static int lastContainerId = -1;
	private static double scrollY = 0;
	private static int maxScroll = 0;
	private static int viewX1, viewY1, viewX2, viewY2;
	/** The search box. It is not a widget of the screen (the menu draws itself); it only keeps the text, and the screen's focus sends the typed letters to it. */
	private static EditBox searchBox;
	private static Screen currentScreen;

	private StorageView() {
	}

	/** True if this screen is the /storage overview and should be drawn in the Parz style. */
	public static boolean applies(Screen screen) {
		if (!(screen instanceof AbstractContainerScreen<?> container)
				|| !ParzConfigDefinition.STORAGE_MENU.isEnabled()
				|| !SkyBlockDetector.featuresActive()) {
			return false;
		}
		if (!TITLE.matcher(clean(screen.getTitle().getString()).trim()).matches()) {
			return false;
		}
		for (Entry entry : entries(container)) {
			if (entry.kind() != Kind.CONTROL) {
				return true; // while the menu is still empty the normal menu is shown
			}
		}
		return false;
	}

	// ======================================================================================
	// The pages themselves (Ender Chest (1/3), ... Backpack (Slot #2)): only the frame is redrawn, the slots, the items,
	// the tooltips and all clicks stay the ones of the real menu, so moving items works exactly as before.
	// ======================================================================================

	private static final Pattern PAGE_TITLE = Pattern.compile("^(Ender Chest \\(\\d+/\\d+\\)|.*\\(Slot #\\d+\\))$");

	/** True if this screen is the inside of an Ender Chest page or a backpack. */
	public static boolean pageApplies(Screen screen) {
		return screen instanceof AbstractContainerScreen<?> container
				&& container.getMenu() instanceof ChestMenu
				&& ParzConfigDefinition.STORAGE_MENU.isEnabled()
				&& SkyBlockDetector.featuresActive()
				&& PAGE_TITLE.matcher(clean(screen.getTitle().getString()).trim()).matches();
	}

	private static int pageHeight(AbstractContainerScreen<?> container) {
		return 114 + ((ChestMenu) container.getMenu()).getRowCount() * 18;
	}

	/** The frame behind the slots: dimmed game, tooltip panel, a card behind every slot. Same position as the vanilla texture. */
	public static void drawPageBackground(Screen screen, GuiGraphicsExtractor graphics) {
		AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
		StorageCache.snapshot(container, clean(screen.getTitle().getString()).trim());
		int h = pageHeight(container);
		int left = (screen.width - 176) / 2;
		int top = (screen.height - h) / 2;
		graphics.fill(0, 0, screen.width, screen.height, 0xA0000000);
		TooltipStyle.panel(graphics, left - 8, top - 6, left + 176 + 8, top + h + 6);
		for (Slot slot : container.getMenu().slots) {
			int x = left + slot.x - 1;
			int y = top + slot.y - 1;
			TooltipStyle.card(graphics, x, y, x + 18, y + 18, false, false);
		}
		// a line between the chest and the inventory of the player
		TooltipStyle.rule(graphics, left, left + 176, top + h - 94 - 3);
	}

	/** The two labels (title of the page and "Inventory") in the colours of the website. Coordinates are relative to the menu. */
	public static void drawPageLabels(Screen screen, GuiGraphicsExtractor graphics) {
		AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
		Font font = Minecraft.getInstance().font;
		graphics.text(font, clean(screen.getTitle().getString()).trim(), 8, 6, TooltipStyle.GOLD, true);
		graphics.text(font, "Inventory", 8, pageHeight(container) - 94, TooltipStyle.AQUA, true);
	}

	// ======================================================================================
	// Reading the menu
	// ======================================================================================

	private static List<Entry> entries(AbstractContainerScreen<?> container) {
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

	private static List<Tile> tiles(List<Entry> list, boolean ender) {
		int[] numbers = numbers(list, ender);
		List<Tile> tiles = new ArrayList<>();
		for (int i = 0; i < list.size(); i++) {
			Entry entry = list.get(i);
			String key = (ender ? "E" : "B") + numbers[i];
			StorageCache.Page page = entry.locked() ? null : StorageCache.get(key);
			int rows = page != null ? page.rows() : ender ? 5 : 3;
			int h = entry.locked() ? HEADING_H + 2 : HEADING_H + rows * CELL + 6;
			tiles.add(new Tile(entry, key, numbers[i], page, rows, h));
		}
		tiles.sort(Comparator.comparingInt(Tile::number));
		return tiles;
	}

	// ======================================================================================
	// Rendering
	// ======================================================================================

	public static void render(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
		Font font = Minecraft.getInstance().font;
		HITS.clear();
		currentScreen = screen;
		if (searchBox == null) {
			searchBox = new EditBox(font, 0, 0, 100, 14, Component.literal("Search"));
			searchBox.setMaxLength(MAX_QUERY);
			searchBox.setResponder(text -> scrollY = 0);
		}
		int containerId = container.getMenu().containerId;
		if (containerId != lastContainerId) {
			lastContainerId = containerId;
			scrollY = 0;
			searchBox.setValue("");
			screen.setFocused(null);
		}
		String query = searchBox.getValue();
		boolean searchFocused = searchBox.isFocused();

		List<Entry> enderEntries = new ArrayList<>();
		List<Entry> packEntries = new ArrayList<>();
		List<Entry> controls = new ArrayList<>();
		for (Entry entry : entries(container)) {
			(entry.kind() == Kind.ENDER ? enderEntries : entry.kind() == Kind.BACKPACK ? packEntries : controls).add(entry);
		}
		List<Tile> ender = tiles(enderEntries, true);
		List<Tile> packs = tiles(packEntries, false);

		// ---- window -------------------------------------------------------------------------
		int pad = 10;
		int barW = 8;
		int titleH = 24;
		int footerH = controls.isEmpty() ? 0 : 26;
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
		int viewH = viewY2 - viewY1;

		graphics.fill(0, 0, screen.width, screen.height, 0xA0000000);
		TooltipStyle.panel(graphics, px, py, px + panelW, py + panelH);

		// ---- title and search ----------------------------------------------------------------
		graphics.text(font, "Storage", px + pad, py + pad + 2, TooltipStyle.GOLD, true);
		int searchW = Math.min(130, panelW / 2);
		int sx2 = px + panelW - pad;
		int sx1 = sx2 - searchW;
		int sy1 = py + pad - 1;
		boolean searchHover = mouseX >= sx1 && mouseX < sx2 && mouseY >= sy1 && mouseY < sy1 + 15;
		TooltipStyle.card(graphics, sx1, sy1, sx2, sy1 + 15, searchFocused || searchHover, false);
		String shown = query.isEmpty() && !searchFocused ? "Search..." : query + (searchFocused && System.currentTimeMillis() / 500 % 2 == 0 ? "_" : "");
		graphics.text(font, font.plainSubstrByWidth(shown, searchW - 8), sx1 + 4, sy1 + 4, query.isEmpty() ? TooltipStyle.GRAY : TooltipStyle.WHITE, true);
		TooltipStyle.rule(graphics, px + pad, px + panelW - pad, py + pad + titleH - 6);

		// ---- where everything goes (relative to the top of the scrolled content) ---------------------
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
		scrollY = Math.max(0, Math.min(maxScroll, scrollY));
		int offsetY = viewY1 - (int) scrollY;

		ItemStack hoveredStack = ItemStack.EMPTY;
		String lowerQuery = query.toLowerCase(Locale.ROOT).trim();
		boolean mouseInView = mouseX >= viewX1 && mouseX < viewX1 + innerW && mouseY >= viewY1 && mouseY < viewY2;

		graphics.enableScissor(viewX1 - 1, viewY1, viewX2, viewY2);
		drawSection(graphics, font, "Ender Chest", TooltipStyle.LPURPLE, ender, viewX1, viewX1 + innerW, offsetY + enderHeaderY);
		drawSection(graphics, font, "Backpacks", TooltipStyle.AQUA, packs, viewX1, viewX1 + innerW, offsetY + packHeaderY);
		List<Tile> all = new ArrayList<>(ender);
		all.addAll(packs);
		for (int i = 0; i < all.size(); i++) {
			Tile tile = all.get(i);
			int tx = viewX1 + place.get(i)[0];
			int ty = offsetY + place.get(i)[1];
			if (ty + tile.h() < viewY1 || ty > viewY2) {
				continue; // not on screen
			}
			ItemStack hover = drawTile(graphics, font, container, tile, tx, ty, mouseX, mouseY, mouseInView, lowerQuery);
			if (!hover.isEmpty()) {
				hoveredStack = hover;
			}
		}
		graphics.disableScissor();
		BookStyle.drawScrollbar(graphics, viewX2 - 3, viewY1, viewY2, viewH, scrollY, maxScroll);

		// ---- buttons of the menu (Go Back, Close, ...) ---------------------------------------------
		if (!controls.isEmpty()) {
			int total = -6;
			for (Entry control : controls) {
				total += font.width(label(control)) + 16 + 6;
			}
			int bx = px + (panelW - total) / 2;
			int by = py + panelH - pad - 16;
			for (Entry control : controls) {
				int w = font.width(label(control)) + 16;
				boolean hovered = mouseX >= bx && mouseX < bx + w && mouseY >= by && mouseY < by + 16;
				TooltipStyle.card(graphics, bx, by, bx + w, by + 16, hovered, false);
				graphics.centeredText(font, label(control), bx + w / 2, by + 4, hovered ? TooltipStyle.YELLOW : TooltipStyle.WHITE);
				Slot slot = control.slot();
				HITS.add(new Hit(bx, by, bx + w, by + 16, button -> click(container, slot, button)));
				if (hovered) {
					hoveredStack = control.stack();
				}
				bx += w + 6;
			}
		}
		HITS.add(new Hit(sx1, sy1, sx2, sy1 + 15, button -> screen.setFocused(searchBox)));

		if (!hoveredStack.isEmpty()) {
			graphics.setTooltipForNextFrame(font, hoveredStack, mouseX, mouseY);
		}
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
			if (!tile.entry().locked()) {
				open++;
			}
		}
		graphics.text(font, text, x1, y + 2, color, true);
		String counter = open + "/" + tiles.size() + " unlocked";
		graphics.text(font, counter, x2 - font.width(counter), y + 2, TooltipStyle.GRAY, true);
		TooltipStyle.rule(graphics, x1, x2, y + 13);
	}

	/** Draws one page or backpack with its items. Returns the item the mouse is on (or the tile's own item on its heading). */
	private static ItemStack drawTile(GuiGraphicsExtractor graphics, Font font, AbstractContainerScreen<?> container, Tile tile,
									  int x, int y, int mouseX, int mouseY, boolean mouseInView, String lowerQuery) {
		Entry entry = tile.entry();
		boolean hovered = mouseInView && mouseX >= x && mouseX < x + TILE_W && mouseY >= y && mouseY < y + tile.h();
		TooltipStyle.card(graphics, x, y, x + TILE_W, y + tile.h(), hovered, entry.locked());

		// heading: the icon of the page and its name
		Component name = display(entry);
		graphics.item(entry.stack(), x + 2, y + 1);
		int textX = x + 22;
		if (entry.locked()) {
			graphics.text(font, font.plainSubstrByWidth(clean(name.getString()).trim(), TILE_W - 26), textX, y + 5, TooltipStyle.DGRAY, true);
		} else {
			List<FormattedCharSequence> lines = font.split(name, TILE_W - 26);
			if (!lines.isEmpty()) {
				graphics.text(font, lines.getFirst(), textX, y + 5, TooltipStyle.WHITE, true);
			}
		}
		boolean titleMatches = !lowerQuery.isEmpty() && clean(name.getString()).toLowerCase(Locale.ROOT).contains(lowerQuery);

		ItemStack hoveredStack = ItemStack.EMPTY;
		if (hovered && mouseY < y + HEADING_H) {
			hoveredStack = entry.stack();
		}

		if (!entry.locked()) {
			int gx = x + 4;
			int gy = y + HEADING_H;
			boolean anyMatch = false;
			for (int r = 0; r < tile.rows(); r++) {
				for (int c = 0; c < 9; c++) {
					int cx = gx + c * CELL;
					int cy = gy + r * CELL;
					graphics.fill(cx, cy, cx + CELL - 1, cy + CELL - 1, 0xFF0B0014);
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
			if (tile.page() == null) {
				graphics.centeredText(font, "Open this page once to see its items", x + TILE_W / 2, gy + tile.rows() * CELL / 2 - 4, TooltipStyle.GRAY);
			}
			if (!lowerQuery.isEmpty() && !anyMatch && !titleMatches) {
				graphics.fill(x + 1, y + 1, x + TILE_W - 1, y + HEADING_H - 1, 0x80000000);
			}
		}

		// a click anywhere on the tile (that is on screen) opens the page
		Slot slot = entry.slot();
		int hy1 = Math.max(y, viewY1);
		int hy2 = Math.min(y + tile.h(), viewY2);
		if (hy1 < hy2) {
			HITS.add(new Hit(x, hy1, x + TILE_W, hy2, button -> click(container, slot, button)));
		}
		return hoveredStack;
	}

	/** The name as shown: Hypixel puts the number of the page in the stack size ("Ender Chest Page" x3 -> "... Page 3"). */
	private static Component display(Entry entry) {
		Component name = entry.stack().getHoverName();
		int count = entry.stack().getCount();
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

	/** Left or right click. Always consumed so the normal menu logic never runs. */
	public static boolean click(double mouseX, double mouseY, int button) {
		if (currentScreen != null) {
			currentScreen.setFocused(null); // the search box takes the focus again if it was the thing that was hit
		}
		if (button == 0 || button == 1) {
			for (int i = HITS.size() - 1; i >= 0; i--) {
				if (HITS.get(i).contains(mouseX, mouseY)) {
					HITS.get(i).action().accept(button);
					break;
				}
			}
		}
		return true;
	}

	public static boolean scroll(double mouseX, double mouseY, double amount) {
		scrollY = Math.max(0, Math.min(maxScroll, scrollY - amount * 24));
		return true;
	}

	/** A key while the overview is open: goes to the search box once it is clicked. Returns true if the key was used. */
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
