package net.parz.pv;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.parz.Debug;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The tab Upgrades: the cheapest way to a SkyBlock level, and what can be bought in every area. */
final class PvUpgradePage {
	private static final String PLAN = "plan";
	private static final int ROW = 14;
	/** More rows than anybody scrolls through. */
	private static final int MAX_ROWS = 400;

	private final PvScreen screen;
	private boolean asked = false;
	private String problem;
	private boolean oldPrices = false;
	private List<PvUpgrades.Section> sections;
	/** The shown section, PLAN for the plan, or null for the start page. */
	private String open;
	private int target = 0;
	private PvUpgrades.Plan plan;
	private int plannedFor = -1;
	private boolean planning = false;

	PvUpgradePage(PvScreen screen) {
		this.screen = screen;
	}

	/** Back to the start page. */
	void close() {
		open = null;
	}

	private void load() {
		asked = true;
		PvSummary summary = screen.summary;
		PvDetails details = screen.details;
		CompletableFuture<PvExtras> extras = PvApi.extras(details.profileId(), summary.uuid());
		extras.thenCombineAsync(PvApi.market(), (more, market) -> {
			PvAnalysis.Data data = new PvAnalysis.Data(summary, details, PvAnalysis.Reference.FALLBACK, more);
			List<PvUpgrades.Section> found = PvUpgrades.sections(data, market);
			screen.onGameThread(() -> oldPrices = market.oldPrices());
			return found;
		}).whenComplete((found, error) -> screen.onGameThread(() -> {
			if (error != null) {
				problem = PvScreen.textOf(error);
			} else {
				sections = found;
			}
		}));
	}

	private double currentXp() {
		return screen.details.skyblockXp();
	}

	private void replan() {
		if (planning || plannedFor == target) {
			return;
		}
		planning = true;
		int wanted = target;
		List<PvUpgrades.Section> from = sections;
		double needed = wanted * 100.0 - currentXp();
		CompletableFuture.supplyAsync(() -> PvUpgrades.plan(from, needed)).whenComplete((answer, error) -> screen.onGameThread(() -> {
			planning = false;
			plannedFor = wanted;
			if (error != null) {
				Debug.error("profile upgrade plan", error);
				plan = null;
			} else {
				plan = answer;
			}
		}));
	}

	int draw(GuiGraphicsExtractor g, int y, int top) {
		if (screen.details == null) {
			return screen.waiting(g, y);
		}
		if (!asked) {
			load();
		}
		if (problem != null) {
			screen.text(g, screen.fit(problem, screen.cw), screen.cx, y + 2, 0xFFFF7070);
			return 14;
		}
		if (sections == null) {
			screen.text(g, "Loading the prices ...", screen.cx, y + 2, PvScreen.DIM);
			return 14;
		}
		if (target == 0) {
			target = Math.max(10, ((int) (currentXp() / 100) / 10 + 1) * 10);
		}
		replan();
		if (PLAN.equals(open)) {
			return planPage(g, y, top);
		}
		for (PvUpgrades.Section section : sections) {
			if (section.id().equals(open)) {
				return sectionPage(g, y, top, section);
			}
		}
		return start(g, y, top);
	}

	private int start(GuiGraphicsExtractor g, int y, int top) {
		int from = y;
		int level = (int) (currentXp() / 100);
		screen.text(g, "Cheapest way to a SkyBlock level (you are " + level + ")", screen.cx, y + 2, PvScreen.GOLD);
		y += 15;
		screen.text(g, "Target:", screen.cx, y + 3, PvScreen.TEXT);
		int x = screen.cx + 42;
		x = button(g, "-10", x, y, 26, top, () -> aim(target - 10));
		x = button(g, "-1", x, y, 20, top, () -> aim(target - 1));
		g.fill(x, y, x + 36, y + 14, PvScreen.SLOT);
		g.centeredText(screen.font(), String.valueOf(target), x + 18, y + 3, PvScreen.GOLD);
		x += 39;
		x = button(g, "+1", x, y, 20, top, () -> aim(target + 1));
		button(g, "+10", x, y, 26, top, () -> aim(target + 10));
		y += 18;

		boolean ready = plan != null && plannedFor == target;
		y = screen.statBoxes(g, y, List.of(
				new String[]{"SkyBlock XP needed", PvScreen.whole(Math.max(0, target * 100.0 - currentXp()))},
				new String[]{"Coins", !ready ? "Calculating ..." : PvScreen.compact(plan.coins())},
				new String[]{"Upgrades", !ready ? "..." : PvScreen.whole(plan.picks().size())}));
		if (ready && !plan.enough()) {
			screen.text(g, screen.fit("Not reachable: only " + PvScreen.whole(plan.xp()) + " XP of it can be bought.", screen.cw),
					screen.cx, y, 0xFFFFAA55);
			y += 12;
		}
		button(g, "Show the upgrades of this plan", screen.cx, y, screen.cw, top, () -> show(PLAN));
		y += 20;

		screen.text(g, "Upgrades by area", screen.cx, y, PvScreen.GOLD);
		y += 12;
		int width = (screen.cw - 8) / 3;
		for (int i = 0; i < sections.size(); i++) {
			PvUpgrades.Section section = sections.get(i);
			int left = screen.cx + (i % 3) * (width + 4);
			int upper = y + (i / 3) * 27;
			boolean hover = screen.hovered(left, upper, width, 25);
			g.fill(left, upper, left + width, upper + 25, hover ? PvScreen.HOVER : PvScreen.BOX);
			screen.text(g, screen.fit(section.title(), width - 8), left + 4, upper + 3, PvScreen.TEXT);
			String line = section.unavailable() != null ? "No data" : section.chains().isEmpty() ? "All done"
					: "+" + PvScreen.compact(section.xp()) + " XP";
			screen.text(g, line, left + 4, upper + 14, section.chains().isEmpty() && section.unavailable() == null
					? PvScreen.GOLD : PvScreen.DIM);
			double rate = section.bestRate();
			if (rate < Double.POSITIVE_INFINITY && screen.font().width(line) + screen.font().width(perXp(rate) + "/XP") < width - 12) {
				screen.right(g, perXp(rate) + "/XP", left + width - 4, upper + 14, PvScreen.DIM);
			}
			if (hover) {
				List<Component> lines = new ArrayList<>();
				lines.add(Component.literal(section.title()));
				if (section.unavailable() != null) {
					lines.add(Component.literal("§7" + section.unavailable()));
				} else {
					lines.add(Component.literal("§7" + PvScreen.whole(section.xp()) + " SkyBlock XP still open"));
					if (rate < Double.POSITIVE_INFINITY) {
						lines.add(Component.literal("§7Best now: " + perXp(rate) + " coins per XP"));
					}
					if (!section.counted()) {
						lines.add(Component.literal("§8The profile does not show these; the plan leaves them out."));
					}
					lines.add(Component.literal("§8Click for the list"));
				}
				screen.tooltip = lines;
			}
			screen.area(left, upper, width, 25, top, () -> show(section.id()));
		}
		y += (sections.size() + 2) / 3 * 27 + 2;
		screen.text(g, oldPrices ? "Prices: the saved ones of skyprizm.com (current ones could not be loaded)."
				: "Prices: current ones of skyprizm.com. Things without a price are not planned.", screen.cx, y, PvScreen.DIM);
		return y + 12 - from;
	}

	private int planPage(GuiGraphicsExtractor g, int y, int top) {
		int from = y;
		y = head(g, y, top, "Plan to level " + target);
		if (plan == null || plannedFor != target) {
			screen.text(g, "Calculating ...", screen.cx, y, PvScreen.DIM);
			return y + 12 - from;
		}
		screen.text(g, screen.fit(PvScreen.whole(plan.xp()) + " XP for " + PvScreen.compact(plan.coins()) + " coins, cheapest per XP first"
				+ (plan.enough() ? "" : " (all that can be bought)"), screen.cw), screen.cx, y, PvScreen.DIM);
		y += 13;
		y = columns(g, y);
		for (int i = 0; i < plan.picks().size() && i < MAX_ROWS; i++) {
			PvUpgrades.Pick pick = plan.picks().get(i);
			row(g, y, top, pick.step(), pick.section(), List.of());
			y += ROW;
		}
		return more(g, y, plan.picks().size()) - from;
	}

	private int sectionPage(GuiGraphicsExtractor g, int y, int top, PvUpgrades.Section section) {
		int from = y;
		y = head(g, y, top, section.title());
		if (section.unavailable() != null) {
			screen.text(g, screen.fit(section.unavailable(), screen.cw), screen.cx, y, PvScreen.DIM);
			return y + 12 - from;
		}
		if (section.chains().isEmpty()) {
			screen.text(g, "Nothing left to buy here.", screen.cx, y, PvScreen.GOLD);
			return y + 12 - from;
		}
		y = columns(g, y);
		for (int i = 0; i < section.chains().size() && i < MAX_ROWS; i++) {
			PvUpgrades.Chain chain = section.chains().get(i);
			List<PvUpgrades.Step> after = chain.steps().subList(1, chain.steps().size());
			row(g, y, top, chain.next(), null, after);
			y += ROW;
		}
		return more(g, y, section.chains().size()) - from;
	}

	private int head(GuiGraphicsExtractor g, int y, int top, String title) {
		button(g, "< Back", screen.cx, y, 40, top, () -> show(null));
		screen.text(g, title, screen.cx + 46, y + 3, PvScreen.TEXT);
		return y + 18;
	}

	private int columns(GuiGraphicsExtractor g, int y) {
		int end = screen.cx + screen.cw;
		screen.text(g, "Upgrade", screen.cx + 3, y, PvScreen.DIM);
		screen.right(g, "XP", end - 112, y, PvScreen.DIM);
		screen.right(g, "Coins", end - 55, y, PvScreen.DIM);
		screen.right(g, "Per XP", end - 3, y, PvScreen.DIM);
		return y + 11;
	}

	private void row(GuiGraphicsExtractor g, int y, int top, PvUpgrades.Step step, String section, List<PvUpgrades.Step> after) {
		if (y <= top - ROW || y >= screen.cy + screen.ch) {
			return;
		}
		int end = screen.cx + screen.cw;
		boolean hover = screen.hovered(screen.cx, y, screen.cw, ROW - 1);
		g.fill(screen.cx, y, end, y + ROW - 1, hover ? PvScreen.HOVER : PvScreen.BOX);
		screen.text(g, screen.fit(step.name(), screen.cw - 145), screen.cx + 3, y + 3, step.price() == null ? PvScreen.DIM : PvScreen.TEXT);
		screen.right(g, "+" + PvScreen.compact(step.xp()), end - 112, y + 3, PvScreen.TEXT);
		screen.right(g, step.price() == null ? "-" : PvScreen.compact(step.price()), end - 55, y + 3, PvScreen.GOLD);
		screen.right(g, step.price() == null ? "-" : perXp(step.rate()), end - 3, y + 3, PvScreen.DIM);
		if (!hover) {
			return;
		}
		List<Component> lines = new ArrayList<>();
		lines.add(Component.literal(step.name()));
		if (section != null) {
			lines.add(Component.literal("§8" + section));
		}
		for (int i = 0; i < step.parts().size() && i < 12; i++) {
			PvUpgrades.Part part = step.parts().get(i);
			lines.add(Component.literal("§7" + (part.count() > 1 ? PvScreen.whole(part.count()) + "x " : "") + part.name() + ": §6"
					+ (part.total() == null ? "no price" : PvScreen.compact(part.total()))));
		}
		if (step.parts().size() > 12) {
			lines.add(Component.literal("§8... and " + (step.parts().size() - 12) + " more parts"));
		}
		if (!step.note().isEmpty()) {
			lines.add(Component.literal("§e" + step.note()));
		}
		if (!after.isEmpty()) {
			double xp = after.stream().mapToDouble(PvUpgrades.Step::xp).sum();
			boolean all = after.stream().allMatch(one -> one.price() != null);
			double coins = after.stream().filter(one -> one.price() != null).mapToDouble(PvUpgrades.Step::price).sum();
			lines.add(Component.literal("§8After this: " + after.size() + (after.size() == 1 ? " more step, +" : " more steps, +")
					+ PvScreen.whole(xp) + " XP for " + (all ? "" : "at least ") + PvScreen.compact(coins)));
		}
		screen.tooltip = lines;
	}

	private int more(GuiGraphicsExtractor g, int y, int count) {
		if (count > MAX_ROWS) {
			screen.text(g, "... and " + (count - MAX_ROWS) + " more", screen.cx, y + 1, PvScreen.DIM);
			return y + 12;
		}
		return y;
	}

	/** Coins for one XP; a few things cost less than a coin for it. */
	private static String perXp(double coins) {
		return coins > 0 && coins < 1 ? "<1" : PvScreen.compact(coins);
	}

	private int button(GuiGraphicsExtractor g, String label, int x, int y, int width, int top, Runnable action) {
		g.fill(x, y, x + width, y + 14, screen.hovered(x, y, width, 14) ? PvScreen.HOVER : PvScreen.BOX);
		g.centeredText(screen.font(), label, x + width / 2, y + 3, PvScreen.TEXT);
		screen.area(x, y, width, 14, top, action);
		return x + width + 3;
	}

	private void aim(int level) {
		target = Math.max((int) (currentXp() / 100) + 1, Math.min(1000, level));
	}

	private void show(String page) {
		open = page;
		screen.scrollToTop();
	}
}
