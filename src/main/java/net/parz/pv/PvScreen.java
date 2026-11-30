package net.parz.pv;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.parz.armor.ArmorLook;
import net.parz.armor.SkinList;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;

/**
 * The profile viewer of /pz pv: the main tabs of skyprizm.com (Overview, Profile Analysis, Skills, Inventory, Pets,
 * Slayers, Dungeons) as a window in the game, filled with the data of that website.
 */
public final class PvScreen extends Screen {
	/** What a Minecraft name looks like. */
	public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

	private static final int PANEL = 0xF0252B3B;
	private static final int PANEL_EDGE = 0xFF5C6580;
	static final int BOX = 0xFF3A4157;
	static final int SLOT = 0xFF11141C;
	static final int HOVER = 0xFF5A6280;
	static final int TEXT = 0xFFFFFFFF;
	static final int DIM = 0xFFA6ADC4;
	static final int GOLD = 0xFFFFD24A;
	private static final int GREEN = 0xFF4CD08A;
	private static final int RED = 0xFFFF7070;
	private static final int PURPLE = 0xFF8E7CF0;

	/** The tabs, in rows of {@link #TABS_PER_ROW}. */
	private static final String[] TABS = {"Overview", "Analysis", "Skills", "Inventory", "Pets", "Slayers", "Dungeons",
			"Combat", "Mining", "Foraging", "Talismans", "Attributes", "Compare", "Upgrades"};
	private static final int TABS_PER_ROW = 7;
	private static final int SKILLS = 2;
	private static final int INVENTORY = 3;
	private static final int PETS = 4;
	private static final int SLAYERS = 5;
	private static final int DUNGEONS = 6;
	private static final int COMBAT = 7;
	private static final int MINING = 8;
	private static final int FORAGING = 9;
	private static final int ACCESSORIES = 10;
	private static final int ATTRIBUTES = 11;
	private static final int COMPARE = 12;
	private static final int UPGRADES = 13;
	private static final int CELL = 18;
	private static final int MAX_FOUND = 270;
	/** The part of the game window the menu takes, in width and in height. */
	private static final double SHARE = 0.6;
	/** The smallest and largest size of the menu, in its own units. */
	private static final int MIN_W = 384;
	private static final int MIN_H = 216;
	private static final int MAX_W = 640;
	private static final int MAX_H = 390;

	private record Area(int x, int y, int w, int h, Runnable action) {
	}

	private record Found(PvDetails.Item item, String where) {
	}

	private record Pet(PvDetails.Pet pet, String rarity, PvPets.Level level, String head) {
	}

	private final String player;
	/** The profile that was chosen, or null for the one SkyPrizm shows first. */
	private final String profile;
	private int tab;

	PvSummary summary;
	PvDetails details;
	private PvAnalysis.Reference reference;
	private PvAnalysis.Result analysis;
	/** The garden, museum and lists of the analysis; asked for when the analysis is opened. */
	private PvExtras extras;
	private boolean askedExtras = false;
	private boolean analysisFailed = false;
	/** The area of the analysis that is shown in full, or null for the overview. */
	private String area;
	private String problem;
	private boolean asked = false;

	private EditBox search;
	private EditBox itemSearch;
	private PlayerSkinWidget skin;
	private double scroll = 0;
	private int contentHeight = 0;
	private int storage = 0;
	private int page = 0;

	private final Map<PvDetails.Item, ItemStack> stacks = new IdentityHashMap<>();
	private final Map<String, ItemStack> heads = new HashMap<>();
	private final List<Area> areas = new ArrayList<>();
	private List<Pet> pets;
	private String foundFor;
	private List<Found> found = List.of();

	/** How much the window is enlarged compared to the other menus of the game. */
	private float zoom = 1;
	private int px;
	private int py;
	private int w;
	private int h;
	/** The part that shows the tab and scrolls. */
	int cx;
	int cy;
	int cw;
	int ch;
	private final PvPages pages = new PvPages(this);
	private final PvCompare compare = new PvCompare(this);
	private final PvUpgradePage upgrades = new PvUpgradePage(this);
	/** The box of the Compare tab. */
	private EditBox other;

	private int mouseX;
	private int mouseY;
	List<Component> tooltip;
	private ItemStack tooltipItem;

	public PvScreen(String player) {
		this(player, null, 0);
	}

	private PvScreen(String player, String profile, int tab) {
		super(Component.literal("Parz Profile Viewer"));
		this.player = player;
		this.profile = profile;
		this.tab = tab;
	}

	@Override
	protected void init() {
		// the menu takes the same share of the game window whatever its size and the GUI scale are. It counts in its
		// own units, each a whole number of pixels (so the text stays sharp): the larger the window, the larger they
		// are. A very small window leaves less room around the menu, so that everything still fits into it
		var window = Minecraft.getInstance().getWindow();
		double gui = window.getGuiScale();
		// (a window that misses the next size by little, like a maximised one with its title bar, still gets it)
		int fits = (int) Math.floor(SHARE * Math.min(window.getWidth() / (double) MIN_W, window.getHeight() / (double) MIN_H) + 0.2);
		int pixels = Math.max(fits, (int) Math.min(2, gui));
		zoom = (float) (pixels / gui);
		int wide = (int) (this.width / zoom);
		int high = (int) (this.height / zoom);
		w = Math.min(Math.max((int) Math.round(wide * SHARE), MIN_W), wide - 8);
		h = Math.min(Math.max((int) Math.round(high * SHARE), MIN_H), high - 8);
		w = Math.min(w, MAX_W);
		h = Math.min(h, MAX_H);
		px = (wide - w) / 2;
		py = (high - h) / 2;
		cx = px + 8;
		cy = py + 66;
		cw = w - 22;
		ch = h - 66 - 15;

		String typed = search == null ? "" : search.getValue();
		search = new EditBox(this.font, px + w - 118, py + 7, 110, 16, Component.literal("Player"));
		search.setMaxLength(16);
		search.setValue(typed);
		addRenderableWidget(search);
		String itemText = itemSearch == null ? "" : itemSearch.getValue();
		itemSearch = new EditBox(this.font, cx, cy, cw, 15, Component.literal("Search items"));
		itemSearch.setMaxLength(40);
		itemSearch.setValue(itemText);
		itemSearch.setResponder(text -> scroll = 0);
		addRenderableWidget(itemSearch);
		String otherText = other == null ? compare.name() : other.getValue();
		other = new EditBox(this.font, cx, cy, cw, 15, Component.literal("Compare with"));
		other.setMaxLength(16);
		other.setValue(otherText);
		addRenderableWidget(other);
		skin = null;
		if (!asked) {
			asked = true;
			load();
		}
	}

	private void load() {
		Minecraft client = Minecraft.getInstance();
		PvApi.reference().whenComplete((answer, error) -> client.execute(() ->
				reference = error == null ? answer : PvAnalysis.Reference.FALLBACK));
		PvApi.summary(player, profile)
				.thenCompose(answer -> {
					client.execute(() -> summary = answer);
					return PvApi.details(player, answer.profileId());
				})
				.whenComplete((answer, error) -> client.execute(() -> {
					if (error == null) {
						details = answer;
						PvItems.prepare(answer);
					} else {
						problem = textOf(error);
					}
				}));
	}

	static String textOf(Throwable error) {
		for (Throwable cause = error; cause != null; cause = cause.getCause()) {
			if (cause instanceof PvApi.Problem) {
				return cause.getMessage();
			}
		}
		Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
		net.parz.Debug.error("profile viewer", cause);
		return "Something went wrong: " + cause.getClass().getSimpleName();
	}

	// ---- drawing -------------------------------------------------------------------------------

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int screenX, int screenY, float delta) {
		int mouseX = (int) (screenX / zoom);
		int mouseY = (int) (screenY / zoom);
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		// the bottom line is only needed while the second part of the profile is still on its way
		ch = h - 66 - (summary != null && details == null ? 15 : 6);
		g.pose().pushMatrix();
		g.pose().scale(zoom, zoom);
		areas.clear();
		tooltip = null;
		tooltipItem = null;
		g.fill(px, py, px + w, py + h, PANEL);
		g.outline(px, py, w, h, PANEL_EDGE);
		header(g);
		tabs(g);

		boolean items = tab == INVENTORY && details != null;
		itemSearch.visible = items;
		other.visible = tab == COMPARE && summary != null;
		if (summary == null) {
			String text = problem != null ? problem : "Loading " + player + " ...";
			g.centeredText(font, fit(text, w - 20), px + w / 2, py + h / 2, problem != null ? RED : TEXT);
		} else {
			int top = items || tab == COMPARE ? cy + 20 : cy;
			int height = cy + ch - top;
			scroll = Math.max(0, Math.min(scroll, Math.max(0, contentHeight - height)));
			int y = top - (int) scroll;
			g.enableScissor(cx, top, px + w - 4, top + height);
			contentHeight = switch (tab) {
				case 0 -> overview(g, y);
				case 1 -> analysis(g, y, top);
				case SKILLS -> skills(g, y);
				case INVENTORY -> inventory(g, y, top);
				case PETS -> pets(g, y, top);
				case SLAYERS -> slayers(g, y);
				case DUNGEONS -> dungeons(g, y);
				case COMBAT -> pages.combat(g, y, top);
				case MINING -> pages.mining(g, y, top);
				case FORAGING -> pages.foraging(g, y, top);
				case ACCESSORIES -> pages.accessories(g, y, top);
				case ATTRIBUTES -> pages.attributes(g, y, top);
				case COMPARE -> compare.draw(g, y, top);
				default -> upgrades.draw(g, y, top);
			};
			g.disableScissor();
			if (contentHeight > height) {
				int bar = Math.max(12, height * height / contentHeight);
				int at = top + (int) ((height - bar) * (scroll / (contentHeight - height)));
				g.fill(px + w - 9, top, px + w - 5, top + height, SLOT);
				g.fill(px + w - 9, at, px + w - 5, at + bar, 0xFF7C86A6);
			}
		}
		skinModel(g);
		super.extractRenderState(g, mouseX, mouseY, delta);
		if (search.getValue().isEmpty() && !search.isFocused()) {
			g.text(font, "Search player", search.getX() + 4, search.getY() + 4, 0xFF8B8B8B, false);
		}
		if (itemSearch.visible && itemSearch.getValue().isEmpty() && !itemSearch.isFocused()) {
			g.text(font, "Search items across all storage", itemSearch.getX() + 4, itemSearch.getY() + 4, 0xFF8B8B8B, false);
		}
		if (other.visible && other.getValue().isEmpty() && !other.isFocused()) {
			g.text(font, "Compare with: type a name and press Enter", other.getX() + 4, other.getY() + 4, 0xFF8B8B8B, false);
		}

		if (summary != null && details == null) {
			String text = problem != null ? problem : "Loading items, pets and floors ...";
			right(g, fit(text, w - 130), px + w - 8, py + h - 11, problem != null ? RED : DIM);
		}

		g.pose().popMatrix();
		if (skin != null && skin.visible) {
			skin.extractRenderState(g, screenX, screenY, delta);
		}

		// tooltips stay at the size and place of the game's
		if (tooltipItem != null) {
			List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(Minecraft.getInstance(), tooltipItem));
			if (tooltip != null) {
				lines.addAll(tooltip);
			}
			g.setTooltipForNextFrame(font, lines, tooltipItem.getTooltipImage(), screenX, screenY, tooltipItem.get(DataComponents.TOOLTIP_STYLE));
		} else if (tooltip != null) {
			g.setTooltipForNextFrame(font, tooltip, java.util.Optional.empty(), screenX, screenY);
		}
	}

	private void header(GuiGraphicsExtractor g) {
		String name = summary == null ? player : summary.name();
		int x = px + 8;
		if (details != null && !details.rank().isEmpty()) {
			String rank = "[" + details.rank() + "] ";
			g.text(font, rank, x, py + 7, details.rankColor(), true);
			x += font.width(rank);
		}
		g.text(font, name, x, py + 7, TEXT, true);
		if (summary != null) {
			boolean several = details != null && details.profiles().size() > 1;
			String label = "Profile: " + profileName() + (several ? "  (switch)" : "");
			boolean hover = several && inside(px + 8, py + 17, font.width(label), 10);
			g.text(font, label, px + 8, py + 18, hover ? TEXT : DIM, false);
			if (several) {
				areas.add(new Area(px + 8, py + 17, font.width(label), 10, this::nextProfile));
			}
		}
	}

	/** The name of the shown profile; SkyPrizm leaves it out for profiles other than the selected one. */
	String profileName() {
		if (details != null) {
			for (PvDetails.Profile one : details.profiles()) {
				if (one.id().replace("-", "").equalsIgnoreCase(details.profileId().replace("-", ""))) {
					return one.name();
				}
			}
		}
		return summary.profileName();
	}

	private void nextProfile() {
		List<PvDetails.Profile> profiles = details.profiles();
		int at = 0;
		for (int i = 0; i < profiles.size(); i++) {
			if (profiles.get(i).id().equals(details.profileId())) {
				at = i;
			}
		}
		PvScreen next = new PvScreen(player, profiles.get((at + 1) % profiles.size()).id(), tab);
		if (!compare.name().isEmpty()) {
			// the other player stays next to the new profile
			next.compare.load(compare.name());
		}
		Minecraft.getInstance().gui.setScreen(next);
	}

	private void tabs(GuiGraphicsExtractor g) {
		int width = (w - 16) / TABS_PER_ROW;
		for (int i = 0; i < TABS.length; i++) {
			int x = px + 8 + i % TABS_PER_ROW * width;
			int y = py + 30 + i / TABS_PER_ROW * 17;
			g.fill(x, y, x + width - 2, y + 15, i == tab ? 0xFF6A7088 : inside(x, y, width - 2, 15) ? HOVER : BOX);
			g.centeredText(font, fit(TABS[i], width - 2), x + (width - 2) / 2, y + 4, TEXT);
			if (i == tab) {
				g.fill(x + 6, y + 13, x + width - 8, y + 14, TEXT);
			}
			int chosen = i;
			areas.add(new Area(x, y, width - 2, 15, () -> {
				tab = chosen;
				area = null;
				upgrades.close();
				scroll = 0;
				setFocused(null);
			}));
		}
	}

	/** The 3D model of the player on the overview (it can be turned with the mouse). */
	private void skinModel(GuiGraphicsExtractor g) {
		if (skin == null && summary != null) {
			try {
				String id = summary.uuid().replace("-", "");
				UUID uuid = new UUID(Long.parseUnsignedLong(id.substring(0, 16), 16), Long.parseUnsignedLong(id.substring(16, 32), 16));
				Minecraft client = Minecraft.getInstance();
				var lookup = client.playerSkinRenderCache().createLookup(ResolvableProfile.createUnresolved(uuid));
				// the game draws the model without the scale of the window: its place and size are in the game's units
				skin = new PlayerSkinWidget(Math.round(70 * zoom), Math.round(Math.min(140, ch - 6) * zoom),
						client.getEntityModels(), () -> lookup.get().playerSkin());
				skin.setPosition(Math.round((cx + 2) * zoom), Math.round((cy + 3) * zoom));
				addWidget(skin);
			} catch (RuntimeException e) {
				net.parz.Debug.error("profile viewer skin", e);
			}
		}
		if (skin != null) {
			skin.visible = tab == 0;
			if (tab == 0) {
				g.fill(cx, cy, cx + 74, cy + Math.min(146, ch), 0x66000000);
			}
		}
	}

	// ---- overview ------------------------------------------------------------------------------

	private int overview(GuiGraphicsExtractor g, int y) {
		int x = cx + 80;
		int width = cx + cw - x;
		List<String[]> stats = new ArrayList<>(); // label, value, tooltip (may be null)
		stats.add(new String[]{"SkyBlock Level", String.valueOf(summary.level()),
				details == null ? null : whole(details.skyblockXp()) + " SkyBlock XP"});
		stats.add(new String[]{"Net Worth", summary.networth() == null ? "-" : compact(summary.networth()) + " coins",
				summary.networth() == null ? null : whole(summary.networth()) + " coins"});
		stats.add(new String[]{"Game Stage", orDash(summary.stage()), null});
		stats.add(new String[]{"Magical Power", whole(summary.magicalPower()), null});
		stats.add(new String[]{"Catacombs", String.valueOf(details == null ? summary.catacombs() : PvLevels.dungeon(details.catacombsXp()).level()), null});
		stats.add(new String[]{"Skill Average", String.format(Locale.US, "%.2f", skillAverage()), null});
		stats.add(new String[]{"Profile", profileName() + (summary.ironman() ? " (Ironman)"
				: summary.gameMode().isEmpty() ? "" : " (" + PvPets.title(summary.gameMode()) + ")"), null});
		stats.add(new String[]{"Dungeon Secrets", details == null ? "..." : whole(details.secrets()), null});
		LocalDate created = details == null || details.firstJoin() <= 0 ? null
				: Instant.ofEpochMilli(details.firstJoin()).atZone(ZoneId.systemDefault()).toLocalDate();
		stats.add(new String[]{"Created on", created == null ? "-" : created.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)), null});
		stats.add(new String[]{"Profile Age", created == null ? "-" : age(created), null});

		int boxW = (width - 4) / 2;
		for (int i = 0; i < stats.size(); i++) {
			int bx = x + (i % 2) * (boxW + 4);
			int by = y + (i / 2) * 26;
			g.fill(bx, by, bx + boxW, by + 24, BOX);
			g.text(font, stats.get(i)[0], bx + 4, by + 3, DIM, false);
			g.text(font, fit(stats.get(i)[1], boxW - 8), bx + 4, by + 13, i == 1 ? GOLD : TEXT, false);
			if (stats.get(i)[2] != null && hovered(bx, by, boxW, 24)) {
				tooltip = List.of(Component.literal(stats.get(i)[2]));
			}
		}
		// with one line below them the boxes fit into the smallest size of the menu without scrolling
		int line = y + (stats.size() + 1) / 2 * 26 + 2;
		if (details != null) {
			for (String social : details.socials()) {
				g.text(font, fit(social, width), x, line, DIM, false);
				line += 11;
			}
		}
		return line - y;
	}

	private static String age(LocalDate since) {
		Period period = Period.between(since, LocalDate.now());
		if (period.getYears() > 0) {
			return plural(period.getYears(), "year") + ", " + plural(period.getMonths(), "month");
		}
		return period.getMonths() > 0 ? plural(period.getMonths(), "month") + ", " + plural(period.getDays(), "day")
				: plural(period.getDays(), "day");
	}

	private static String plural(int count, String word) {
		return count + " " + word + (count == 1 ? "" : "s");
	}

	// ---- profile analysis ----------------------------------------------------------------------

	/** The analysis of the profile, or null while its data is loading (it is asked for on the first call). */
	PvAnalysis.Result analysisResult() {
		if (details == null || reference == null) {
			return null;
		}
		if (!askedExtras) {
			askedExtras = true;
			later(PvApi.extras(details.profileId(), summary.uuid()), answer -> extras = answer);
		}
		if (analysis == null && extras != null && !analysisFailed) {
			try {
				analysis = PvAnalysis.analyse(summary, details, reference, extras);
			} catch (RuntimeException e) {
				net.parz.Debug.error("profile analysis", e);
				net.parz.ParzClient.LOGGER.warn("Profile analysis failed", e);
				analysisFailed = true;
			}
		}
		return analysis;
	}

	private int analysis(GuiGraphicsExtractor g, int y, int top) {
		if (details == null || reference == null) {
			return waiting(g, y);
		}
		if (analysisResult() == null) {
			g.text(font, analysisFailed ? "This profile could not be analysed." : "Loading garden, museum and collections ...",
					cx, y + 2, analysisFailed ? RED : DIM, false);
			return 14;
		}
		if (area != null) {
			for (PvAnalysis.Card card : analysis.cards()) {
				if (card.id().equals(area)) {
					return areaPage(g, y, top, card);
				}
			}
		}
		int start = y;
		int third = (cw - 8) / 3;
		// overall completion, game stage and what both are compared with
		for (int i = 0; i < 3; i++) {
			g.fill(cx + i * (third + 4), y, cx + i * (third + 4) + third, y + 38, BOX);
		}
		g.text(font, fit("Overall Completion", third - 8), cx + 4, y + 3, DIM, false);
		g.text(font, percent(analysis.overall()), cx + 4, y + 15, TEXT, false);
		bar(g, cx + 4, y + 30, third - 8, analysis.overall(), PURPLE);
		int middle = cx + third + 4;
		g.text(font, "Game Stage", middle + 4, y + 3, DIM, false);
		g.text(font, fit(analysis.stage(), third - 8), middle + 4, y + 15, GOLD, false);
		g.text(font, fit(String.format(Locale.US, "%.1f%% of reference", analysis.overall() * 100), third - 8), middle + 4, y + 27, DIM, false);
		int last = cx + 2 * (third + 4);
		g.text(font, "Reference", last + 4, y + 3, DIM, false);
		g.text(font, fit("Max Level: " + whole(analysis.reference().skyblockLevel()), third - 8), last + 4, y + 15, TEXT, false);
		g.text(font, fit("Max Acc. Power: " + whole(analysis.reference().magicalPower()), third - 8), last + 4, y + 27, TEXT, false);
		if (hovered(last, y, third, 38)) {
			tooltip = List.of(Component.literal("The best players known:"),
					Component.literal("SkyBlock level " + whole(analysis.reference().skyblockLevel())),
					Component.literal("Accessory power " + whole(analysis.reference().magicalPower())));
		}
		y += 44;

		int boxW = (cw - 8) / 3;
		List<PvAnalysis.Card> cards = analysis.cards();
		for (int i = 0; i < cards.size(); i++) {
			card(g, cards.get(i), cx + (i % 3) * (boxW + 4), y + (i / 3) * 27, boxW, top);
		}
		y += (cards.size() + 2) / 3 * 27 + 4;

		y = radar(g, y, cards.stream().filter(PvAnalysis.Card::available).toList());
		return y - start + 2;
	}

	private void card(GuiGraphicsExtractor g, PvAnalysis.Card card, int x, int y, int width, int top) {
		boolean hover = hovered(x, y, width, 24);
		g.fill(x, y, x + width, y + 24, hover ? HOVER : BOX);
		String value = card.available() ? percent(card.completion()) : "No data";
		g.text(font, fit(card.label(), width - font.width(value) - 10), x + 3, y + 4, TEXT, false);
		right(g, value, x + width - 3, y + 4, !card.available() || card.completion() >= 0.9995 ? GOLD : DIM);
		bar(g, x + 3, y + 17, width - 6, card.available() ? card.completion() : 0, PURPLE);
		area(x, y, width, 24, top, () -> {
			area = card.id();
			scroll = 0;
		});
		if (hover) {
			List<Component> lines = new ArrayList<>();
			lines.add(Component.literal(card.label()));
			if (card.available()) {
				lines.add(Component.literal("§7" + whole(Math.round(card.earned())) + " / " + whole(Math.round(card.max())) + " XP"));
			} else {
				lines.add(Component.literal("§7Hidden by the player's API settings, or it could not be loaded."));
			}
			lines.add(Component.literal("§8Click for the list"));
			tooltip = lines;
		}
	}

	/** One area in full: its parts and every thing in it. */
	private int areaPage(GuiGraphicsExtractor g, int y, int top, PvAnalysis.Card card) {
		int start = y;
		boolean back = hovered(cx, y, 40, 14);
		g.fill(cx, y, cx + 40, y + 14, back ? HOVER : BOX);
		g.centeredText(font, "< Back", cx + 20, y + 3, TEXT);
		area(cx, y, 40, 14, top, () -> {
			area = null;
			scroll = 0;
		});
		g.text(font, card.label(), cx + 46, y + 3, TEXT, false);
		int target = switch (card.id()) {
			case "skills" -> SKILLS;
			case "accessories" -> INVENTORY;
			case "pets" -> PETS;
			case "slayers" -> SLAYERS;
			case "dungeons" -> DUNGEONS;
			default -> -1;
		};
		String value = card.available() ? percent(card.completion()) : "No data";
		right(g, value, cx + cw - (target >= 0 ? 66 : 4), y + 3, GOLD);
		if (target >= 0) {
			int x = cx + cw - 60;
			g.fill(x, y, x + 60, y + 14, hovered(x, y, 60, 14) ? HOVER : BOX);
			g.centeredText(font, "Open tab", x + 30, y + 3, TEXT);
			area(x, y, 60, 14, top, () -> {
				tab = target;
				area = null;
				scroll = 0;
			});
		}
		y += 18;
		if (!card.available()) {
			g.text(font, fit("The player's API settings hide this data, or it could not be loaded.", cw), cx, y, DIM, false);
			return y + 12 - start;
		}
		g.text(font, whole(Math.round(card.earned())) + " / " + whole(Math.round(card.max())) + " SkyBlock XP", cx, y, DIM, false);
		bar(g, cx, y + 11, cw, card.completion(), PURPLE);
		y += 18;
		for (PvAnalysis.Metric metric : card.metrics()) {
			g.text(font, fit(metric.label(), cw - 150), cx, y, TEXT, false);
			right(g, percent(metric.value()), cx + cw - 94, y, DIM);
			bar(g, cx + cw - 90, y + 3, 90, metric.value(), metric.value() >= 1 ? GOLD : GREEN);
			y += 11;
		}
		y = groups(g, y, top, card.groups());
		return y - start + 4;
	}

	/** The spider chart of the areas: the further out a point, the further the player is in that area. */
	private int radar(GuiGraphicsExtractor g, int y, List<PvAnalysis.Card> cards) {
		int count = cards.size();
		if (count < 3) {
			return y;
		}
		int radius = 74;
		int height = 2 * radius + 66;
		g.fill(cx, y, cx + cw, y + height, 0x66000000);
		int mx = cx + cw / 2;
		int my = y + height / 2;
		double[] xs = new double[count];
		double[] ys = new double[count];
		for (int ring = 1; ring <= 4; ring++) {
			for (int i = 0; i < count; i++) {
				double from = angle(i, count);
				double to = angle(i + 1, count);
				double size = radius * ring / 4.0;
				line(g, mx + Math.cos(from) * size, my + Math.sin(from) * size, mx + Math.cos(to) * size, my + Math.sin(to) * size,
						0x40FFFFFF);
			}
		}
		for (int i = 0; i < count; i++) {
			double angle = angle(i, count);
			line(g, mx, my, mx + Math.cos(angle) * radius, my + Math.sin(angle) * radius, 0x30FFFFFF);
			double size = radius * Math.max(0, Math.min(1, cards.get(i).completion()));
			xs[i] = mx + Math.cos(angle) * size;
			ys[i] = my + Math.sin(angle) * size;
		}
		fillShape(g, xs, ys, 0x708E7CF0);
		int[] labelY = labelRows(count, my, radius);
		for (int i = 0; i < count; i++) {
			line(g, xs[i], ys[i], xs[(i + 1) % count], ys[(i + 1) % count], 0xFFB7A8FF);
		}
		for (int i = 0; i < count; i++) {
			g.fill((int) xs[i] - 1, (int) ys[i] - 1, (int) xs[i] + 2, (int) ys[i] + 2, 0xFFFFFFFF);
			double angle = angle(i, count);
			double cos = Math.cos(angle);
			int lx = (int) Math.round(mx + cos * (radius + 6));
			int ly = labelY[i];
			String name = cards.get(i).label().replace(" Tasks", "").replace(" Contacts", "").replace(" Items", "").replace(" Songs", "")
					.replace(" Shop", "").replace(" Isle", "");
			int width = font.width(name);
			int tx = cos > 0.05 ? lx : cos < -0.05 ? lx - width : lx - width / 2;
			g.text(font, name, tx, ly, DIM, false);
			if (hovered(tx, ly, width, 9) || hovered((int) xs[i] - 3, (int) ys[i] - 3, 7, 7)) {
				tooltip = List.of(Component.literal(cards.get(i).label() + ": " + percent(cards.get(i).completion())));
			}
		}
		return y + height + 5;
	}

	/**
	 * The height of each corner's name: where the corner is, but on each side of the chart at least one line below the
	 * name before it (near the top and bottom many corners are almost level).
	 */
	private static int[] labelRows(int count, int middle, int radius) {
		int[] rows = new int[count];
		for (int i = 0; i < count; i++) {
			rows[i] = (int) Math.round(middle + Math.sin(angle(i, count)) * (radius + 8)) - 4;
		}
		for (int side : new int[]{1, -1}) {
			List<Integer> corners = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				if (Math.cos(angle(i, count)) * side > 0.05) {
					corners.add(i);
				}
			}
			corners.sort(Comparator.comparingDouble(i -> Math.sin(angle(i, count))));
			// pushed down from the middle in the lower half, up from the middle in the upper half
			int last = Integer.MIN_VALUE / 2;
			for (int corner : corners) {
				if (Math.sin(angle(corner, count)) >= 0) {
					rows[corner] = Math.max(rows[corner], last + 10);
					last = rows[corner];
				}
			}
			last = Integer.MAX_VALUE / 2;
			for (int at = corners.size() - 1; at >= 0; at--) {
				int corner = corners.get(at);
				if (Math.sin(angle(corner, count)) < 0) {
					rows[corner] = Math.min(rows[corner], last - 10);
					last = rows[corner];
				}
			}
		}
		for (int i = 0; i < count; i++) {
			if (Math.abs(Math.cos(angle(i, count))) <= 0.05) {
				rows[i] += Math.sin(angle(i, count)) < 0 ? -14 : 14; // the very top and bottom
			}
		}
		return rows;
	}

	/** The angle of a corner of the chart, the first one at the top. */
	private static double angle(int corner, int count) {
		return -Math.PI / 2 + 2 * Math.PI * corner / count;
	}

	private static void line(GuiGraphicsExtractor g, double x1, double y1, double x2, double y2, int color) {
		int steps = (int) Math.ceil(Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1)));
		for (int i = 0; i <= steps; i++) {
			double at = steps == 0 ? 0 : (double) i / steps;
			int x = (int) Math.round(x1 + (x2 - x1) * at);
			int y = (int) Math.round(y1 + (y2 - y1) * at);
			g.fill(x, y, x + 1, y + 1, color);
		}
	}

	/** Fills a polygon, row by row. */
	private static void fillShape(GuiGraphicsExtractor g, double[] xs, double[] ys, int color) {
		double low = java.util.Arrays.stream(ys).min().orElse(0);
		double high = java.util.Arrays.stream(ys).max().orElse(0);
		for (int row = (int) Math.floor(low); row <= (int) Math.ceil(high); row++) {
			double middle = row + 0.5;
			List<Double> edges = new ArrayList<>();
			for (int i = 0; i < xs.length; i++) {
				int next = (i + 1) % xs.length;
				if (ys[i] <= middle != ys[next] <= middle) {
					edges.add(xs[i] + (middle - ys[i]) / (ys[next] - ys[i]) * (xs[next] - xs[i]));
				}
			}
			edges.sort(null);
			for (int i = 0; i + 1 < edges.size(); i += 2) {
				int from = (int) Math.round(edges.get(i));
				int to = (int) Math.round(edges.get(i + 1));
				if (to > from) {
					g.fill(from, row, to, row + 1, color);
				}
			}
		}
	}

	static String percent(double fraction) {
		// 100% only when nothing is missing
		return (fraction >= 0.9999999 ? 100 : Math.min(99, Math.round(fraction * 100))) + "%";
	}

	// ---- skills --------------------------------------------------------------------------------

	private double skillAverage() {
		return summary.skills().stream().mapToInt(PvSummary.Progress::level).average().orElse(0);
	}

	private int skills(GuiGraphicsExtractor g, int y) {
		double cap = summary.skills().stream().mapToInt(skill -> summary.skillCaps().getOrDefault(skill.key(), 60)).average().orElse(60);
		double average = skillAverage();
		boolean full = average >= cap - 0.001;
		g.fill(cx, y, cx + cw, y + 24, BOX);
		g.text(font, "Skill Average  " + String.format(Locale.US, "%.2f", average) + (full ? "  (MAX)" : ""), cx + 4, y + 4, full ? GOLD : TEXT, false);
		right(g, String.format(Locale.US, "%.2f / %.2f", average, cap), cx + cw - 4, y + 4, DIM);
		bar(g, cx + 4, y + 17, cw - 8, average / cap, full ? GOLD : GREEN);

		int boxW = (cw - 4) / 2;
		for (int i = 0; i < summary.skills().size(); i++) {
			PvSummary.Progress skill = summary.skills().get(i);
			PvLevels.Step step = PvLevels.skill(skill.key(), skill.level(), summary.skillCaps().getOrDefault(skill.key(), 0), skill.xp());
			String xp = step.maxed() ? "+" + compact(step.into()) + " XP over the cap"
					: compact(step.into()) + " / " + compact(step.needed()) + " XP";
			progressBox(g, cx + (i % 2) * (boxW + 4), y + 28 + (i / 2) * 32, boxW, skillIcon(skill.key()),
					PvPets.title(skill.key()), "Lvl " + step.level() + (step.maxed() ? " (MAX)" : ""), xp,
					step.maxed() ? 1 : step.fraction(), step.maxed());
			if (hovered(cx + (i % 2) * (boxW + 4), y + 28 + (i / 2) * 32, boxW, 30)) {
				tooltip = List.of(Component.literal(whole(skill.xp()) + " XP in total"));
			}
		}
		return 28 + (summary.skills().size() + 1) / 2 * 32;
	}

	/** A box with an icon, a name, a level, a line of text and a bar. */
	void progressBox(GuiGraphicsExtractor g, int x, int y, int width, Item icon, String name, String level, String text,
			double fraction, boolean maxed) {
		g.fill(x, y, x + width, y + 30, BOX);
		g.item(new ItemStack(icon), x + 3, y + 5);
		g.text(font, name, x + 23, y + 3, TEXT, false);
		right(g, level, x + width - 4, y + 3, maxed ? GOLD : TEXT);
		g.text(font, fit(text, width - 27), x + 23, y + 14, DIM, false);
		bar(g, x + 23, y + 25, width - 27, fraction, maxed ? GOLD : GREEN);
	}

	private static Item skillIcon(String key) {
		return switch (key) {
			case "farming" -> Items.GOLDEN_HOE;
			case "mining" -> Items.STONE_PICKAXE;
			case "combat" -> Items.STONE_SWORD;
			case "foraging" -> Items.OAK_SAPLING;
			case "fishing" -> Items.FISHING_ROD;
			case "enchanting" -> Items.ENCHANTING_TABLE;
			case "alchemy" -> Items.BREWING_STAND;
			case "taming" -> Items.BONE;
			case "carpentry" -> Items.CRAFTING_TABLE;
			case "hunting" -> Items.LEAD;
			default -> Items.BOOK;
		};
	}

	// ---- slayers -------------------------------------------------------------------------------

	private int slayers(GuiGraphicsExtractor g, int y) {
		int top = y;
		List<PvSummary.Progress> list = summary.slayers();
		if (list.isEmpty()) {
			g.text(font, "No slayer data.", cx, y + 2, DIM, false);
			return 14;
		}
		double total = list.stream().mapToDouble(PvSummary.Progress::xp).sum();
		g.text(font, "Total slayer XP: " + whole(total), cx, y + 1, DIM, false);
		y += 13;
		for (PvSummary.Progress slayer : list) {
			PvLevels.Step step = PvLevels.slayer(slayer.key(), slayer.xp());
			int[] kills = details == null ? null : details.slayerKills().get(slayer.key());
			int height = kills == null ? 30 : 42;
			g.fill(cx, y, cx + cw, y + height, BOX);
			g.item(new ItemStack(slayerIcon(slayer.key())), cx + 3, y + 5);
			g.text(font, slayerName(slayer.key()), cx + 23, y + 3, TEXT, false);
			right(g, "Lvl " + slayer.level() + (step.maxed() ? " (MAX)" : ""), cx + cw - 4, y + 3, step.maxed() ? GOLD : TEXT);
			g.text(font, step.maxed() ? whole(slayer.xp()) + " XP  (+" + whole(step.into()) + " over the last level)"
					: whole(step.into()) + " / " + whole(step.needed()) + " XP to the next level", cx + 23, y + 14, DIM, false);
			bar(g, cx + 23, y + 25, cw - 27, step.fraction(), step.maxed() ? GOLD : GREEN);
			if (kills != null) {
				int x = cx + 23;
				for (int tier = 0; tier < kills.length; tier++) {
					String chip = "T" + (tier + 1) + " " + compact(kills[tier]);
					g.fill(x, y + 30, x + font.width(chip) + 6, y + 40, kills[tier] > 0 ? 0xFF2C5A47 : SLOT);
					g.text(font, chip, x + 3, y + 31, kills[tier] > 0 ? TEXT : DIM, false);
					if (hovered(x, y + 30, font.width(chip) + 6, 10)) {
						tooltip = List.of(Component.literal(whole(kills[tier]) + " tier " + (tier + 1) + " bosses"));
					}
					x += font.width(chip) + 9;
				}
			}
			y += height + 3;
		}
		return y - top;
	}

	private static String slayerName(String key) {
		return switch (key) {
			case "zombie" -> "Revenant Horror";
			case "spider" -> "Tarantula Broodfather";
			case "wolf" -> "Sven Packmaster";
			case "enderman" -> "Voidgloom Seraph";
			case "blaze" -> "Inferno Demonlord";
			case "vampire" -> "Riftstalker Bloodfiend";
			default -> PvPets.title(key);
		};
	}

	private static Item slayerIcon(String key) {
		return switch (key) {
			case "zombie" -> Items.ROTTEN_FLESH;
			case "spider" -> Items.COBWEB;
			case "wolf" -> Items.BONE;
			case "enderman" -> Items.ENDER_PEARL;
			case "blaze" -> Items.BLAZE_POWDER;
			case "vampire" -> Items.REDSTONE;
			default -> Items.IRON_SWORD;
		};
	}

	// ---- dungeons ------------------------------------------------------------------------------

	private int dungeons(GuiGraphicsExtractor g, int y) {
		int top = y;
		PvLevels.Step cata = details == null ? null : PvLevels.dungeon(details.catacombsXp());
		progressBox(g, cx, y, cw, Items.SKELETON_SKULL, "Catacombs",
				cata == null ? "Lvl " + summary.catacombs() : level(cata),
				cata == null ? "..." : compact(cata.into()) + " / " + compact(cata.needed()) + " XP"
						+ (cata.maxed() ? " to overflow level " + (cata.level() + 1) : ""),
				cata == null ? 0 : cata.fraction(), cata != null && cata.maxed());
		y += 33;

		double sum = 0;
		for (PvSummary.Progress one : summary.classes()) {
			PvLevels.Step step = PvLevels.dungeon(one.xp());
			sum += step.level() + step.fraction();
		}
		if (!summary.classes().isEmpty()) {
			g.text(font, "Class Average: " + String.format(Locale.US, "%.2f", sum / summary.classes().size()), cx, y + 1, DIM, false);
			y += 12;
			int boxW = (cw - 4) / 2;
			for (int i = 0; i < summary.classes().size(); i++) {
				PvSummary.Progress one = summary.classes().get(i);
				PvLevels.Step step = PvLevels.dungeon(one.xp());
				progressBox(g, cx + (i % 2) * (boxW + 4), y + (i / 2) * 32, boxW, classIcon(one.key()), PvPets.title(one.key()),
						level(step), compact(step.into()) + " / " + compact(step.needed()) + " XP", step.fraction(), step.maxed());
			}
			y += (summary.classes().size() + 1) / 2 * 32 + 2;
		}
		if (details != null) {
			y = floors(g, y, "Catacombs  -  " + whole(details.secrets()) + " secrets found", details.floors(), false);
			y = floors(g, y, "Master Mode", details.masterFloors(), true);
		}
		return y - top;
	}

	private static String level(PvLevels.Step step) {
		return "Lvl " + step.level() + (!step.maxed() ? "" : step.level() > 50 ? " (+" + (step.level() - 50) + ")" : " (MAX)");
	}

	private int floors(GuiGraphicsExtractor g, int y, String title, List<PvDetails.Floor> floors, boolean master) {
		g.text(font, title, cx, y + 2, TEXT, false);
		y += 13;
		int boxW = (cw - 9) / 4;
		for (int i = 0; i < floors.size(); i++) {
			PvDetails.Floor floor = floors.get(i);
			int x = cx + (i % 4) * (boxW + 3);
			int by = y + (i / 4) * 36;
			boolean done = floor.runs() > 0;
			g.fill(x, by, x + boxW, by + 34, done ? 0xFF2C5A47 : BOX);
			g.text(font, master ? "M" + floor.floor() : floor.floor() == 0 ? "Entr." : "F" + floor.floor(), x + 3, by + 3, done ? TEXT : DIM, false);
			right(g, compact(floor.runs()), x + boxW - 3, by + 3, done ? TEXT : DIM);
			g.text(font, "Score " + (floor.bestScore() < 0 ? "-" : floor.bestScore()), x + 3, by + 13, DIM, false);
			String time = floor.bestMs() > 0 ? floor.bestLabel().replace(" PB", "") + " " + time(floor.bestMs()) : "No time";
			g.text(font, fit(time, boxW - 5), x + 3, by + 23, DIM, false);
			if (hovered(x, by, boxW, 34)) {
				tooltip = List.of(Component.literal(whole(floor.runs()) + (floor.runs() == 1 ? " run" : " runs")),
						Component.literal("Best score: " + (floor.bestScore() < 0 ? "-" : floor.bestScore())),
						Component.literal(floor.bestMs() > 0 ? floor.bestLabel() + ": " + time(floor.bestMs()) : "No personal best"));
			}
		}
		return y + (floors.size() + 3) / 4 * 36 + 2;
	}

	/** "3:41.315" */
	private static String time(long ms) {
		long minutes = ms / 60_000;
		return minutes >= 60 ? String.format(Locale.US, "%d:%02d:%02d", minutes / 60, minutes % 60, ms / 1000 % 60)
				: String.format(Locale.US, "%d:%02d.%03d", minutes, ms / 1000 % 60, ms % 1000);
	}

	private static Item classIcon(String key) {
		return switch (key) {
			case "healer" -> Items.SPLASH_POTION;
			case "mage" -> Items.BLAZE_ROD;
			case "berserk" -> Items.IRON_SWORD;
			case "archer" -> Items.BOW;
			case "tank" -> Items.LEATHER_CHESTPLATE;
			default -> Items.BOOK;
		};
	}

	// ---- pets ----------------------------------------------------------------------------------

	private int pets(GuiGraphicsExtractor g, int y, int top) {
		if (details == null) {
			return waiting(g, y);
		}
		if (pets == null) {
			pets = new ArrayList<>();
			for (PvDetails.Pet pet : details.pets()) {
				String rarity = PvPets.rarity(pet);
				pets.add(new Pet(pet, rarity, PvPets.level(pet.type(), rarity, pet.xp()), PvPets.head(pet.type(), rarity, pet.skin())));
			}
			pets.sort(Comparator.comparing((Pet pet) -> !pet.pet().active())
					.thenComparing(pet -> -PvPets.rank(pet.rarity()))
					.thenComparing(pet -> -pet.level().level())
					.thenComparing(pet -> pet.pet().type()));
		}
		int start = y;
		for (Pet pet : pets) {
			if (pet.pet().active()) {
				g.fill(cx, y, cx + cw, y + 28, BOX);
				g.item(head(pet.head()), cx + 5, y + 6);
				g.text(font, "Active Pet: ", cx + 26, y + 4, DIM, false);
				g.text(font, PvPets.name(pet.pet().type()), cx + 26 + font.width("Active Pet: "), y + 4, rarityColor(pet.rarity()), false);
				PvPets.Level level = pet.level();
				g.text(font, "Level " + level.level() + (level.maxed() ? "  MAX LEVEL"
						: "  -  " + compact(level.into()) + " / " + compact(level.needed()) + " XP to the next level"), cx + 26, y + 16, TEXT, false);
				if (hovered(cx, y, cw, 28)) {
					tooltip = petText(pet);
				}
				y += 32;
				break;
			}
		}
		Set<String> owned = new HashSet<>();
		List<Pet> unique = new ArrayList<>();
		List<Pet> more = new ArrayList<>();
		for (Pet pet : pets) {
			(owned.add(pet.pet().type()) ? unique : more).add(pet);
		}
		List<String> all = PvAnalysis.petTypes(summary.gameMode().equalsIgnoreCase("bingo"));
		Set<String> collected = PvAnalysis.collectedPets(details.pets());
		List<String> missing = all.stream().filter(type -> !collected.contains(type))
				.sorted(Comparator.comparing(PvPets::name)).toList();
		int have = all.size() - missing.size();
		g.text(font, "Collection: " + have + " / " + all.size() + String.format(Locale.US, " (%.1f%%)", all.isEmpty() ? 0 : 100.0 * have / all.size()),
				cx, y + 1, DIM, false);
		y += 13;
		y = petGrid(g, y, top, "Pets", unique);
		y = petGrid(g, y, top, "More pets", more);
		if (!missing.isEmpty()) {
			g.text(font, "Missing pets (" + missing.size() + ")", cx, y + 1, TEXT, false);
			y += 12;
			int columns = cw / 20;
			for (int i = 0; i < missing.size(); i++) {
				int x = cx + (i % columns) * 20;
				int by = y + (i / columns) * 20;
				if (by > top - 20 && by < cy + ch) {
					g.fill(x, by, x + 19, by + 19, SLOT);
					g.item(head(PvPets.head(missing.get(i), "LEGENDARY", null)), x + 1, by + 1);
					g.fill(x, by, x + 19, by + 19, 0xB0252B3B);
					if (hovered(x, by, 19, 19)) {
						tooltip = List.of(Component.literal(PvPets.name(missing.get(i))), Component.literal("§7Not in this profile"));
					}
				}
			}
			y += (missing.size() + columns - 1) / columns * 20 + 4;
		}
		return y - start;
	}

	private int petGrid(GuiGraphicsExtractor g, int y, int top, String title, List<Pet> list) {
		if (list.isEmpty()) {
			return y;
		}
		g.text(font, title + " (" + list.size() + ")", cx, y + 1, TEXT, false);
		y += 12;
		int columns = cw / 20;
		for (int i = 0; i < list.size(); i++) {
			Pet pet = list.get(i);
			int x = cx + (i % columns) * 20;
			int by = y + (i / columns) * 20;
			if (by <= top - 20 || by >= cy + ch) {
				continue; // not visible: its skin is not loaded for nothing
			}
			g.fill(x, by, x + 19, by + 19, pet.pet().active() ? 0xFF2C7A4F : rarityColor(pet.rarity()) & 0x55FFFFFF);
			ItemStack icon = head(pet.head());
			g.item(icon, x + 1, by + 1);
			g.itemDecorations(font, icon, x + 1, by + 2, String.valueOf(pet.level().level()));
			if (hovered(x, by, 19, 19)) {
				tooltip = petText(pet);
			}
		}
		return y + (list.size() + columns - 1) / columns * 20 + 4;
	}

	private List<Component> petText(Pet pet) {
		List<Component> lines = new ArrayList<>();
		PvDetails.Pet data = pet.pet();
		PvPets.Level level = pet.level();
		lines.add(Component.literal("[Lvl " + level.level() + "] " + PvPets.name(data.type()))
				.withStyle(style -> style.withColor(rarityColor(pet.rarity()) & 0xFFFFFF)));
		lines.add(Component.literal("§7" + PvPets.title(pet.rarity()) + (data.active() ? "  §a(active)" : "")));
		lines.add(Component.literal(level.maxed() ? "§6MAX LEVEL"
				: "§7Next level: §f" + whole(level.into()) + " / " + whole(level.needed()) + " XP"));
		lines.add(Component.literal("§7Total XP: §f" + whole(data.xp())));
		if (!data.heldItem().isEmpty()) {
			lines.add(Component.literal("§7Held item: §f" + PvPets.itemName(data.heldItem())));
		}
		if (data.candy() > 0) {
			lines.add(Component.literal("§7Pet candy used: §f" + data.candy()));
		}
		if (!data.skin().isEmpty()) {
			lines.add(Component.literal("§7Skin: §d" + PvPets.title(data.skin())));
		}
		return lines;
	}

	private ItemStack head(String hash) {
		if (hash == null) {
			return new ItemStack(Items.BONE);
		}
		return heads.computeIfAbsent(SkinList.now(hash), picture -> {
			ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
			stack.set(DataComponents.PROFILE, ArmorLook.stillProfileFor(picture));
			return stack;
		});
	}

	private static int rarityColor(String rarity) {
		return switch (rarity) {
			case "UNCOMMON" -> 0xFF55FF55;
			case "RARE" -> 0xFF5555FF;
			case "EPIC" -> 0xFFAA00AA;
			case "LEGENDARY" -> 0xFFFFAA00;
			case "MYTHIC" -> 0xFFFF55FF;
			default -> 0xFFFFFFFF;
		};
	}

	// ---- inventory -----------------------------------------------------------------------------

	private int inventory(GuiGraphicsExtractor g, int y, int top) {
		if (details == null) {
			return waiting(g, y);
		}
		List<PvDetails.Storage> storages = details.storages();
		if (storages.isEmpty()) {
			g.text(font, "No items: this player may have switched off the inventory API.", cx, y + 2, DIM, false);
			return 14;
		}
		String query = itemSearch.getValue().trim().toLowerCase(Locale.ROOT);
		if (!query.isEmpty()) {
			return found(g, y, top, query);
		}
		int start = y;
		storage = Math.min(storage, storages.size() - 1);
		int x = cx;
		for (int i = 0; i < storages.size(); i++) {
			String label = storages.get(i).name() + " " + storages.get(i).items();
			int width = font.width(label) + 8;
			if (x + width > cx + cw) {
				x = cx;
				y += 14;
			}
			boolean hover = hovered(x, y, width, 12);
			g.fill(x, y, x + width, y + 12, i == storage ? 0xFF2C6A8A : hover ? HOVER : BOX);
			g.text(font, label, x + 4, y + 2, TEXT, false);
			int chosen = i;
			area(x, y, width, 12, top, () -> {
				storage = chosen;
				page = 0;
				scroll = 0;
			});
			x += width + 3;
		}
		y += 16;

		List<PvDetails.Page> pages = storages.get(storage).pages();
		page = Math.max(0, Math.min(page, pages.size() - 1));
		PvDetails.Page current = pages.get(page);
		int gridX = cx + (cw - 9 * CELL) / 2;
		if (pages.size() > 1) {
			g.centeredText(font, current.title() + "  (" + (page + 1) + "/" + pages.size() + ")", cx + cw / 2, y + 2, DIM);
			pageButton(g, "<", gridX - 4, y, top, -1, pages.size());
			pageButton(g, ">", gridX + 9 * CELL - 10, y, top, 1, pages.size());
			y += 15;
		}
		List<PvDetails.Item> slots = current.slots();
		for (int i = 0; i < slots.size(); i++) {
			slot(g, slots.get(i), gridX + (i % 9) * CELL, y + (i / 9) * CELL, top, null);
		}
		return y + (slots.size() + 8) / 9 * CELL + 2 - start;
	}

	private void pageButton(GuiGraphicsExtractor g, String label, int x, int y, int top, int step, int pages) {
		g.fill(x, y, x + 14, y + 12, hovered(x, y, 14, 12) ? HOVER : BOX);
		g.centeredText(font, label, x + 7, y + 2, TEXT);
		area(x, y, 14, 12, top, () -> page = Math.floorMod(page + step, pages));
	}

	private int found(GuiGraphicsExtractor g, int y, int top, String query) {
		if (!query.equals(foundFor)) {
			foundFor = query;
			found = new ArrayList<>();
			for (PvDetails.Storage place : details.storages()) {
				for (PvDetails.Page one : place.pages()) {
					for (PvDetails.Item item : one.slots()) {
						if (item != null && item.search().contains(query)) {
							found.add(new Found(item, one.title()));
						}
					}
				}
			}
		}
		int columns = cw / CELL;
		int shown = Math.min(found.size(), MAX_FOUND);
		g.text(font, found.size() + (found.size() == 1 ? " item matches" : " items match")
				+ (found.size() > shown ? ", the first " + shown + " are shown" : ""), cx, y + 1, DIM, false);
		for (int i = 0; i < shown; i++) {
			slot(g, found.get(i).item(), cx + (i % columns) * CELL, y + 13 + (i / columns) * CELL, top, found.get(i).where());
		}
		return 13 + (shown + columns - 1) / columns * CELL + 2;
	}

	private void slot(GuiGraphicsExtractor g, PvDetails.Item item, int x, int y, int top, String where) {
		if (y <= top - CELL || y >= cy + ch) {
			return; // not visible: nothing has to be converted
		}
		g.fill(x, y, x + CELL - 1, y + CELL - 1, SLOT);
		if (item == null) {
			return;
		}
		ItemStack stack = stacks.computeIfAbsent(item, PvItems::stack);
		g.item(stack, x + 1, y + 1);
		int count = item.data().getIntOr("Count", 1);
		if (count > 1) {
			g.itemDecorations(font, stack, x + 1, y + 1, String.valueOf(count));
		}
		if (hovered(x, y, CELL - 1, CELL - 1)) {
			g.fill(x, y, x + CELL - 1, y + CELL - 1, 0x50FFFFFF);
			tooltipItem = stack;
			tooltip = where == null ? null : List.of(Component.literal("§8In: " + where));
		}
	}

	// ---- shared by the tabs --------------------------------------------------------------------

	/** Lists in two columns: a title with "done / all", then every thing with its state. Returns where they end. */
	int groups(GuiGraphicsExtractor g, int y, int top, List<PvAnalysis.Group> groups) {
		int boxW = (cw - 4) / 2;
		for (PvAnalysis.Group group : groups) {
			y += 5;
			g.text(font, group.title(), cx, y, GOLD, false);
			// a list without states (kills, owned accessories) has no count of finished things
			boolean counted = group.entries().stream().anyMatch(entry -> !entry.text().isEmpty() && entry.value() > 0
					|| entry.text().equals("Missing"));
			right(g, counted ? group.finished() + " / " + group.entries().size() : String.valueOf(group.entries().size()),
					cx + cw - 4, y, DIM);
			y += 12;
			List<PvAnalysis.Entry> entries = group.entries();
			for (int i = 0; i < entries.size(); i++) {
				int x = cx + (i % 2) * (boxW + 4);
				int by = y + (i / 2) * 17;
				if (by <= top - 17 || by >= cy + ch) {
					continue;
				}
				PvAnalysis.Entry entry = entries.get(i);
				boolean complete = entry.value() >= 1 && !entry.text().isEmpty();
				g.fill(x, by, x + boxW, by + 15, complete ? 0xFF2C5A47 : BOX);
				// the name and the state share the box without running into each other
				int stateWidth = Math.min(font.width(entry.text()), boxW / 2);
				g.text(font, fit(entry.name(), boxW - stateWidth - (stateWidth > 0 ? 12 : 6)), x + 3, by + 3,
						complete || entry.text().isEmpty() ? TEXT : DIM, false);
				if (stateWidth > 0) {
					right(g, fit(entry.text(), boxW / 2), x + boxW - 3, by + 3, complete ? TEXT : DIM);
				}
				if (!complete && entry.value() > 0 && entry.value() < 1) {
					g.fill(x, by + 13, x + (int) (boxW * entry.value()), by + 15, GREEN);
				}
				if (hovered(x, by, boxW, 15)) {
					tooltip = entry.text().isEmpty() ? List.of(Component.literal(entry.name()))
							: List.of(Component.literal(entry.name()), Component.literal("§7" + entry.text()));
				}
			}
			y += (entries.size() + 1) / 2 * 17;
		}
		return y;
	}

	/** Small boxes with a label and a value, three in a row. Returns where they end. */
	int statBoxes(GuiGraphicsExtractor g, int y, List<String[]> stats) {
		int width = (cw - 8) / 3;
		for (int i = 0; i < stats.size(); i++) {
			int x = cx + (i % 3) * (width + 4);
			int by = y + (i / 3) * 27;
			g.fill(x, by, x + width, by + 25, BOX);
			g.text(font, fit(stats.get(i)[0], width - 8), x + 4, by + 3, DIM, false);
			g.text(font, fit(stats.get(i)[1], width - 8), x + 4, by + 14, TEXT, false);
			if (hovered(x, by, width, 25)) {
				tooltip = List.of(Component.literal(stats.get(i)[0]), Component.literal("§7" + stats.get(i)[1]));
			}
		}
		return y + (stats.size() + 2) / 3 * 27 + 2;
	}

	void onGameThread(Runnable task) {
		Minecraft.getInstance().execute(task);
	}

	PvAnalysis.Reference reference() {
		return reference;
	}

	/** Runs the consumer on the game thread when the answer is there. */
	<T> void later(java.util.concurrent.CompletableFuture<T> answer, java.util.function.Consumer<T> use) {
		Minecraft client = Minecraft.getInstance();
		answer.whenComplete((value, error) -> client.execute(() -> {
			if (error == null) {
				use.accept(value);
			}
		}));
	}

	net.minecraft.client.gui.Font font() {
		return font;
	}

	void text(GuiGraphicsExtractor g, String text, int x, int y, int color) {
		g.text(font, text, x, y, color, false);
	}

	// ---- helpers -------------------------------------------------------------------------------

	int waiting(GuiGraphicsExtractor g, int y) {
		g.text(font, problem != null ? problem : "Loading ...", cx, y + 2, problem != null ? RED : DIM, false);
		return 14;
	}

	void scrollToTop() {
		scroll = 0;
	}

	/** A clickable place inside the scrolling part: only where it is visible. */
	void area(int x, int y, int width, int height, int top, Runnable action) {
		int from = Math.max(y, top);
		int to = Math.min(y + height, cy + ch);
		if (to > from) {
			areas.add(new Area(x, from, width, to - from, action));
		}
	}

	private boolean inside(int x, int y, int width, int height) {
		return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
	}

	/** The mouse is over this place of the scrolling part. */
	boolean hovered(int x, int y, int width, int height) {
		int top = tab == INVENTORY && details != null || tab == COMPARE ? cy + 20 : cy;
		return mouseY >= top && mouseY < cy + ch && inside(x, y, width, height);
	}

	void right(GuiGraphicsExtractor g, String text, int rightEdge, int y, int color) {
		g.text(font, text, rightEdge - font.width(text), y, color, false);
	}

	private static void bar(GuiGraphicsExtractor g, int x, int y, int width, double fraction, int color) {
		g.fill(x, y, x + width, y + 3, SLOT);
		int filled = (int) Math.round(width * Math.max(0, Math.min(1, fraction)));
		if (filled > 0) {
			g.fill(x, y, x + filled, y + 3, color);
		}
	}

	String fit(String text, int width) {
		return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("...")) + "...";
	}

	private static String orDash(String text) {
		return text.isEmpty() ? "-" : text;
	}

	static String whole(double value) {
		return String.format(Locale.US, "%,d", (long) value);
	}

	static String compact(double value) {
		if (value >= 1e12) {
			return String.format(Locale.US, "%.2fT", value / 1e12);
		}
		if (value >= 1e9) {
			return String.format(Locale.US, "%.2fB", value / 1e9);
		}
		if (value >= 1e6) {
			return String.format(Locale.US, "%.2fM", value / 1e6);
		}
		return value >= 1e4 ? String.format(Locale.US, "%.1fK", value / 1e3) : whole(value);
	}

	// ---- input ---------------------------------------------------------------------------------

	@Override
	public boolean mouseClicked(MouseButtonEvent screen, boolean doubleClick) {
		if (skin != null && skin.visible && skin.isMouseOver(screen.x(), screen.y())) {
			return super.mouseClicked(screen, doubleClick);
		}
		MouseButtonEvent event = inWindow(screen);
		if (event.button() == 0) {
			for (Area area : List.copyOf(areas)) {
				if (event.x() >= area.x() && event.x() < area.x() + area.w() && event.y() >= area.y() && event.y() < area.y() + area.h()) {
					area.action().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		return super.mouseReleased(skin != null && getFocused() == skin ? event : inWindow(event));
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (skin != null && getFocused() == skin) {
			// the model is turned in the game's units
			return super.mouseDragged(event, dragX, dragY);
		}
		return super.mouseDragged(inWindow(event), dragX / zoom, dragY / zoom);
	}

	/** A mouse event in the units of the window. */
	private MouseButtonEvent inWindow(MouseButtonEvent event) {
		return new MouseButtonEvent(event.x() / zoom, event.y() / zoom, event.buttonInfo());
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scroll = Math.max(0, scroll - scrollY * 18);
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		// Enter (also the one of the number pad) opens the player typed into the search box
		if (other.visible && other.isFocused() && event.isConfirmation()) {
			String name = other.getValue().trim();
			if (NAME.matcher(name).matches()) {
				compare.load(name);
				scroll = 0;
			}
			return true;
		}
		if (search.isFocused() && event.isConfirmation()) {
			String name = search.getValue().trim();
			if (NAME.matcher(name).matches()) {
				Minecraft.getInstance().gui.setScreen(new PvScreen(name));
			}
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
