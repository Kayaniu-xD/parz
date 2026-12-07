package net.parz.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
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
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The /storage menu (Ender Chest pages and Backpacks) in the design of the Parz website: dark purple tooltip panel
 * with a purple gradient border. Like the pets book it does not open a new screen: the real SkyBlock menu stays open
 * and is only drawn differently, every click is sent to the server as a normal click on the slot of the real menu.
 * The pages themselves (the chests with the items inside) are not touched, only this overview.
 */
public final class StorageView {
	private static final Pattern TITLE = Pattern.compile("^Storage$");
	private static final Pattern FORMATTING = Pattern.compile("§.");

	private enum Kind { ENDER, BACKPACK, CONTROL }

	private record Entry(Slot slot, ItemStack stack, Kind kind, boolean locked) {
	}

	/** action(button) is called with the mouse button (0 left, 1 right). */
	private record Hit(int x1, int y1, int x2, int y2, java.util.function.IntConsumer action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	private static final List<Hit> HITS = new ArrayList<>();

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
		int lineY = top + h - 94 - 3;
		TooltipStyle.rule(graphics, left, left + 176, lineY);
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

	// ======================================================================================
	// Rendering
	// ======================================================================================

	public static void render(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
		Font font = Minecraft.getInstance().font;
		HITS.clear();

		List<Entry> ender = new ArrayList<>();
		List<Entry> backpacks = new ArrayList<>();
		List<Entry> controls = new ArrayList<>();
		for (Entry entry : entries(container)) {
			(entry.kind() == Kind.ENDER ? ender : entry.kind() == Kind.BACKPACK ? backpacks : controls).add(entry);
		}

		// ---- layout -----------------------------------------------------------------------
		int pad = 10;
		int gap = 12;
		// the cards are as wide as their longest name needs (the left column for the pages, the right two for the backpacks)
		int leftW = 90;
		for (Entry entry : ender) {
			leftW = Math.max(leftW, 22 + font.width(display(entry)) + 10);
		}
		int rightW = 90;
		for (Entry entry : backpacks) {
			rightW = Math.max(rightW, 22 + font.width(display(entry)) + 10);
		}
		int avail = screen.width - 20 - 2 * pad - gap - 4;
		if (leftW + 2 * rightW > avail) {
			float scale = avail / (float) (leftW + 2 * rightW);
			leftW = Math.max(60, (int) (leftW * scale));
			rightW = Math.max(60, (int) (rightW * scale));
		}
		int rows = Math.max(1, Math.max(ender.size(), (backpacks.size() + 1) / 2));
		int titleH = 24;
		int headerH = 16;
		int footerH = controls.isEmpty() ? 0 : 28;
		int rowH = Math.max(17, Math.min(21, (screen.height - 20 - 2 * pad - titleH - headerH - footerH) / rows));
		int panelW = 2 * pad + gap + leftW + 2 * rightW + 4;
		int panelH = 2 * pad + titleH + headerH + rows * rowH + footerH;
		int px = (screen.width - panelW) / 2;
		int py = Math.max(4, (screen.height - panelH) / 2);

		graphics.fill(0, 0, screen.width, screen.height, 0xA0000000);
		TooltipStyle.panel(graphics, px, py, px + panelW, py + panelH);

		// ---- title ------------------------------------------------------------------------
		int innerX1 = px + pad;
		int innerX2 = px + panelW - pad;
		graphics.centeredText(font, "Storage", px + panelW / 2, py + pad + 2, TooltipStyle.GOLD);
		TooltipStyle.rule(graphics, innerX1, innerX2, py + pad + titleH - 6);

		// ---- the two columns ----------------------------------------------------------------
		int top = py + pad + titleH;
		int leftX = innerX1;
		int rightX = leftX + leftW + gap;
		drawHeader(graphics, font, "Ender Chest", TooltipStyle.LPURPLE, count(ender), ender.size(), leftX, leftX + leftW, top);
		drawHeader(graphics, font, "Backpacks", TooltipStyle.AQUA, count(backpacks), backpacks.size(), rightX, rightX + 2 * rightW + 4, top);
		// the thin line between the columns
		graphics.fill(rightX - gap / 2, top, rightX - gap / 2 + 1, top + headerH + rows * rowH, 0xFF28007F);

		ItemStack hoveredStack = ItemStack.EMPTY;
		int listTop = top + headerH;
		for (int i = 0; i < ender.size(); i++) {
			Entry entry = ender.get(i);
			int y = listTop + i * rowH;
			if (drawCard(graphics, font, container, entry, leftX, y, leftX + leftW, y + rowH - 2, mouseX, mouseY)) {
				hoveredStack = entry.stack();
			}
		}
		for (int i = 0; i < backpacks.size(); i++) {
			Entry entry = backpacks.get(i);
			int column = i / rows;     // the first column holds the first backpacks
			int y = listTop + (i % rows) * rowH;
			int x = rightX + column * (rightW + 4);
			if (drawCard(graphics, font, container, entry, x, y, x + rightW, y + rowH - 2, mouseX, mouseY)) {
				hoveredStack = entry.stack();
			}
		}

		// ---- buttons of the menu (Go Back, Close, ...) ------------------------------------------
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

		if (!hoveredStack.isEmpty()) {
			graphics.setTooltipForNextFrame(font, hoveredStack, mouseX, mouseY);
		}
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

	private static int count(List<Entry> entries) {
		int open = 0;
		for (Entry entry : entries) {
			if (!entry.locked()) {
				open++;
			}
		}
		return open;
	}

	private static void drawHeader(GuiGraphicsExtractor graphics, Font font, String text, int color, int open, int total,
								   int x1, int x2, int y) {
		graphics.text(font, text, x1, y + 2, color, true);
		String counter = open + "/" + total;
		graphics.text(font, counter, x2 - font.width(counter), y + 2, TooltipStyle.GRAY, true);
		TooltipStyle.rule(graphics, x1, x2, y + 13);
	}

	/** Draws one page or backpack. Returns true if the mouse is on it. */
	private static boolean drawCard(GuiGraphicsExtractor graphics, Font font, AbstractContainerScreen<?> container, Entry entry,
									int x1, int y1, int x2, int y2, int mouseX, int mouseY) {
		boolean hovered = mouseX >= x1 && mouseX < x2 && mouseY >= y1 && mouseY < y2;
		TooltipStyle.card(graphics, x1, y1, x2, y2, hovered, entry.locked());
		graphics.item(entry.stack(), x1 + 2, y1 + (y2 - y1 - 16) / 2);

		int textY = y1 + (y2 - y1 - font.lineHeight) / 2 + 1;
		int textX = x1 + 22;
		// a name that is still too long for the card is cut, never drawn over the next one
		List<FormattedCharSequence> lines = font.split(display(entry), Math.max(10, x2 - 4 - textX));
		if (!lines.isEmpty()) {
			if (entry.locked()) {
				graphics.text(font, font.plainSubstrByWidth(clean(display(entry).getString()).trim(), Math.max(10, x2 - 4 - textX)), textX, textY, TooltipStyle.DGRAY, true);
			} else {
				graphics.text(font, lines.getFirst(), textX, textY, TooltipStyle.WHITE, true);
			}
		}
		Slot slot = entry.slot();
		HITS.add(new Hit(x1, y1, x2, y2, button -> click(container, slot, button)));
		return hovered;
	}

	// ======================================================================================
	// Input
	// ======================================================================================

	/** Left or right click on a page / backpack / button. Always consumed so the normal menu logic never runs. */
	public static boolean click(double mouseX, double mouseY, int button) {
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
