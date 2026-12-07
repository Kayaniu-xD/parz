package net.parz.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The look of the Parz website, drawn in the game: dark purple panels like a Minecraft tooltip, a purple gradient
 * pixel border with a black ring around it, and the Minecraft colour codes for text.
 */
public final class TooltipStyle {
	/** --tip-bg of the website (rgba(16,0,16,.94)). */
	public static final int BG = 0xF0100010;
	/** Slightly lighter background for cards inside a panel. */
	public static final int CARD = 0xFF1C0A2C;
	public static final int CARD_HOVER = 0xFF2C1050;
	public static final int CARD_LOCKED = 0xFF140A1C;
	/** --tip-border-a / --tip-border-b of the website. */
	public static final int BORDER_A = 0xFF5000FF;
	public static final int BORDER_B = 0xFF28007F;
	public static final int RING = 0xFF100010;

	// Minecraft colour codes
	public static final int WHITE = 0xFFFFFFFF;
	public static final int GOLD = 0xFFFFAA00;
	public static final int YELLOW = 0xFFFFFF55;
	public static final int GREEN = 0xFF55FF55;
	public static final int AQUA = 0xFF55FFFF;
	public static final int RED = 0xFFFF5555;
	public static final int PINK = 0xFFFF55FF;
	public static final int LPURPLE = 0xFFC77DFF;
	public static final int BLUE = 0xFF5555FF;
	public static final int GRAY = 0xFFAAAAAA;
	public static final int DGRAY = 0xFF555555;

	private TooltipStyle() {
	}

	/** A tooltip panel: black ring, 2 px purple gradient border, dark purple fill, a drop shadow like the website. */
	public static void panel(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2) {
		graphics.fill(x1 + 3, y1 + 3, x2 + 3, y2 + 3, 0x50000000);   // offset shadow
		graphics.fill(x1, y1, x2, y2, RING);
		graphics.fill(x1 + 1, y1 + 1, x2 - 1, y2 - 1, BORDER_A);
		verticalGradient(graphics, x1 + 1, y1 + 1, x2 - 1, y2 - 1, BORDER_A, BORDER_B);
		graphics.fill(x1 + 3, y1 + 3, x2 - 3, y2 - 3, BG);
	}

	/** A card inside a panel: flat fill, the purple border shows when the mouse is on it. */
	public static void card(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, boolean hovered, boolean locked) {
		graphics.fill(x1, y1, x2, y2, locked ? CARD_LOCKED : hovered ? CARD_HOVER : CARD);
		if (hovered && !locked) {
			graphics.outline(x1, y1, x2 - x1, y2 - y1, BORDER_A);
		} else {
			graphics.outline(x1, y1, x2 - x1, y2 - y1, locked ? 0xFF2A1438 : BORDER_B);
		}
	}

	/** A heading with the purple gradient line under it. */
	public static void rule(GuiGraphicsExtractor graphics, int x1, int x2, int y) {
		// a few wide steps: every fill is one more thing to draw each frame
		int width = Math.max(1, x2 - x1);
		int step = Math.max(2, width / 24);
		for (int x = x1; x < x2; x += step) {
			float t = (x - x1) / (float) width;
			graphics.fill(x, y, Math.min(x + step, x2), y + 1, BookStyle.lerpColor(BORDER_A, BORDER_B, t));
		}
	}

	private static void verticalGradient(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, int from, int to) {
		graphics.fillGradient(x1, y1, x2, y2, from, to); // one draw instead of one per two pixels
	}
}
