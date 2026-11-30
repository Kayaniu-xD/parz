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
 * The profile viewer of /pz pv: the main tabs of skyprizm.com (Overview, Skills, Inventory, Pets, Slayers, Dungeons)
 * as a window in the game, filled with the data of that website.
 */
public final class PvScreen extends Screen {
	/** What a Minecraft name looks like. */
	public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

	private static final int PANEL = 0xF0252B3B;
	private static final int PANEL_EDGE = 0xFF5C6580;
	private static final int BOX = 0xFF3A4157;
	private static final int SLOT = 0xFF11141C;
	private static final int HOVER = 0xFF5A6280;
	private static final int TEXT = 0xFFFFFFFF;
	private static final int DIM = 0xFFA6ADC4;
	private static final int GOLD = 0xFFFFD24A;
	private static final int GREEN = 0xFF4CD08A;
	private static final int RED = 0xFFFF7070;
	private static final int PURPLE = 0xFF8E7CF0;

	private static final String[] TABS = {"Overview", "Skills", "Inventory", "Pets", "Slayers", "Dungeons"};
	private static final int INVENTORY = 2;
	private static final int CELL = 18;
	private static final int MAX_FOUND = 270;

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

	private PvSummary summary;
	private PvDetails details;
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

	private int px;
	private int py;
	private int w;
	private int h;
	/** The part that shows the tab and scrolls. */
	private int cx;
	private int cy;
	private int cw;
	private int ch;

	private int mouseX;
	private int mouseY;
	private List<Component> tooltip;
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
		w = Math.min(this.width - 8, 430);
		h = Math.min(this.height - 8, 250);
		px = (this.width - w) / 2;
		py = (this.height - h) / 2;
		cx = px + 8;
		cy = py + 49;
		cw = w - 22;
		ch = h - 49 - 15;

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
		skin = null;
		if (!asked) {
			asked = true;
			load();
		}
	}

	private void load() {
		Minecraft client = Minecraft.getInstance();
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

	private static String textOf(Throwable error) {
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
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		areas.clear();
		tooltip = null;
		tooltipItem = null;
		g.fill(px, py, px + w, py + h, PANEL);
		g.outline(px, py, w, h, PANEL_EDGE);
		header(g);
		tabs(g);

		boolean items = tab == INVENTORY && details != null;
		itemSearch.visible = items;
		if (summary == null) {
			String text = problem != null ? problem : "Loading " + player + " ...";
			g.centeredText(font, fit(text, w - 20), px + w / 2, py + h / 2, problem != null ? RED : TEXT);
		} else {
			int top = items ? cy + 20 : cy;
			int height = cy + ch - top;
			scroll = Math.max(0, Math.min(scroll, Math.max(0, contentHeight - height)));
			int y = top - (int) scroll;
			g.enableScissor(cx, top, px + w - 4, top + height);
			contentHeight = switch (tab) {
				case 0 -> overview(g, y);
				case 1 -> skills(g, y);
				case INVENTORY -> inventory(g, y, top);
				case 3 -> pets(g, y, top);
				case 4 -> slayers(g, y);
				default -> dungeons(g, y);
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

		g.text(font, "Data: skyprizm.com", cx, py + h - 11, 0xFF7B829B, false);
		if (summary != null && details == null) {
			String text = problem != null ? problem : "Loading items, pets and floors ...";
			right(g, fit(text, w - 130), px + w - 8, py + h - 11, problem != null ? RED : DIM);
		}

		if (tooltipItem != null) {
			List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(Minecraft.getInstance(), tooltipItem));
			if (tooltip != null) {
				lines.addAll(tooltip);
			}
			g.setTooltipForNextFrame(font, lines, tooltipItem.getTooltipImage(), mouseX, mouseY, tooltipItem.get(DataComponents.TOOLTIP_STYLE));
		} else if (tooltip != null) {
			g.setTooltipForNextFrame(font, tooltip, java.util.Optional.empty(), mouseX, mouseY);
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
			String label = "Profile: " + summary.profileName() + (several ? "  (switch)" : "");
			boolean hover = several && inside(px + 8, py + 17, font.width(label), 10);
			g.text(font, label, px + 8, py + 18, hover ? TEXT : DIM, false);
			if (several) {
				areas.add(new Area(px + 8, py + 17, font.width(label), 10, this::nextProfile));
			}
		}
	}

	private void nextProfile() {
		List<PvDetails.Profile> profiles = details.profiles();
		int at = 0;
		for (int i = 0; i < profiles.size(); i++) {
			if (profiles.get(i).id().equals(details.profileId())) {
				at = i;
			}
		}
		Minecraft.getInstance().gui.setScreen(new PvScreen(player, profiles.get((at + 1) % profiles.size()).id(), tab));
	}

	private void tabs(GuiGraphicsExtractor g) {
		int width = (w - 16) / TABS.length;
		for (int i = 0; i < TABS.length; i++) {
			int x = px + 8 + i * width;
			int y = py + 30;
			g.fill(x, y, x + width - 2, y + 15, i == tab ? 0xFF6A7088 : inside(x, y, width - 2, 15) ? HOVER : BOX);
			g.centeredText(font, TABS[i], x + (width - 2) / 2, y + 4, TEXT);
			if (i == tab) {
				g.fill(x + 6, y + 13, x + width - 8, y + 14, TEXT);
			}
			int chosen = i;
			areas.add(new Area(x, y, width - 2, 15, () -> {
				tab = chosen;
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
				skin = new PlayerSkinWidget(70, Math.min(140, ch - 6), client.getEntityModels(), () -> lookup.get().playerSkin());
				skin.setPosition(cx + 2, cy + 3);
				addRenderableWidget(skin);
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
		stats.add(new String[]{"Profile", summary.profileName() + (summary.ironman() ? " (Ironman)"
				: summary.gameMode().isEmpty() ? "" : " (" + PvPets.title(summary.gameMode()) + ")"), null});
		stats.add(new String[]{"Dungeon Secrets", details == null ? "..." : whole(details.secrets()), null});
		LocalDate created = details == null || details.firstJoin() <= 0 ? null
				: Instant.ofEpochMilli(details.firstJoin()).atZone(ZoneId.systemDefault()).toLocalDate();
		stats.add(new String[]{"Created on", created == null ? "-" : created.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)), null});
		stats.add(new String[]{"Profile Age", created == null ? "-" : age(created), null});

		int boxW = (width - 4) / 2;
		for (int i = 0; i < stats.size(); i++) {
			int bx = x + (i % 2) * (boxW + 4);
			int by = y + (i / 2) * 27;
			g.fill(bx, by, bx + boxW, by + 25, BOX);
			g.text(font, stats.get(i)[0], bx + 4, by + 3, DIM, false);
			g.text(font, fit(stats.get(i)[1], boxW - 8), bx + 4, by + 14, i == 1 ? GOLD : TEXT, false);
			if (stats.get(i)[2] != null && hovered(bx, by, boxW, 25)) {
				tooltip = List.of(Component.literal(stats.get(i)[2]));
			}
		}
		int line = y + (stats.size() + 1) / 2 * 27 + 2;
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
			progress(g, cx + (i % 2) * (boxW + 4), y + 28 + (i / 2) * 32, boxW, skillIcon(skill.key()),
					PvPets.title(skill.key()), "Lvl " + step.level() + (step.maxed() ? " (MAX)" : ""), xp,
					step.maxed() ? 1 : step.fraction(), step.maxed());
			if (hovered(cx + (i % 2) * (boxW + 4), y + 28 + (i / 2) * 32, boxW, 30)) {
				tooltip = List.of(Component.literal(whole(skill.xp()) + " XP in total"));
			}
		}
		return 28 + (summary.skills().size() + 1) / 2 * 32;
	}

	/** A box with an icon, a name, a level, a line of text and a bar. */
	private void progress(GuiGraphicsExtractor g, int x, int y, int width, Item icon, String name, String level, String text,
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
		progress(g, cx, y, cw, Items.SKELETON_SKULL, "Catacombs",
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
				progress(g, cx + (i % 2) * (boxW + 4), y + (i / 2) * 32, boxW, classIcon(one.key()), PvPets.title(one.key()),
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
		boolean bingo = summary.gameMode().equalsIgnoreCase("bingo");
		List<String> all = PvPets.types().stream().filter(type -> bingo || !type.equals("BINGO")).toList();
		List<String> missing = all.stream().filter(type -> !owned.contains(type))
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

	// ---- helpers -------------------------------------------------------------------------------

	private int waiting(GuiGraphicsExtractor g, int y) {
		g.text(font, problem != null ? problem : "Loading ...", cx, y + 2, problem != null ? RED : DIM, false);
		return 14;
	}

	/** A clickable place inside the scrolling part: only where it is visible. */
	private void area(int x, int y, int width, int height, int top, Runnable action) {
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
	private boolean hovered(int x, int y, int width, int height) {
		int top = tab == INVENTORY && details != null ? cy + 20 : cy;
		return mouseY >= top && mouseY < cy + ch && inside(x, y, width, height);
	}

	private void right(GuiGraphicsExtractor g, String text, int rightEdge, int y, int color) {
		g.text(font, text, rightEdge - font.width(text), y, color, false);
	}

	private static void bar(GuiGraphicsExtractor g, int x, int y, int width, double fraction, int color) {
		g.fill(x, y, x + width, y + 3, SLOT);
		int filled = (int) Math.round(width * Math.max(0, Math.min(1, fraction)));
		if (filled > 0) {
			g.fill(x, y, x + filled, y + 3, color);
		}
	}

	private String fit(String text, int width) {
		return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("...")) + "...";
	}

	private static String orDash(String text) {
		return text.isEmpty() ? "-" : text;
	}

	private static String whole(double value) {
		return String.format(Locale.US, "%,d", (long) value);
	}

	private static String compact(double value) {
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
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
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
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scroll = Math.max(0, scroll - scrollY * 18);
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		// Enter (also the one of the number pad) opens the player typed into the search box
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
