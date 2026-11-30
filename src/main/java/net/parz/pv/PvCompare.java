package net.parz.pv;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;

/** The tab Compare: the profile that is shown next to the one of another player, the better value highlighted. */
final class PvCompare {
	private static final int BETTER = PvStyle.DONE;

	/** One line of the table; the values decide who is ahead. */
	private record Row(String label, double mine, double theirs, String mineText, String theirsText) {
	}

	private final PvScreen screen;
	private String name = "";
	private String problem;
	private PvSummary summary;
	private PvDetails details;
	private PvExtras extras;
	private PvAnalysis.Result analysis;
	/** Counts the lookups, so a late answer of an earlier one is ignored. */
	private int lookup = 0;

	PvCompare(PvScreen screen) {
		this.screen = screen;
	}

	/** The player that is compared with, empty when none was typed. */
	String name() {
		return name;
	}

	/** Loads the player to compare with. */
	void load(String player) {
		name = player;
		problem = null;
		summary = null;
		details = null;
		extras = null;
		analysis = null;
		int number = ++lookup;
		PvApi.summary(player, null)
				.thenCompose(answer -> {
					screen.onGameThread(() -> {
						if (number == lookup) {
							summary = answer;
						}
					});
					return PvApi.details(player, answer.profileId());
				})
				.whenComplete((answer, error) -> screen.onGameThread(() -> {
					if (number != lookup) {
						return;
					}
					if (error != null) {
						problem = PvScreen.textOf(error);
						return;
					}
					details = answer;
					PvApi.extras(answer.profileId(), summary.uuid()).whenComplete((more, failed) -> screen.onGameThread(() -> {
						if (number == lookup) {
							extras = more;
						}
					}));
				}));
	}

	int draw(GuiGraphicsExtractor g, int y, int top) {
		if (name.isEmpty()) {
			screen.text(g, "Type the name of a player into the box above and press Enter.", screen.cx, y + 4, PvScreen.DIM);
			return 18;
		}
		if (problem != null) {
			screen.text(g, screen.fit(problem, screen.cw), screen.cx, y + 4, PvStyle.RED);
			return 18;
		}
		PvAnalysis.Result own = screen.analysisResult();
		if (analysis == null && summary != null && details != null && extras != null && screen.reference() != null) {
			try {
				analysis = PvAnalysis.analyse(summary, details, screen.reference(), extras);
			} catch (RuntimeException e) {
				net.parz.Debug.error("profile comparison", e);
				problem = "The profile of " + name + " could not be analysed.";
			}
		}
		if (summary == null || screen.details == null) {
			screen.text(g, "Loading " + name + " ...", screen.cx, y + 4, PvScreen.DIM);
			return 18;
		}
		int start = y;
		int column = (screen.cw - 130) / 2;
		int mineX = screen.cx + 130;
		int theirsX = mineX + column;
		PvStyle.box(g, screen.cx, y, screen.cx + screen.cw, y + 14, PvScreen.BOX);
		g.centeredText(screen.font(), screen.fit(screen.summary.name() + " (" + screen.profileName() + ")", column - 4),
				mineX + column / 2, y + 3, PvScreen.GOLD);
		g.centeredText(screen.font(), screen.fit(summary.name(), column - 4), theirsX + column / 2, y + 3, PvScreen.GOLD);
		y += 17;

		List<Row> overview = new ArrayList<>();
		overview.add(row("SkyBlock Level", screen.summary.level(), summary.level()));
		overview.add(new Row("Net Worth", value(screen.summary.networth()), value(summary.networth()),
				money(screen.summary.networth()), money(summary.networth())));
		overview.add(row("Magical Power", screen.summary.magicalPower(), summary.magicalPower()));
		overview.add(row("Catacombs", screen.summary.catacombs(), summary.catacombs()));
		overview.add(decimal("Skill Average", average(screen.summary), average(summary)));
		overview.add(row("Slayer XP", slayerXp(screen.summary), slayerXp(summary)));
		if (details != null) {
			overview.add(row("Dungeon Secrets", screen.details.secrets(), details.secrets()));
			overview.add(row("Total Kills", kills(screen.details), kills(details)));
		}
		y = table(g, y, top, "Overview", overview);

		List<Row> skills = new ArrayList<>();
		for (PvSummary.Progress mine : screen.summary.skills()) {
			skills.add(row(PvPets.title(mine.key()), mine.level(), find(summary.skills(), mine.key()).level()));
		}
		y = table(g, y, top, "Skills", skills);

		List<Row> slayers = new ArrayList<>();
		for (PvSummary.Progress mine : screen.summary.slayers()) {
			slayers.add(row(PvPets.title(mine.key()) + " XP", mine.xp(), find(summary.slayers(), mine.key()).xp()));
		}
		y = table(g, y, top, "Slayers", slayers);

		if (own == null || analysis == null) {
			screen.text(g, "Loading the analysis ...", screen.cx, y + 4, PvScreen.DIM);
			return y + 18 - start;
		}
		List<Row> areas = new ArrayList<>();
		areas.add(share("Overall Completion", own.overall(), analysis.overall()));
		for (PvAnalysis.Card mine : own.cards()) {
			for (PvAnalysis.Card theirs : analysis.cards()) {
				if (mine.id().equals(theirs.id())) {
					areas.add(new Row(mine.label(), mine.available() ? mine.completion() : -1,
							theirs.available() ? theirs.completion() : -1, percent(mine), percent(theirs)));
				}
			}
		}
		y = table(g, y, top, "Profile Analysis", areas);
		return y - start;
	}

	private int table(GuiGraphicsExtractor g, int y, int top, String title, List<Row> rows) {
		int column = (screen.cw - 130) / 2;
		int mineX = screen.cx + 130;
		int theirsX = mineX + column;
		y += 3;
		screen.text(g, title, screen.cx, y, PvScreen.GOLD);
		// who is ahead in how many lines
		long mine = rows.stream().filter(row -> row.mine() > row.theirs()).count();
		long theirs = rows.stream().filter(row -> row.theirs() > row.mine()).count();
		screen.right(g, "ahead: " + mine + " : " + theirs, screen.cx + screen.cw - 4, y, PvScreen.DIM);
		y += 12;
		for (Row row : rows) {
			if (y > top - 13 && y < screen.cy + screen.ch) {
				PvStyle.box(g, screen.cx, y, mineX - 2, y + 12, PvScreen.BOX);
				PvStyle.box(g, mineX, y, theirsX - 2, y + 12, row.mine() > row.theirs() ? BETTER : PvScreen.SLOT);
				PvStyle.box(g, theirsX, y, screen.cx + screen.cw, y + 12, row.theirs() > row.mine() ? BETTER : PvScreen.SLOT);
				screen.text(g, screen.fit(row.label(), 124), screen.cx + 3, y + 2, PvScreen.TEXT);
				g.centeredText(screen.font(), row.mineText(), mineX + column / 2, y + 2, PvScreen.TEXT);
				g.centeredText(screen.font(), row.theirsText(), theirsX + column / 2, y + 2, PvScreen.TEXT);
				if (screen.hovered(screen.cx, y, screen.cw, 12) && row.mine() >= 0 && row.theirs() >= 0 && row.mine() != row.theirs()) {
					screen.tooltip = List.of(Component.literal(row.label()),
							Component.literal("§7" + (row.mine() > row.theirs() ? screen.summary.name() : summary.name()) + " is ahead"));
				}
			}
			y += 13;
		}
		return y;
	}

	private static Row row(String label, double mine, double theirs) {
		return new Row(label, mine, theirs, PvScreen.compact(mine), PvScreen.compact(theirs));
	}

	private static Row decimal(String label, double mine, double theirs) {
		return new Row(label, mine, theirs, String.format(Locale.US, "%.2f", mine), String.format(Locale.US, "%.2f", theirs));
	}

	private static Row share(String label, double mine, double theirs) {
		return new Row(label, mine, theirs, PvScreen.percent(mine), PvScreen.percent(theirs));
	}

	private static String percent(PvAnalysis.Card card) {
		return card.available() ? PvScreen.percent(card.completion()) : "No data";
	}

	private static double value(Double number) {
		return number == null ? -1 : number;
	}

	private static String money(Double number) {
		return number == null ? "-" : PvScreen.compact(number);
	}

	private static double average(PvSummary summary) {
		return summary.skills().stream().mapToInt(PvSummary.Progress::level).average().orElse(0);
	}

	private static double slayerXp(PvSummary summary) {
		return summary.slayers().stream().mapToDouble(PvSummary.Progress::xp).sum();
	}

	private static double kills(PvDetails details) {
		return num(obj(obj(details.member(), "player_stats"), "kills"), "total");
	}

	private static PvSummary.Progress find(List<PvSummary.Progress> list, String key) {
		return list.stream().filter(one -> one.key().equals(key)).findFirst()
				.orElse(new PvSummary.Progress(key, key, 0, 0));
	}
}
