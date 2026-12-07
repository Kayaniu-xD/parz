package net.parz.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * The dark open-book design that /pz and the custom /pets menu share: cover, two pages with a shadow
 * at the spine, page stack, ornaments, ribbon, page titles, dividers and plates.
 */
public final class BookStyle {
	// ---- colors (ARGB) ----------------------------------------------------------------
	public static final int COVER = 0xFF0C0412;
	public static final int COVER_EDGE = 0xFF361551;
	public static final int COVER_TRIM = 0xFF1D0B2B;
	public static final int PAGE_OUTER = 0xFF311349;
	public static final int PAGE_INNER = 0xFF1D0B2B;
	public static final int PAGE_EDGE = 0xFF481C6C;
	public static final int PAGE_STACK_A = 0xFF3E185D;
	public static final int PAGE_STACK_B = 0xFF240E36;
	public static final int ORNAMENT = 0xFF5A2487;
	public static final int RIBBON = 0xFF8A1F2D;
	public static final int RIBBON_DARK = 0xFF5E1520;

	public static final int PLATE = 0xFF35154F;
	public static final int PLATE_HOVER = 0xFF401960;
	public static final int PLATE_SELECTED = 0xFF4A1D6F;
	public static final int PLATE_BORDER = 0xFF13071C;
	public static final int PLATE_HIGHLIGHT = 0xFF512079;

	public static final int TEXT = 0xFFE4E4EA;
	public static final int TEXT_DIM = 0xFF8E8F99;
	public static final int TEXT_TITLE = 0xFFFFAA00;
	public static final int ACCENT = 0xFF55FFFF;
	public static final int DIVIDER = 0xFF4D1E73;
	public static final int GREEN = 0xFF55FF55;

	private BookStyle() {
	}

	/** Where the book is: outer rectangle, the two pages (pgX1..pgX2 / pgY1..pgY2) and the spine position. */
	public record Frame(int px, int py, int pw, int ph, int pgX1, int pgY1, int pgX2, int pgY2, int mid) {
		/** A book centered on the screen, at most maxW x maxH, with sideMargin free on both sides. */
		public static Frame centered(int screenW, int screenH, int maxW, int maxH, int sideMargin) {
			int pw = Math.min(maxW, screenW - 2 * sideMargin);
			int ph = Math.min(maxH, screenH - 24);
			int px = (screenW - pw) / 2;
			int py = (screenH - ph) / 2 - 2;
			return new Frame(px, py, pw, ph, px + 7, py + 7, px + pw - 7, py + ph - 9, px + pw / 2);
		}

		public int leftX1() {
			return pgX1 + 12;
		}

		public int leftX2() {
			return mid - 16;
		}

		public int rightX1() {
			return mid + 16;
		}

		public int rightX2() {
			return pgX2 - 14;
		}
	}

	/** The book in the look of the website: one tooltip panel (purple gradient border), the two pages, a thin spine. */
	public static void drawBook(GuiGraphicsExtractor graphics, Frame f) {
		int px = f.px(), py = f.py(), pw = f.pw(), ph = f.ph();
		int pgX1 = f.pgX1(), pgY1 = f.pgY1(), pgX2 = f.pgX2(), pgY2 = f.pgY2(), mid = f.mid();
		TooltipStyle.panel(graphics, px, py, px + pw, py + ph);
		// the spine: a gradient line between the pages
		graphics.fillGradient(mid - 1, pgY1, mid + 1, pgY2, TooltipStyle.BORDER_A, TooltipStyle.BORDER_B);
	}

	/** The website look has no ribbon any more (kept so the screens do not have to change). */
	public static void drawRibbon(GuiGraphicsExtractor graphics, Frame f) {
	}

	// ---- text, dividers, plates --------------------------------------------------------

	public static void pageTitle(GuiGraphicsExtractor graphics, Font font, String title, int x1, int x2, int y) {
		graphics.text(font, title, (x1 + x2 - font.width(title)) / 2, y, TEXT_TITLE, true);
		titleDivider(graphics, x1, x2, y);
	}

	/** Title as a styled component (keeps its colors, e.g. a pet name in its rarity color). */
	public static void pageTitle(GuiGraphicsExtractor graphics, Font font, Component title, int x1, int x2, int y) {
		graphics.text(font, title, (x1 + x2 - font.width(title)) / 2, y, TEXT_TITLE, true);
		titleDivider(graphics, x1, x2, y);
	}

	private static void titleDivider(GuiGraphicsExtractor graphics, int x1, int x2, int y) {
		int ly = y + 13;
		int cx = (x1 + x2) / 2;
		// fading divider line with a small diamond in the middle
		int step = Math.max(1, (x2 - x1) / 48); // wide steps: every fill is one more thing to draw each frame
		for (int x = x1; x < x2; x += step) {
			float distance = Math.abs(x + step / 2 - cx) / (float) Math.max(1, (x2 - x1) / 2);
			int alpha = (int) (0xFF * Math.max(0f, 1f - distance * 0.85f));
			graphics.fill(x, ly, Math.min(x + step, x2), ly + 1, (alpha << 24) | (DIVIDER & 0xFFFFFF));
		}
		graphics.fill(cx - 1, ly - 2, cx + 2, ly + 3, PAGE_INNER);
		gem(graphics, cx, ly, ACCENT);
	}

	public static void footerDivider(GuiGraphicsExtractor graphics, int x1, int x2, int y) {
		int cx = (x1 + x2) / 2;
		int step = Math.max(1, (x2 - x1) / 48);
		for (int x = x1; x < x2; x += step) {
			float distance = Math.abs(x + step / 2 - cx) / (float) Math.max(1, (x2 - x1) / 2);
			int alpha = (int) (0xB0 * Math.max(0f, 1f - distance));
			graphics.fill(x, y, Math.min(x + step, x2), y + 1, (alpha << 24) | (DIVIDER & 0xFFFFFF));
		}
	}

	/** A small diamond, 5px wide, centered on (cx, cy). */
	public static void gem(GuiGraphicsExtractor graphics, int cx, int cy, int color) {
		graphics.fill(cx - 1, cy - 2, cx + 2, cy + 3, color);
		graphics.fill(cx - 2, cy - 1, cx + 3, cy + 2, color);
		graphics.fill(cx, cy - 1, cx + 1, cy, 0x66FFFFFF);
	}

	/** A button / list plate like the category rows of /pz. */
	public static void plate(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, boolean selected, boolean hovered, boolean enabled) {
		int bg = !enabled ? TooltipStyle.CARD_LOCKED : selected ? 0xFF3A1A6A : hovered ? TooltipStyle.CARD_HOVER : TooltipStyle.CARD;
		graphics.fill(x1, y1, x2, y2, bg);
		graphics.outline(x1, y1, x2 - x1, y2 - y1, enabled && (selected || hovered) ? TooltipStyle.BORDER_A : TooltipStyle.BORDER_B);
	}

	public static void gradientH(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, int from, int to) {
		int width = x2 - x1;
		if (width <= 0) {
			return;
		}
		int step = Math.max(2, width / 48);
		for (int x = 0; x < width; x += step) {
			float t = x / (float) width;
			graphics.fill(x1 + x, y1, Math.min(x1 + x + step, x2), y2, lerpColor(from, to, t));
		}
	}

	public static void drawScrollbar(GuiGraphicsExtractor graphics, int x, int top, int bottom, int viewHeight, double scroll, int maxScroll) {
		if (maxScroll <= 0) {
			return;
		}
		int trackHeight = bottom - top;
		int thumbHeight = Math.max(12, trackHeight * viewHeight / (viewHeight + maxScroll));
		int thumbY = top + (int) ((trackHeight - thumbHeight) * (scroll / maxScroll));
		graphics.fill(x, top, x + 2, bottom, 0xFF15081F);
		graphics.fill(x, thumbY, x + 2, thumbY + thumbHeight, 0xFF7A4AD0);
	}

	public static int lerpColor(int from, int to, float t) {
		int a = (int) (((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
		int r = (int) (((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
		int g = (int) (((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
		int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}
}
