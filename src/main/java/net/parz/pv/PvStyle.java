package net.parz.pv;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The look of the profile viewer, the same as the other menus of Parz and the website: a dark purple tooltip panel with a
 * purple gradient border, purple cards with a pixel border, gold headings, white labels and bright values.
 */
final class PvStyle {
	/** The window itself. */
	static final int PANEL = 0xF0100010;
	/** A card or button on it. */
	static final int CARD = 0xFF1C0A2C;
	/** An empty slot, the track of a bar. */
	static final int SLOT = 0xFF0B0014;
	static final int HOVER = 0xFF2C1050;
	/** What is chosen (a tab, a storage). */
	static final int PICKED = 0xFF3A1A6A;
	/** What is finished, or the better one of two. */
	static final int DONE = 0x4044DD55;
	static final int TEXT = 0xFFFFFFFF;
	static final int DIM = 0xFFAAAAAA;
	/** Headings; the game's gold. */
	static final int GOLD = 0xFFFFAA00;
	static final int GREEN = 0xFF55FF55;
	static final int AQUA = 0xFF55FFFF;
	static final int RED = 0xFFFF5555;

	/** The height of one "Label: value" line of a widget. */
	static final int LINE = 12;

	/** One line of a widget; the hint is shown when the mouse is over it (null: none). */
	record Line(String label, String value, int color, String hint) {
	}

	private PvStyle() {
	}

	/** A filled box with square pixel corners; cards, buttons and slots get a purple pixel border like on the website. */
	static void box(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int color) {
		g.fill(x1, y1, x2, y2, color);
		if (y2 - y1 >= 8 && x2 - x1 >= 8) {
			if (color == HOVER || color == PICKED) {
				g.outline(x1, y1, x2 - x1, y2 - y1, 0xFF5000FF);
			} else if (color == CARD || color == SLOT) {
				g.outline(x1, y1, x2 - x1, y2 - y1, 0xFF28007F);
			}
		}
	}

	/** How high a widget with this many lines is. */
	static int widgetHeight(int lines) {
		return 18 + lines * LINE + 4;
	}

	/** A card with a heading and "Label: value" lines, like a contest tracker; returns its height. */
	static int widget(PvScreen screen, GuiGraphicsExtractor g, int x, int y, int width, String title, List<Line> lines) {
		int height = widgetHeight(lines.size());
		box(g, x, y, x + width, y + height, CARD);
		screen.text(g, screen.fit(title, width - 12), x + 6, y + 5, GOLD);
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			int at = y + 18 + i * LINE;
			String label = line.label() + ":";
			String value = screen.fit(line.value(), Math.max(20, width - 18 - screen.font().width(label)));
			screen.text(g, screen.fit(label, width - 12 - screen.font().width(value)), x + 6, at, TEXT);
			screen.right(g, value, x + width - 6, at, line.color());
			if (line.hint() != null && screen.hovered(x, at - 2, width, LINE)) {
				screen.tooltip = List.of(Component.literal(line.hint()));
			}
		}
		return height;
	}
}
