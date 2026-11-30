package net.parz.pv;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The look of the profile viewer, after the contest trackers of the game's overlays: a see-through black box with
 * rounded corners, orange headings, white labels and bright values, in small cards.
 */
final class PvStyle {
	/** The window itself. */
	static final int PANEL = 0xDC000000;
	/** A card or button on it. */
	static final int CARD = 0x17FFFFFF;
	/** An empty slot, the track of a bar. */
	static final int SLOT = 0x22FFFFFF;
	static final int HOVER = 0x38FFFFFF;
	/** What is chosen (a tab, a storage). */
	static final int PICKED = 0x50FFAA00;
	/** What is finished, or the better one of two. */
	static final int DONE = 0x4044DD55;
	static final int TEXT = 0xFFFFFFFF;
	static final int DIM = 0xFFA8A8A8;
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

	/** A filled box with rounded corners (small ones less round, lines stay as they are). */
	static void box(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int color) {
		int side = Math.min(x2 - x1, y2 - y1);
		int radius = side >= 150 ? 6 : side >= 20 ? 4 : side >= 14 ? 3 : side >= 8 ? 2 : 0;
		if (radius == 0) {
			g.fill(x1, y1, x2, y2, color);
			return;
		}
		// row by row, so nothing is painted twice (the colors are see-through)
		for (int row = 0; row < radius; row++) {
			double up = radius - row - 0.5;
			int in = (int) Math.round(radius - Math.sqrt(radius * radius - up * up));
			g.fill(x1 + in, y1 + row, x2 - in, y1 + row + 1, color);
			g.fill(x1 + in, y2 - row - 1, x2 - in, y2 - row, color);
		}
		g.fill(x1, y1 + radius, x2, y2 - radius, color);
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
